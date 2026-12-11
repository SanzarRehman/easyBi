package com.easybi.catalog.scan;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Database-neutral description of everything a scan found in the source (SRC-09). Adapters produce it; the
 * catalog writer stores it. Row estimates and sizes are statistics, not structure, so they are excluded from
 * the fingerprint: a table only counts as "changed" when its definition changes.
 */
public record SourceSnapshot(String sourceVersion, List<SchemaMeta> schemas, List<TableMeta> tables,
                             List<ObjectIssue> issues) {

    public SourceSnapshot {
        schemas = List.copyOf(schemas);
        tables = List.copyOf(tables);
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    public SourceSnapshot(String sourceVersion, List<SchemaMeta> schemas, List<TableMeta> tables) {
        this(sourceVersion, schemas, tables, List.of());
    }

    /** What kind of object could not be read completely. */
    public enum IssueObjectType { SCHEMA, TABLE, VIEW }

    /** Where reading failed (META-15). */
    public enum IssueStage { SCHEMA_ACCESS, PRIVILEGES, VIEW_DEFINITION, COLUMNS, VIEW_LINEAGE }

    /** An object the scan could list but not read completely; {@code name} is null for a schema. */
    public record ObjectIssue(String schema, String name, IssueObjectType objectType, IssueStage stage,
                              String reason) {
    }

    /** Views and tables listed without any column: usually an invalid view or missing privileges. */
    public List<ObjectIssue> issuesWithDerived() {
        List<ObjectIssue> all = new java.util.ArrayList<>(issues);
        for (TableMeta t : tables) {
            boolean view = t.objectType() == ObjectType.VIEW || t.objectType() == ObjectType.MATERIALIZED_VIEW;
            if (t.columns().isEmpty()) {
                all.add(new ObjectIssue(t.schema(), t.name(), view ? IssueObjectType.VIEW : IssueObjectType.TABLE,
                        IssueStage.COLUMNS, "No column could be read" + (view ? "; the view may be invalid" : "")));
            }
            if (view && (t.viewDefinition() == null || t.viewDefinition().isBlank())) {
                all.add(new ObjectIssue(t.schema(), t.name(), IssueObjectType.VIEW, IssueStage.VIEW_DEFINITION,
                        "The view definition could not be read (the scan account may lack the privilege)"));
            }
        }
        return all;
    }

    public int columnCount() {
        return tables.stream().mapToInt(t -> t.columns().size()).sum();
    }

    public record SchemaMeta(String name, String comment) {
    }

    /** VIRTUAL: a custom SQL table, catalogued by EasyBI itself (never found by a scan). */
    public enum ObjectType { TABLE, PARTITIONED_TABLE, VIEW, MATERIALIZED_VIEW, FOREIGN_TABLE, VIRTUAL }

    /**
     * The schema that holds a connection's custom SQL tables in the catalog. A source schema of this name is not
     * catalogued, and scans neither add to nor remove from it.
     */
    public static final String VIRTUAL_SCHEMA = "easybi_virtual";

    public enum ConstraintType { PRIMARY_KEY, UNIQUE, FOREIGN_KEY, CHECK }

    public record TableMeta(String schema, String name, ObjectType objectType, String comment, String viewDefinition,
                            Long rowEstimate, Long sizeBytes, List<ColumnMeta> columns,
                            List<ConstraintMeta> constraints, List<IndexMeta> indexes) {

        public TableMeta {
            columns = columns.stream().sorted(Comparator.comparingInt(ColumnMeta::ordinal)).toList();
            constraints = constraints.stream().sorted(Comparator.comparing(ConstraintMeta::name)).toList();
            indexes = indexes.stream().sorted(Comparator.comparing(IndexMeta::name)).toList();
        }

        /** SHA-256 of the structural definition: names, types, keys, indexes, comments and view text. */
        public String fingerprint() {
            StringBuilder s = new StringBuilder(512);
            s.append(objectType).append('|').append(Objects.toString(comment, "")).append('|')
                    .append(Objects.toString(viewDefinition, "")).append("\n");
            for (ColumnMeta c : columns) {
                s.append("C|").append(c.name()).append('|').append(c.ordinal()).append('|').append(c.dataType())
                        .append('|').append(c.nullable()).append('|').append(Objects.toString(c.defaultValue(), ""))
                        .append('|').append(Objects.toString(c.comment(), "")).append("\n");
            }
            for (ConstraintMeta k : constraints) {
                s.append("K|").append(k.name()).append('|').append(k.type()).append('|')
                        .append(String.join(",", k.columns())).append('|')
                        .append(Objects.toString(k.refSchema(), "")).append('.')
                        .append(Objects.toString(k.refTable(), "")).append('|')
                        .append(String.join(",", k.refColumns())).append('|')
                        .append(Objects.toString(k.definition(), "")).append("\n");
            }
            for (IndexMeta i : indexes) {
                s.append("I|").append(i.name()).append('|').append(Objects.toString(i.definition(), "")).append("\n");
            }
            return sha256(s.toString());
        }

        private static String sha256(String value) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 is not available", e);
            }
        }
    }

    public record ColumnMeta(String name, int ordinal, String dataType, Integer charLength, Integer numericPrecision,
                             Integer numericScale, boolean nullable, String defaultValue, String comment) {
    }

    public record ConstraintMeta(String name, ConstraintType type, List<String> columns, String refSchema,
                                 String refTable, List<String> refColumns, String definition) {

        public ConstraintMeta {
            columns = List.copyOf(columns);
            refColumns = refColumns == null ? List.of() : List.copyOf(refColumns);
        }
    }

    public record IndexMeta(String name, boolean unique, boolean primary, List<String> columns, String definition) {

        public IndexMeta {
            columns = List.copyOf(columns);
        }
    }
}
