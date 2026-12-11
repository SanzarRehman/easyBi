package com.easybi.graph.relationship;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.common.PageResult;
import com.easybi.dataset.CatalogLookup;
import com.easybi.dataset.CatalogLookup.ColumnInfo;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository.Draft;
import com.easybi.graph.relationship.RelationshipRepository.Filter;
import com.easybi.graph.sync.GraphSyncService;
import com.easybi.identity.AppUser;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reviewing the relationship registry (KG-08): approve, reject or edit discovered relationships, and define or delete
 * human-defined ones. Every change is audited and asks for a graph sync of the connection. Reviews never touch the
 * source database.
 */
@Service
public class RelationshipService {

    /** {@code note}: optional reviewer comment. */
    public record ReviewRequest(String note) {
    }

    /** Fields left null keep their value. Columns of a declared foreign key cannot change. */
    public record EditRequest(List<String> sourceColumns, List<String> targetColumns, Cardinality cardinality) {
    }

    public record CreateRequest(Long sourceTableId, List<String> sourceColumns, Long targetTableId,
                                List<String> targetColumns, Cardinality cardinality, String note) {
    }

    private final RelationshipRepository repository;
    private final CatalogLookup catalog;
    private final AuditService audit;
    private final GraphSyncService sync;
    private final JsonMapper json;

    public RelationshipService(RelationshipRepository repository, CatalogLookup catalog, AuditService audit,
                               GraphSyncService sync, JsonMapper json) {
        this.repository = repository;
        this.catalog = catalog;
        this.audit = audit;
        this.sync = sync;
        this.json = json;
    }

    public Relationship get(long id) {
        return repository.find(id).orElseThrow(RelationshipService::notFound);
    }

    public PageResult<Relationship> list(Filter filter, int page, int size) {
        PageResult.check(page, size);
        if (filter.minConfidence() != null && (filter.minConfidence() < 0 || filter.minConfidence() > 1)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "minConfidence must be between 0 and 1");
        }
        return new PageResult<>(repository.list(filter, page, size), page, size, repository.count(filter));
    }

    @Transactional
    public Relationship approve(AppUser user, long id, ReviewRequest request) {
        return review(user, id, State.VERIFIED, request, "RELATIONSHIP_APPROVED");
    }

    @Transactional
    public Relationship reject(AppUser user, long id, ReviewRequest request) {
        return review(user, id, State.REJECTED, request, "RELATIONSHIP_REJECTED");
    }

    private Relationship review(AppUser user, long id, State state, ReviewRequest request, String action) {
        Relationship current = get(id);
        String note = request == null ? null : trimNote(request.note());
        repository.review(id, state, user.username(), note);
        audit.record(user.username(), action, "RELATIONSHIP", id, details(current, Map.of("from",
                current.state().name(), "to", state.name())));
        sync.requestConnection(current.connectionKey(), user.username());
        return get(id);
    }

    @Transactional
    public Relationship edit(AppUser user, long id, EditRequest request) {
        Relationship current = get(id);
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Nothing to change");
        }
        boolean columnsChange = request.sourceColumns() != null || request.targetColumns() != null;
        if (columnsChange && current.method() == Method.DATABASE_CONSTRAINT) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "The columns of a declared foreign key cannot be changed; only its cardinality");
        }
        List<String> sourceColumns = request.sourceColumns() == null ? current.source().columns()
                : request.sourceColumns();
        List<String> targetColumns = request.targetColumns() == null ? current.target().columns()
                : request.targetColumns();
        Cardinality cardinality = request.cardinality() == null ? current.cardinality() : request.cardinality();
        TableInfo source = table(current.source().tableId());
        TableInfo target = table(current.target().tableId());
        checkColumns(source, sourceColumns, target, targetColumns);
        String signature = RelationshipModel.signature(source.canonicalId(), sourceColumns, target.canonicalId(),
                targetColumns);
        repository.findBySignature(signature).filter(other -> other.id() != id).ifPresent(other -> {
            throw new ApiException(HttpStatus.CONFLICT, "Relationship " + other.key() + " already joins these columns");
        });
        ObjectNode evidence = current.evidence() instanceof ObjectNode o ? o.deepCopy() : json.createObjectNode();
        ObjectNode edit = evidence.putObject("edited");
        edit.put("by", user.username()).put("at", OffsetDateTime.now().toString());
        edit.set("previous", json.valueToTree(Map.of("sourceColumns", current.source().columns(),
                "targetColumns", current.target().columns(), "cardinality", current.cardinality().name())));
        try {
            repository.edit(id, sourceColumns, targetColumns, cardinality, signature, evidence);
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "Another relationship already joins these columns");
        }
        audit.record(user.username(), "RELATIONSHIP_CHANGED", "RELATIONSHIP", id, details(current, Map.of(
                "sourceColumns", sourceColumns, "targetColumns", targetColumns, "cardinality", cardinality.name())));
        sync.requestConnection(current.connectionKey(), user.username());
        return get(id);
    }

    @Transactional
    public Relationship create(AppUser user, CreateRequest request) {
        if (request == null || request.sourceTableId() == null || request.targetTableId() == null
                || request.sourceColumns() == null || request.targetColumns() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Give sourceTableId, sourceColumns, targetTableId and targetColumns");
        }
        TableInfo source = table(request.sourceTableId());
        TableInfo target = table(request.targetTableId());
        checkColumns(source, request.sourceColumns(), target, request.targetColumns());
        Cardinality cardinality = request.cardinality() == null ? Cardinality.MANY_TO_ONE : request.cardinality();
        String signature = RelationshipModel.signature(source.canonicalId(), request.sourceColumns(),
                target.canonicalId(), request.targetColumns());
        repository.findBySignature(signature).ifPresent(other -> {
            throw new ApiException(HttpStatus.CONFLICT, "Relationship " + other.key() + " (" + other.state()
                    + ") already joins these columns; review it instead");
        });
        ObjectNode evidence = json.createObjectNode().put("definedBy", user.username());
        long id = insert(user, source, request.sourceColumns(), target, request.targetColumns(), cardinality,
                evidence, trimNote(request.note()));
        Relationship created = get(id);
        audit.record(user.username(), "RELATIONSHIP_CREATED", "RELATIONSHIP", id, details(created, Map.of()));
        sync.requestConnection(created.connectionKey(), user.username());
        return created;
    }

    @Transactional
    public void delete(AppUser user, long id) {
        Relationship current = get(id);
        if (current.method() != Method.HUMAN_DEFINED) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Only human-defined relationships can be deleted; reject a discovered one instead");
        }
        repository.delete(id);
        audit.record(user.username(), "RELATIONSHIP_DELETED", "RELATIONSHIP", id, details(current, Map.of()));
        sync.requestConnection(current.connectionKey(), user.username());
    }

    /**
     * Records that a person vouched for a join (publishing a dataset with an acknowledgement): an existing candidate
     * becomes VERIFIED with them as reviewer, otherwise a HUMAN_DEFINED relationship is created. Returns its id.
     */
    @Transactional
    public long acknowledge(AppUser user, long sourceTableId, List<String> sourceColumns, long targetTableId,
                            List<String> targetColumns, Cardinality cardinality, Map<String, Object> context) {
        TableInfo source = table(sourceTableId);
        TableInfo target = table(targetTableId);
        String signature = RelationshipModel.signature(source.canonicalId(), sourceColumns, target.canonicalId(),
                targetColumns);
        Relationship existing = repository.findBySignature(signature).orElse(null);
        long id;
        if (existing != null) {
            id = existing.id();
            repository.review(id, State.VERIFIED, user.username(), "Acknowledged when publishing a dataset");
        } else {
            ObjectNode evidence = json.createObjectNode().put("acknowledgedBy", user.username());
            evidence.set("context", json.valueToTree(context));
            id = insert(user, source, sourceColumns, target, targetColumns, cardinality, evidence,
                    "Acknowledged when publishing a dataset");
        }
        Map<String, Object> details = new LinkedHashMap<>(context);
        details.put("relationship", repository.find(id).map(Relationship::key).orElse(""));
        audit.record(user.username(), "RELATIONSHIP_ACKNOWLEDGED", "RELATIONSHIP", id, details);
        sync.requestConnection(source.sourceId(), user.username());
        return id;
    }

    private long insert(AppUser user, TableInfo source, List<String> sourceColumns, TableInfo target,
                        List<String> targetColumns, Cardinality cardinality, ObjectNode evidence, String note) {
        try {
            return repository.insert(new Draft(source.sourceId(), source.id(), source.canonicalId(), sourceColumns,
                    source.name(), target.id(), target.canonicalId(), targetColumns, cardinality,
                    Method.HUMAN_DEFINED, 1.0, State.VERIFIED, evidence, null, note), user.username(), null);
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "Another relationship already joins these columns");
        }
    }

    private TableInfo table(long tableId) {
        TableInfo table = catalog.table(tableId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table not found"));
        if (!table.active()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Table " + table.schema() + "." + table.name()
                    + " no longer exists in the source");
        }
        return table;
    }

    static void checkColumns(TableInfo source, List<String> sourceColumns, TableInfo target,
                             List<String> targetColumns) {
        if (!source.sourceId().equals(target.sourceId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Both tables must belong to the same connection");
        }
        if (sourceColumns.isEmpty() || sourceColumns.size() != targetColumns.size() || sourceColumns.size() > 16) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Give the same number of source and target columns (1 to 16)");
        }
        if (new HashSet<>(sourceColumns).size() != sourceColumns.size()
                || new HashSet<>(targetColumns).size() != targetColumns.size()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A column is listed twice");
        }
        if (source.id() == target.id() && sourceColumns.equals(targetColumns)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A column cannot join itself");
        }
        for (int i = 0; i < sourceColumns.size(); i++) {
            ColumnInfo a = column(source, sourceColumns.get(i));
            ColumnInfo b = column(target, targetColumns.get(i));
            if (DataKind.of(a.dataType()) != DataKind.of(b.dataType())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Columns " + a.name() + " (" + a.dataType()
                        + ") and " + b.name() + " (" + b.dataType() + ") have incompatible types");
            }
        }
    }

    private static ColumnInfo column(TableInfo table, String name) {
        return table.column(name).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                "Table " + table.schema() + "." + table.name() + " has no column " + name));
    }

    private static Map<String, Object> details(Relationship r, Map<String, Object> extra) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("key", r.key());
        d.put("source", r.source().schema() + "." + r.source().table() + r.source().columns());
        d.put("target", r.target().schema() + "." + r.target().table() + r.target().columns());
        d.put("method", r.method().name());
        d.putAll(extra);
        return d;
    }

    private static String trimNote(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String trimmed = note.trim();
        if (trimmed.length() > 1000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The note is longer than 1000 characters");
        }
        return trimmed;
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Relationship not found");
    }
}
