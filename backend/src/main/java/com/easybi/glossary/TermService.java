package com.easybi.glossary;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.common.PageResult;
import com.easybi.glossary.GlossaryApi.ChangeType;
import com.easybi.glossary.GlossaryApi.DomainRef;
import com.easybi.glossary.GlossaryApi.PendingRevision;
import com.easybi.glossary.GlossaryApi.SynonymRequest;
import com.easybi.glossary.GlossaryApi.TargetType;
import com.easybi.glossary.GlossaryApi.TermRequest;
import com.easybi.glossary.GlossaryApi.TermStatus;
import com.easybi.glossary.GlossaryApi.TermSummary;
import com.easybi.glossary.GlossaryApi.TermView;
import com.easybi.glossary.GlossaryApi.VersionView;
import com.easybi.glossary.TermRepository.Filter;
import com.easybi.glossary.TermRepository.TermRow;
import com.easybi.glossary.TermWorkflow.Action;
import com.easybi.glossary.TermWorkflow.State;
import com.easybi.glossary.TermWorkflow.Transition;
import com.easybi.identity.AppUser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Glossary terms and synonyms (SEM-02): create, edit, list, search and delete. Edits to an APPROVED term become a
 * pending revision; the approved text stays live until {@link TermReviewService} approves it.
 */
@Service
public class TermService {

    /** The content of a pending revision, as stored in {@code pending_revision}. */
    record RevisionContent(String name, String definition, Long domainId, Long ownerId, boolean certified) {
    }

    /** A checked term request. */
    record Content(String name, String definition, Long domainId, Long ownerId, Boolean certified) {
    }

    private final TermRepository terms;
    private final MappingRepository mappings;
    private final DomainRepository domains;
    private final TermHistory history;
    private final AuditService audit;
    private final JsonMapper json;

    public TermService(TermRepository terms, MappingRepository mappings, DomainRepository domains,
                       TermHistory history, AuditService audit, JsonMapper json) {
        this.terms = terms;
        this.mappings = mappings;
        this.domains = domains;
        this.history = history;
        this.audit = audit;
        this.json = json;
    }

    // ---- reading ----------------------------------------------------------------------------------------------

    /**
     * Terms by status, domain (with its sub-domains), search text (name, key and synonyms, by word prefix or
     * approximately) and mapping: {@code mappedType} alone finds terms with any mapping of that type, with
     * {@code mappedId} (and {@code mappedField} for DATASET_FIELD) terms mapped to that object.
     */
    public PageResult<TermSummary> list(TermStatus status, Long domainId, String q, TargetType mappedType,
                                        Long mappedId, String mappedField, int page, int size) {
        PageResult.check(page, size);
        String query = GlossaryText.optional(q, "q", 200);
        if (query != null && TermRepository.tsQuery(query) == null) {
            query = null;
        }
        String targetKey = null;
        if (mappedId != null) {
            if (mappedType == null) {
                throw GlossaryText.bad("mappedId needs mappedType");
            }
            targetKey = targetKey(mappedType, mappedId, mappedField);
        }
        Filter filter = new Filter(status, domainId, query, mappedType, targetKey);
        return new PageResult<>(terms.list(filter, page, size), page, size, terms.count(filter));
    }

    /** The target key mappings of an object are stored under; an object that does not exist matches nothing. */
    String targetKey(TargetType type, long id, String field) {
        return switch (type) {
            case TABLE -> mappings.table(id).map(MappingRepository.CatalogTarget::canonicalId).orElse("~none~");
            case COLUMN -> mappings.column(id).map(MappingRepository.CatalogTarget::canonicalId).orElse("~none~");
            case DATASET -> MappingService.datasetKey(id, null);
            case DATASET_FIELD -> {
                if (field == null || field.isBlank()) {
                    throw GlossaryText.bad("A dataset field mapping needs the field name");
                }
                yield MappingService.datasetKey(id, field.trim());
            }
        };
    }

    public TermView get(AppUser user, long id) {
        return view(user, terms.find(id).orElseThrow(TermService::notFound));
    }

    public List<VersionView> versions(long id) {
        terms.find(id).orElseThrow(TermService::notFound);
        return history.versions(id);
    }

    TermView view(AppUser user, TermRow row) {
        return new TermView(row.id(), row.key(), row.name(), row.definition(), row.status(), row.domain(),
                row.owner(), row.certified() && row.status() == TermStatus.APPROVED, row.certified(), row.version(),
                terms.synonyms(row.id()), mappings.forTerm(row.id(), user), row.replacement(),
                terms.replacing(row.id()), pending(row), row.reviewComment(), row.submittedBy(), row.submittedAt(),
                row.createdBy(), row.createdAt(), row.updatedBy(), row.updatedAt(), row.approvedBy(),
                row.approvedAt());
    }

    private PendingRevision pending(TermRow row) {
        if (row.pendingRevision() == null) {
            return null;
        }
        RevisionContent content = revision(row);
        DomainRef domain = content.domainId() == null ? null : domains.find(content.domainId())
                .map(d -> new DomainRef(d.id(), d.key(), d.name())).orElse(null);
        return new PendingRevision(content.name(), content.definition(), domain,
                content.ownerId() == null ? null : domains.user(content.ownerId()).orElse(null), content.certified(),
                row.revisionStatus(), row.revisionBy(), row.revisionAt());
    }

    RevisionContent revision(TermRow row) {
        return json.readValue(row.pendingRevision(), RevisionContent.class);
    }

    // ---- writing ----------------------------------------------------------------------------------------------

    @Transactional
    public TermView create(AppUser user, TermRequest request) {
        Content c = check(request);
        String comment = GlossaryText.optional(request.comment(), "comment", GlossaryText.MAX_COMMENT);
        List<String> synonyms = synonyms(request.synonyms());
        String key = request.key() == null || request.key().isBlank() ? freeKey(GlossaryText.key(null, c.name()))
                : GlossaryText.key(request.key(), c.name());
        long id;
        try {
            id = terms.insert(key, c.name(), c.definition(), c.domainId(), c.ownerId(),
                    Boolean.TRUE.equals(c.certified()), user.id());
            for (String synonym : synonyms) {
                terms.addSynonym(id, synonym, user.id());
            }
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A term with the key '" + key + "' or the name '" + c.name()
                    + "' already exists");
        }
        terms.refreshSearchText(id);
        history.recordCreated(id, comment, user.id());
        audit.record(user.username(), "GLOSSARY_TERM_CREATED", "GLOSSARY_TERM", id, details(key, c.name(), Map.of(
                "synonyms", synonyms.size())));
        return get(user, id);
    }

    /**
     * Edits a DRAFT or IN_REVIEW term in place; for an APPROVED term the edit becomes (or replaces) the pending
     * revision, back in DRAFT. {@code certified} left out keeps the current value.
     */
    @Transactional
    public TermView update(AppUser user, long id, TermRequest request) {
        TermRow row = lock(id);
        if (request != null && request.key() != null && !request.key().isBlank()
                && !request.key().trim().equals(row.key())) {
            throw GlossaryText.bad("A term key cannot change");
        }
        Content c = check(request);
        requireVersion(row, request.expectedVersion());
        String comment = GlossaryText.optional(request.comment(), "comment", GlossaryText.MAX_COMMENT);
        Transition t = TermWorkflow.apply(state(row), Action.EDIT);
        boolean certified = c.certified() == null ? row.certified() : c.certified();
        if (t.change() == ChangeType.REVISION_SAVED) {
            requireFreeName(c.name(), id);
            terms.saveRevision(id, json.writeValueAsString(new RevisionContent(c.name(), c.definition(),
                    c.domainId(), c.ownerId(), certified)), t.revision(), user.id());
        } else {
            try {
                terms.updateContent(id, c.name(), c.definition(), c.domainId(), c.ownerId(), certified);
            } catch (DuplicateKeyException e) {
                throw nameTaken(c.name());
            }
            terms.refreshSearchText(id);
        }
        history.record(id, t.change(), comment, user.id());
        audit.record(user.username(), t.change() == ChangeType.REVISION_SAVED ? "GLOSSARY_TERM_REVISION_SAVED"
                : "GLOSSARY_TERM_UPDATED", "GLOSSARY_TERM", id, details(row.key(), c.name(), Map.of()));
        return get(user, id);
    }

    /** Drops the pending revision of an approved term; the approved text stays as it is. */
    @Transactional
    public TermView discardRevision(AppUser user, long id) {
        TermRow row = lock(id);
        if (row.pendingRevision() == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "This term has no pending revision");
        }
        terms.clearRevision(id);
        history.record(id, ChangeType.REVISION_DISCARDED, null, user.id());
        audit.record(user.username(), "GLOSSARY_TERM_REVISION_DISCARDED", "GLOSSARY_TERM", id,
                details(row.key(), row.name(), Map.of()));
        return get(user, id);
    }

    /** Only drafts can be deleted; anything that was submitted is deprecated instead. */
    @Transactional
    public void delete(AppUser user, long id) {
        TermRow row = lock(id);
        TermWorkflow.apply(state(row), Action.DELETE);
        terms.delete(id);
        audit.record(user.username(), "GLOSSARY_TERM_DELETED", "GLOSSARY_TERM", id,
                details(row.key(), row.name(), Map.of()));
    }

    // ---- synonyms ---------------------------------------------------------------------------------------------

    @Transactional
    public TermView addSynonym(AppUser user, long id, SynonymRequest request) {
        TermRow row = lock(id);
        TermWorkflow.apply(state(row), Action.CHANGE_PARTS);
        String synonym = GlossaryText.required(request == null ? null : request.synonym(), "synonym",
                GlossaryText.MAX_SYNONYM);
        if (terms.synonyms(id).size() >= GlossaryText.MAX_SYNONYMS) {
            throw new ApiException(HttpStatus.CONFLICT, "A term has at most " + GlossaryText.MAX_SYNONYMS
                    + " synonyms");
        }
        try {
            terms.addSynonym(id, synonym, user.id());
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "The term already has the synonym '" + synonym + "'");
        }
        terms.refreshSearchText(id);
        history.record(id, ChangeType.SYNONYM_ADDED, null, user.id());
        audit.record(user.username(), "GLOSSARY_SYNONYM_ADDED", "GLOSSARY_TERM", id,
                details(row.key(), row.name(), Map.of("synonym", synonym)));
        return get(user, id);
    }

    @Transactional
    public TermView removeSynonym(AppUser user, long id, long synonymId) {
        TermRow row = lock(id);
        TermWorkflow.apply(state(row), Action.CHANGE_PARTS);
        String removed = terms.removeSynonym(id, synonymId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Synonym not found"));
        terms.refreshSearchText(id);
        history.record(id, ChangeType.SYNONYM_REMOVED, null, user.id());
        audit.record(user.username(), "GLOSSARY_SYNONYM_REMOVED", "GLOSSARY_TERM", id,
                details(row.key(), row.name(), Map.of("synonym", removed)));
        return get(user, id);
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    TermRow lock(long id) {
        return terms.lock(id).orElseThrow(TermService::notFound);
    }

    static State state(TermRow row) {
        return new State(row.status(), row.revisionStatus());
    }

    private Content check(TermRequest request) {
        if (request == null) {
            throw GlossaryText.bad("A term is required");
        }
        String name = GlossaryText.required(request.name(), "name", GlossaryText.MAX_NAME);
        String definition = GlossaryText.required(request.definition(), "definition", GlossaryText.MAX_DEFINITION);
        if (request.domainId() != null && domains.find(request.domainId()).isEmpty()) {
            throw GlossaryText.bad("The domain does not exist");
        }
        if (request.ownerId() != null && !domains.userExists(request.ownerId())) {
            throw GlossaryText.bad("The owner does not exist");
        }
        return new Content(name, definition, request.domainId(), request.ownerId(), request.certified());
    }

    private static void requireVersion(TermRow row, Integer expected) {
        if (expected != null && expected != row.version()) {
            throw new ApiException(HttpStatus.CONFLICT, "The term was changed by someone else (now version "
                    + row.version() + "); reload it and edit again");
        }
    }

    /** A live term other than {@code id} already has this name. */
    void requireFreeName(String name, long id) {
        if (terms.liveNameTaken(name, id)) {
            throw nameTaken(name);
        }
    }

    static ApiException nameTaken(String name) {
        return new ApiException(HttpStatus.CONFLICT, "Another term is already named '" + name + "'");
    }

    private String freeKey(String base) {
        String key = base;
        for (int n = 2; terms.keyExists(key); n++) {
            String suffix = "_" + n;
            key = (base.length() + suffix.length() > 80 ? base.substring(0, 80 - suffix.length()) : base) + suffix;
        }
        return key;
    }

    private static List<String> synonyms(List<String> given) {
        if (given == null) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<String> result = new ArrayList<>();
        for (String s : given) {
            String synonym = GlossaryText.required(s, "synonym", GlossaryText.MAX_SYNONYM);
            if (seen.add(synonym.toLowerCase(Locale.ROOT))) {
                result.add(synonym);
            }
        }
        if (result.size() > GlossaryText.MAX_SYNONYMS) {
            throw GlossaryText.bad("A term has at most " + GlossaryText.MAX_SYNONYMS + " synonyms");
        }
        return result;
    }

    static Map<String, Object> details(String key, String name, Map<String, ?> more) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("key", key);
        details.put("name", name);
        details.putAll(more);
        return details;
    }

    static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Term not found");
    }
}
