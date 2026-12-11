package com.easybi.catalog;

import java.time.OffsetDateTime;
import java.util.List;

/** Response shapes of the catalog API. */
public final class CatalogViews {

    private CatalogViews() {
    }

    public record Overview(long schemas, long tables, long views, long columns, long foreignKeys, long aiDescribed,
                           ScanJobView lastScan) {
    }

    /**
     * {@code connection*}: the data connection the schema belongs to (null only for orphaned catalog rows);
     * {@code connectionKey} is always set. {@code views} counts views and custom SQL tables.
     */
    public record SchemaView(long id, String name, String comment, long tables, long views, Long connectionId,
                             String connectionName, String connectionType, String connectionKey) {
    }

    public record Page<T>(List<T> items, int page, int size, long total) {
    }

    /**
     * {@code comment} comes from the database; {@code aiDescription} is AI-written text whose review state is
     * {@code aiStatus} (NONE, SUGGESTED, APPROVED, REJECTED). {@code rowEstimate} is null when unknown.
     */
    public record TableSummary(long id, String schema, String name, String objectType, String comment,
                               String aiDescription, Long rowEstimate, int columnCount, long schemaId,
                               String aiStatus, Long connectionId, String connectionName, String connectionType) {
    }

    public record TableDetail(TableSummary table, String canonicalId, String status, String viewDefinition,
                              Long sizeBytes, String aiStatus, OffsetDateTime discoveredAt, OffsetDateTime updatedAt,
                              OffsetDateTime lastScannedAt, List<ColumnView> columns,
                              List<ConstraintView> constraints, List<IndexView> indexes,
                              List<RelationshipView> referencedBy) {
    }

    public record ColumnView(long id, String name, int ordinal, String dataType, boolean nullable,
                             String defaultValue, String comment, String aiDescription, boolean primaryKey,
                             boolean foreignKey, String aiStatus) {
    }

    /** For foreign keys, {@code refTableId} is null when the referenced table is outside the scanned schemas. */
    public record ConstraintView(String name, String type, List<String> columns, String refTableCanonicalId,
                                 Long refTableId, List<String> refColumns, String definition) {
    }

    public record IndexView(String name, boolean unique, boolean primary, List<String> columns, String definition) {
    }

    public record RelationshipView(String constraintName, long tableId, String schema, String table,
                                   List<String> columns, List<String> refColumns) {
    }

    /**
     * {@code terms}: approved glossary terms whose name or a synonym occurs in the query; the tables and columns
     * mapped to them come first in {@code tables} and {@code columns}, with {@code matchedTerm} set.
     */
    public record SearchResult(String query, List<TableHit> tables, List<ColumnHit> columns, List<TermHint> terms) {
    }

    /** An approved glossary term a search hit was found through. */
    public record TermHint(long id, String key, String name) {
    }

    /**
     * {@code description} is the database comment, or else the AI description (kept for compatibility);
     * {@code comment}, {@code aiDescription} and {@code aiStatus} give them separately.
     */
    public record TableHit(long id, String schema, String name, String objectType, String description,
                           Long rowEstimate, int columnCount, double score, String comment, String aiDescription,
                           String aiStatus, Long connectionId, String connectionName, String connectionType,
                           TermHint matchedTerm) {
    }

    public record ColumnHit(long id, String name, String dataType, long tableId, String schema, String table,
                            Long connectionId, String connectionName, TermHint matchedTerm) {
    }

    /** {@code connectionKey} is the scanned connection's key (the job's source id). */
    public record ScanJobView(long id, String type, String status, String triggeredBy, OffsetDateTime startedAt,
                              OffsetDateTime finishedAt, String sourceVersion, Integer schemas, Integer tables,
                              Integer columns, Integer added, Integer changed, Integer removed, Integer unchanged,
                              String error, String connectionKey) {
    }

    /** {@code tableId} is the catalog id of a TABLE change (kept for removed tables too); null for schemas. */
    public record ScanChangeView(String objectType, String canonicalId, String changeType,
                                 OffsetDateTime occurredAt, Long tableId) {
    }
}
