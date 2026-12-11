package com.easybi.glossary;

import java.time.OffsetDateTime;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Request and response shapes of the glossary API. */
public final class GlossaryApi {

    private GlossaryApi() {
    }

    /** DRAFT → IN_REVIEW → APPROVED → DEPRECATED (SEM-13). */
    public enum TermStatus { DRAFT, IN_REVIEW, APPROVED, DEPRECATED }

    /** State of a pending revision of an APPROVED term. */
    public enum RevisionStatus { DRAFT, IN_REVIEW }

    public enum TargetType { TABLE, COLUMN, DATASET, DATASET_FIELD }

    /** ACTIVE: the object exists; REMOVED: the catalog marked it removed; MISSING: it no longer exists at all. */
    public enum TargetStatus { ACTIVE, REMOVED, MISSING }

    public enum ChangeType {
        CREATED, UPDATED, REVISION_SAVED, REVISION_SUBMITTED, REVISION_APPROVED, REVISION_REJECTED,
        REVISION_DISCARDED, SUBMITTED, APPROVED, REJECTED, DEPRECATED, RESTORED, SYNONYM_ADDED, SYNONYM_REMOVED,
        MAPPING_ADDED, MAPPING_REMOVED
    }

    public record UserRef(long id, String username, String displayName) {
    }

    public record DomainRef(long id, String key, String name) {
    }

    public record TermRef(long id, String key, String name, TermStatus status) {
    }

    // ---- domains ------------------------------------------------------------------------------------------------

    /** {@code key} is derived from the name when left out, and cannot change later. */
    public record DomainRequest(String key, String name, String description, Long ownerId, Long parentId) {
    }

    public record DomainView(long id, String key, String name, String description, UserRef owner, DomainRef parent,
                             long termCount, long childCount, String createdBy, OffsetDateTime createdAt,
                             String updatedBy, OffsetDateTime updatedAt) {
    }

    // ---- terms --------------------------------------------------------------------------------------------------

    /**
     * Create or edit a term. {@code key} is derived from the name when left out and cannot change later.
     * {@code synonyms} is only read on create. {@code expectedVersion}, when given, must be the term's current
     * version (409 otherwise), so two editors do not overwrite each other. {@code comment} goes into the history.
     */
    public record TermRequest(String key, String name, String definition, Long domainId, Long ownerId,
                              Boolean certified, List<String> synonyms, Integer expectedVersion, String comment) {
    }

    public record SynonymView(long id, String synonym) {
    }

    /** The edits waiting for review on an APPROVED term; they are not live until approved. */
    public record PendingRevision(String name, String definition, DomainRef domain, UserRef owner, boolean certified,
                                  RevisionStatus status, String updatedBy, OffsetDateTime updatedAt) {
    }

    /**
     * One term. {@code certified} is what consumers use: true only while the term is APPROVED and marked certified
     * ({@code certificationRequested}).
     */
    public record TermView(long id, String key, String name, String definition, TermStatus status, DomainRef domain,
                           UserRef owner, boolean certified, boolean certificationRequested, int version,
                           List<SynonymView> synonyms, List<MappingView> mappings, TermRef replacement,
                           List<TermRef> replaces, PendingRevision pendingRevision, String reviewComment,
                           String submittedBy, OffsetDateTime submittedAt, String createdBy, OffsetDateTime createdAt,
                           String updatedBy, OffsetDateTime updatedAt, String approvedBy, OffsetDateTime approvedAt) {
    }

    /** A term in lists: no mappings, only their number. */
    public record TermSummary(long id, String key, String name, String definition, TermStatus status,
                              DomainRef domain, UserRef owner, boolean certified, int version, List<String> synonyms,
                              long mappingCount, boolean hasPendingRevision, TermRef replacement, String updatedBy,
                              OffsetDateTime updatedAt) {
    }

    // ---- workflow -----------------------------------------------------------------------------------------------

    /** Submit, approve, reject and restore: {@code comment} is required to reject, optional otherwise. */
    public record WorkflowRequest(String comment) {
    }

    /** Deprecate: {@code replacementTermId} (optional) must be another APPROVED term. */
    public record DeprecateRequest(Long replacementTermId, String comment) {
    }

    // ---- synonyms and mappings ----------------------------------------------------------------------------------

    public record SynonymRequest(String synonym) {
    }

    /**
     * {@code targetId}: the catalog table id (TABLE), catalog column id (COLUMN) or dataset id (DATASET,
     * DATASET_FIELD). {@code field}: the dataset field name, DATASET_FIELD only.
     */
    public record MappingRequest(TargetType targetType, Long targetId, String field) {
    }

    /**
     * A mapping, resolved against the catalog now. {@code targetId} is the object's current id (a column re-created
     * by a rescan has a new one) or null when it no longer exists; {@code tableId} is the table of a column.
     * {@code label} is readable: schema.table, schema.table.column, the dataset name or dataset.field.
     */
    public record MappingView(long id, TargetType targetType, Long targetId, Long tableId, String canonicalId,
                              Long datasetId, String field, String label, TargetStatus targetStatus, Long connectionId,
                              String createdBy, OffsetDateTime createdAt) {
    }

    /** Reverse lookup: a term mapped to the object asked about (or, for tables and datasets, to their parts). */
    public record TermForObject(long termId, String key, String name, String definition, TermStatus status,
                                boolean certified, TermRef replacement, MappingView mapping) {
    }

    // ---- history and AI -----------------------------------------------------------------------------------------

    public record VersionView(int version, ChangeType changeType, TermStatus status, String comment, String author,
                              OffsetDateTime createdAt, JsonNode snapshot) {
    }

    /** A suggestion only: nothing is saved and the term's status never changes. */
    public record AiDraft(long termId, String definition, List<String> synonyms, String model) {
    }
}
