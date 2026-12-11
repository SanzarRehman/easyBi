package com.easybi.dataset;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The resolved semantic model of a dataset: tables joined as a tree rooted at the base table, and the fields that
 * expose their columns. The query engine compiles report queries against this model only, never against raw names
 * supplied by a client.
 */
public final class DatasetModel {

    private DatasetModel() {
    }

    public enum Status { DRAFT, PUBLISHED }

    public enum JoinType { INNER, LEFT }

    /** As seen from the parent table: MANY_TO_ONE means many parent rows share one row of the joined table. */
    public enum Cardinality { MANY_TO_ONE, ONE_TO_MANY, ONE_TO_ONE }

    public enum Relationship { FOREIGN_KEY, MANUAL }

    public enum FieldRole { DIMENSION, MEASURE }

    public enum Aggregation { NONE, SUM, AVG, MIN, MAX, COUNT, COUNT_DISTINCT }

    public enum FieldFormat { NUMBER, CURRENCY, PERCENT, DATE, TEXT }

    /** Logical type of a field, derived from the source column type. */
    public enum DataKind {
        NUMBER, DATE, TIMESTAMP, BOOLEAN, TEXT;

        public boolean temporal() {
            return this == DATE || this == TIMESTAMP;
        }

        private static final java.util.Set<String> NUMERIC = java.util.Set.of("smallint", "integer", "int", "bigint",
                "tinyint", "mediumint", "numeric", "decimal", "dec", "fixed", "real", "double", "float", "money",
                "smallmoney", "year");
        private static final java.util.Set<String> TIMESTAMPS = java.util.Set.of("timestamp", "datetime",
                "datetime2", "smalldatetime", "datetimeoffset");

        /**
         * Maps a catalog column type: a Postgres {@code format_type} string ("numeric(12,2)", "timestamp with time
         * zone"), a MySQL/MariaDB column type ("int unsigned", "tinyint(1)", "datetime(3)") or a SQL Server type
         * ("nvarchar(50)", "datetime2", "bit"). MySQL's {@code tinyint(1)} and {@code bit(1)}, and SQL Server's
         * {@code bit}, are booleans. (SQL Server's row-version type is catalogued as "rowversion", not timestamp.)
         */
        public static DataKind of(String sourceType) {
            if (sourceType == null) {
                return TEXT;
            }
            String t = sourceType.toLowerCase(Locale.ROOT).trim();
            if (t.endsWith("[]")) {
                return TEXT;
            }
            if (t.equals("boolean") || t.equals("bool") || t.equals("bit") || t.startsWith("tinyint(1)")
                    || t.equals("bit(1)")) {
                return BOOLEAN;
            }
            String base = t.split("[ (]", 2)[0];
            if (NUMERIC.contains(base)) {
                return NUMBER;
            }
            if (t.equals("date")) {
                return DATE;
            }
            if (TIMESTAMPS.contains(base)) {
                return TIMESTAMP;
            }
            return TEXT;
        }
    }

    public record JoinColumn(String parentColumn, String childColumn) {
    }

    /**
     * One table of the dataset. For the base table {@code parentAlias}, {@code joinType}, {@code cardinality} and
     * {@code relationship} are null and {@code joinColumns} is empty.
     */
    public record DatasetTable(String alias, long tableId, String schema, String table, boolean active,
                               String parentAlias, JoinType joinType, Cardinality cardinality,
                               Relationship relationship, String constraintName, List<JoinColumn> joinColumns) {
        public DatasetTable {
            joinColumns = joinColumns == null ? List.of() : List.copyOf(joinColumns);
        }

        public boolean base() {
            return parentAlias == null;
        }

        public String qualifiedName() {
            return schema + "." + table;
        }
    }

    /** {@code sourceType} is the catalog column type, or null when the column no longer exists in the source. */
    public record DatasetField(String name, String tableAlias, String column, String label, String description,
                               FieldRole role, Aggregation aggregation, FieldFormat format, String sourceType) {

        public DataKind dataType() {
            return DataKind.of(sourceType);
        }

        public boolean columnExists() {
            return sourceType != null;
        }
    }

    /**
     * A field computed by a formula over other fields ({@code [name]} references). Row-level formulas act like a
     * column (dimension, or aggregated with {@code aggregation} as a measure); aggregate formulas (with SUM, COUNT
     * and so on) are measures and have aggregation NONE. Its type is derived from the formula when it is checked.
     */
    public record CalculatedField(String name, String label, String description, String expression, FieldRole role,
                                  Aggregation aggregation, FieldFormat format) {
    }

    /** {@code fields} are the column fields; {@code calculatedFields} share their name space. */
    public record Dataset(long id, long workspaceId, String name, String description, Status status, int revision,
                          List<DatasetTable> tables, List<DatasetField> fields, String createdBy,
                          OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt, String publishedBy,
                          OffsetDateTime publishedAt, List<CalculatedField> calculatedFields) {
        public Dataset {
            tables = List.copyOf(tables);
            fields = List.copyOf(fields);
            calculatedFields = calculatedFields == null ? List.of() : List.copyOf(calculatedFields);
        }

        /** A dataset without calculated fields. */
        public Dataset(long id, long workspaceId, String name, String description, Status status, int revision,
                       List<DatasetTable> tables, List<DatasetField> fields, String createdBy,
                       OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt, String publishedBy,
                       OffsetDateTime publishedAt) {
            this(id, workspaceId, name, description, status, revision, tables, fields, createdBy, createdAt,
                    updatedBy, updatedAt, publishedBy, publishedAt, List.of());
        }

        public Optional<CalculatedField> calculatedField(String name) {
            return calculatedFields.stream().filter(f -> f.name().equals(name)).findFirst();
        }

        public DatasetTable base() {
            return tables.getFirst();
        }

        public Optional<DatasetTable> table(String alias) {
            return tables.stream().filter(t -> t.alias().equals(alias)).findFirst();
        }

        public Optional<DatasetField> field(String name) {
            return fields.stream().filter(f -> f.name().equals(name)).findFirst();
        }

        public List<DatasetTable> children(String alias) {
            return tables.stream().filter(t -> alias.equals(t.parentAlias())).toList();
        }
    }
}
