package com.easybi.glossary;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetService;
import com.easybi.glossary.GlossaryApi.ChangeType;
import com.easybi.glossary.GlossaryApi.MappingRequest;
import com.easybi.glossary.GlossaryApi.TargetType;
import com.easybi.glossary.GlossaryApi.TermForObject;
import com.easybi.glossary.GlossaryApi.TermView;
import com.easybi.glossary.MappingRepository.CatalogTarget;
import com.easybi.glossary.TermRepository.TermRow;
import com.easybi.glossary.TermWorkflow.Action;
import com.easybi.identity.AppUser;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Mappings of terms to tables, columns, datasets and dataset fields (SEM-03), and the reverse lookup "which terms
 * describe this object", used for term chips on catalog, dataset and report pages.
 */
@Service
public class MappingService {

    private final TermService service;
    private final MappingRepository mappings;
    private final TermHistory history;
    private final DatasetService datasets;
    private final AuditService audit;

    public MappingService(TermService service, MappingRepository mappings, TermHistory history,
                          DatasetService datasets, AuditService audit) {
        this.service = service;
        this.mappings = mappings;
        this.history = history;
        this.datasets = datasets;
        this.audit = audit;
    }

    /** "dataset:12" or "dataset:12/field". */
    static String datasetKey(long datasetId, String field) {
        return "dataset:" + datasetId + (field == null ? "" : "/" + field);
    }

    @Transactional
    public TermView add(AppUser user, long termId, MappingRequest request) {
        TermRow row = service.lock(termId);
        TermWorkflow.apply(TermService.state(row), Action.CHANGE_PARTS);
        if (request == null || request.targetType() == null || request.targetId() == null) {
            throw GlossaryText.bad("A mapping needs targetType and targetId");
        }
        TargetType type = request.targetType();
        long targetId = request.targetId();
        String targetKey;
        String canonicalId = null;
        Long catalogId = null;
        Long datasetId = null;
        String field = null;
        switch (type) {
            case TABLE, COLUMN -> {
                CatalogTarget target = (type == TargetType.TABLE ? mappings.table(targetId)
                        : mappings.column(targetId)).orElseThrow(() -> GlossaryText.bad("The "
                        + type.name().toLowerCase() + " does not exist in the catalog"));
                if (!target.active()) {
                    throw new ApiException(HttpStatus.CONFLICT, "The " + type.name().toLowerCase()
                            + " was removed from the source");
                }
                canonicalId = target.canonicalId();
                catalogId = targetId;
                targetKey = canonicalId;
            }
            default -> {
                Dataset dataset = datasets.readable(user, targetId).dataset();
                datasetId = dataset.id();
                if (type == TargetType.DATASET_FIELD) {
                    field = GlossaryText.required(request.field(), "field", 120);
                    String name = field;
                    if (dataset.fields().stream().noneMatch(f -> f.name().equals(name))) {
                        throw GlossaryText.bad("The dataset has no field '" + field + "'");
                    }
                }
                targetKey = datasetKey(datasetId, field);
            }
        }
        long mappingId;
        try {
            mappingId = mappings.insert(termId, type, targetKey, catalogId, canonicalId, datasetId, field, user.id());
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "The term is already mapped to this object");
        }
        history.record(termId, ChangeType.MAPPING_ADDED, null, user.id());
        audit.record(user.username(), "GLOSSARY_MAPPING_ADDED", "GLOSSARY_TERM", termId,
                TermService.details(row.key(), row.name(), Map.of("mappingId", mappingId, "targetType", type.name(),
                        "target", targetKey)));
        return service.get(user, termId);
    }

    @Transactional
    public TermView remove(AppUser user, long termId, long mappingId) {
        TermRow row = service.lock(termId);
        TermWorkflow.apply(TermService.state(row), Action.CHANGE_PARTS);
        String[] removed = mappings.delete(termId, mappingId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Mapping not found"));
        history.record(termId, ChangeType.MAPPING_REMOVED, null, user.id());
        audit.record(user.username(), "GLOSSARY_MAPPING_REMOVED", "GLOSSARY_TERM", termId,
                TermService.details(row.key(), row.name(), Map.of("mappingId", mappingId, "targetType", removed[0],
                        "target", removed[1])));
        return service.get(user, termId);
    }

    /**
     * Terms mapped to an object. TABLE also lists terms mapped to its columns, DATASET those mapped to its fields;
     * DATASET_FIELD needs {@code field}. Datasets must be readable by the caller (404 otherwise).
     */
    public List<TermForObject> termsFor(AppUser user, TargetType type, long id, String field) {
        if (type == null) {
            throw GlossaryText.bad("type is required: TABLE, COLUMN, DATASET or DATASET_FIELD");
        }
        return switch (type) {
            case TABLE -> mappings.forTable(mappings.table(id).orElseThrow(() -> notFound("Table"))
                    .canonicalId(), user);
            case COLUMN -> mappings.forTarget(type, mappings.column(id).orElseThrow(() -> notFound("Column"))
                    .canonicalId(), user);
            case DATASET -> {
                datasets.readable(user, id);
                yield mappings.forDataset(id, user);
            }
            case DATASET_FIELD -> {
                datasets.readable(user, id);
                yield mappings.forTarget(type, service.targetKey(type, id, field), user);
            }
        };
    }

    private static ApiException notFound(String what) {
        return new ApiException(HttpStatus.NOT_FOUND, what + " not found");
    }
}
