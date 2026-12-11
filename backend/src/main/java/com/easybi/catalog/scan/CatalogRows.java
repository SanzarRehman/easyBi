package com.easybi.catalog.scan;

import com.easybi.catalog.scan.SourceSnapshot.ConstraintMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintType;
import com.easybi.catalog.scan.SourceSnapshot.IndexMeta;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared helpers for metadata adapters that read keys one column per row (information_schema, sys catalogs) and
 * assemble multi-column constraints and indexes in memory, in column order.
 */
final class CatalogRows {

    private CatalogRows() {
    }

    static String key(String schema, String table) {
        return schema + '\u0000' + table;
    }

    static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() || value > Integer.MAX_VALUE || value < Integer.MIN_VALUE ? null : (int) value;
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** One constraint being assembled from per-column rows. */
    static final class PendingConstraint {
        final String schema;
        final String table;
        final String name;
        final ConstraintType type;
        final List<String> columns = new ArrayList<>();
        String refSchema;
        String refTable;
        final List<String> refColumns = new ArrayList<>();
        String definition;

        PendingConstraint(String schema, String table, String name, ConstraintType type) {
            this.schema = schema;
            this.table = table;
            this.name = name;
            this.type = type;
        }

        ConstraintMeta build(String qualifier) {
            String def = definition;
            if (def == null) {
                def = switch (type) {
                    case PRIMARY_KEY -> "PRIMARY KEY (" + String.join(", ", columns) + ")";
                    case UNIQUE -> "UNIQUE (" + String.join(", ", columns) + ")";
                    case FOREIGN_KEY -> "FOREIGN KEY (" + String.join(", ", columns) + ") REFERENCES "
                            + refSchema + qualifier + refTable + " (" + String.join(", ", refColumns) + ")";
                    case CHECK -> "CHECK";
                };
            }
            return new ConstraintMeta(name, type, columns, refSchema, refTable,
                    type == ConstraintType.FOREIGN_KEY ? refColumns : List.of(), def);
        }
    }

    /** Constraints by table, keeping first-seen order of constraints and columns. */
    static final class Constraints {
        private final Map<String, PendingConstraint> pending = new LinkedHashMap<>();

        PendingConstraint get(String schema, String table, String name, ConstraintType type) {
            return pending.computeIfAbsent(key(schema, table) + '\u0000' + name,
                    k -> new PendingConstraint(schema, table, name, type));
        }

        Map<String, List<ConstraintMeta>> byTable(String qualifier) {
            Map<String, List<ConstraintMeta>> result = new HashMap<>();
            for (PendingConstraint p : pending.values()) {
                result.computeIfAbsent(key(p.schema, p.table), k -> new ArrayList<>()).add(p.build(qualifier));
            }
            return result;
        }
    }

    /** One index being assembled from per-column rows. */
    static final class PendingIndex {
        final String schema;
        final String table;
        final String name;
        final boolean unique;
        final boolean primary;
        final List<String> columns = new ArrayList<>();
        String filter;

        PendingIndex(String schema, String table, String name, boolean unique, boolean primary) {
            this.schema = schema;
            this.table = table;
            this.name = name;
            this.unique = unique;
            this.primary = primary;
        }

        IndexMeta build(String qualifier) {
            String definition = "CREATE " + (unique ? "UNIQUE " : "") + "INDEX " + name + " ON " + schema
                    + qualifier + table + " (" + String.join(", ", columns) + ")"
                    + (filter == null ? "" : " WHERE " + filter);
            return new IndexMeta(name, unique, primary, columns, definition);
        }
    }

    static final class Indexes {
        private final Map<String, PendingIndex> pending = new LinkedHashMap<>();

        PendingIndex get(String schema, String table, String name, boolean unique, boolean primary) {
            return pending.computeIfAbsent(key(schema, table) + '\u0000' + name,
                    k -> new PendingIndex(schema, table, name, unique, primary));
        }

        Map<String, List<IndexMeta>> byTable(String qualifier) {
            Map<String, List<IndexMeta>> result = new HashMap<>();
            for (PendingIndex p : pending.values()) {
                result.computeIfAbsent(key(p.schema, p.table), k -> new ArrayList<>()).add(p.build(qualifier));
            }
            return result;
        }
    }
}
