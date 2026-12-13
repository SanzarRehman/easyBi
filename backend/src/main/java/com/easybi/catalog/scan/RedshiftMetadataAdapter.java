package com.easybi.catalog.scan;

import static com.easybi.catalog.scan.CatalogRows.blankToNull;
import static com.easybi.catalog.scan.CatalogRows.key;
import static com.easybi.catalog.scan.CatalogRows.nullableInt;
import static com.easybi.catalog.scan.CatalogRows.nullableLong;

import com.easybi.catalog.scan.SourceSnapshot.ColumnMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintType;
import com.easybi.catalog.scan.SourceSnapshot.ObjectType;
import com.easybi.catalog.scan.SourceSnapshot.SchemaMeta;
import com.easybi.catalog.scan.SourceSnapshot.TableMeta;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Amazon Redshift metadata of the connected database: tables and views from {@code SVV_TABLES} and
 * {@code SVV_COLUMNS} (which also cover late-binding views and external tables), view text from {@code PG_VIEWS},
 * row estimates from {@code SVV_TABLE_INFO} and declared keys from {@code information_schema} (informational in
 * Redshift). Row estimates and keys are optional: without the privilege the scan goes on without them. Redshift has
 * no indexes.
 */
public class RedshiftMetadataAdapter implements MetadataAdapter {

    private static final Logger log = LoggerFactory.getLogger(RedshiftMetadataAdapter.class);
    static final String SYSTEM_SCHEMAS = "('pg_catalog', 'information_schema', 'pg_internal', 'pg_automv', "
            + "'catalog_history', 'pg_auto_copy', 'pg_s3', 'pg_mv')";

    private final JdbcClient jdbc;

    public RedshiftMetadataAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public SourceSnapshot readSnapshot(SchemaFilter filter) {
        String version = jdbc.sql("select version()").query(String.class).single();
        List<SchemaMeta> schemas = jdbc.sql(" " + """
                        select nspname as name from pg_namespace
                        where nspname not in %s and nspname not like 'pg_temp%%' and nspname not like 'pg_toast%%'
                        order by nspname""".formatted(SYSTEM_SCHEMAS))
                .query((rs, i) -> new SchemaMeta(rs.getString("name"), null))
                .list().stream().filter(s -> filter.accepts(s.name())).toList();
        Map<String, List<ColumnMeta>> columns = readColumns(filter);
        Map<String, List<ConstraintMeta>> constraints = readConstraints(filter);
        Map<String, String> views = new HashMap<>();
        jdbc.sql("select schemaname, viewname, definition from pg_views where schemaname not in " + SYSTEM_SCHEMAS)
                .query((ResultSet rs) -> {
                    views.put(key(rs.getString("schemaname"), rs.getString("viewname")), rs.getString("definition"));
                });
        Map<String, long[]> stats = readStats();
        List<TableMeta> tables = new ArrayList<>();
        jdbc.sql(" " + """
                select table_schema, table_name, table_type, remarks
                from svv_tables
                where table_schema not in %s and table_type in ('BASE TABLE', 'VIEW', 'EXTERNAL TABLE')
                order by table_schema, table_name""".formatted(SYSTEM_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("table_schema");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    String name = rs.getString("table_name");
                    String k = key(schema, name);
                    ObjectType type = switch (rs.getString("table_type")) {
                        case "VIEW" -> ObjectType.VIEW;
                        case "EXTERNAL TABLE" -> ObjectType.FOREIGN_TABLE;
                        default -> ObjectType.TABLE;
                    };
                    long[] stat = stats.get(k);
                    tables.add(new TableMeta(schema, name, type, blankToNull(rs.getString("remarks")),
                            views.get(k), stat == null ? null : stat[0], stat == null ? null : stat[1],
                            columns.getOrDefault(k, List.of()), constraints.getOrDefault(k, List.of()),
                            List.of()));
                });
        return new SourceSnapshot(version, schemas, tables);
    }

    private Map<String, List<ColumnMeta>> readColumns(SchemaFilter filter) {
        Map<String, List<ColumnMeta>> byTable = new HashMap<>();
        jdbc.sql(" " + """
                select table_schema, table_name, column_name, ordinal_position, data_type,
                       character_maximum_length as char_length, numeric_precision, numeric_scale, is_nullable,
                       column_default, remarks
                from svv_columns
                where table_schema not in %s""".formatted(SYSTEM_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("table_schema");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    Integer charLength = nullableInt(rs, "char_length");
                    Integer precision = nullableInt(rs, "numeric_precision");
                    Integer scale = nullableInt(rs, "numeric_scale");
                    String type = rs.getString("data_type");
                    boolean decimal = "numeric".equals(type) || "decimal".equals(type);
                    String dataType = decimal && precision != null ? "numeric(" + precision + "," + scale + ")"
                            : charLength != null && type != null && type.startsWith("character")
                            ? type + "(" + charLength + ")" : type;
                    byTable.computeIfAbsent(key(schema, rs.getString("table_name")), k -> new ArrayList<>())
                            .add(new ColumnMeta(rs.getString("column_name"), rs.getInt("ordinal_position"), dataType,
                                    charLength, decimal ? precision : null, decimal ? scale : null,
                                    "YES".equalsIgnoreCase(rs.getString("is_nullable")),
                                    rs.getString("column_default"), blankToNull(rs.getString("remarks"))));
                });
        return byTable;
    }

    /** Rows and bytes per table; empty when SVV_TABLE_INFO cannot be read. */
    private Map<String, long[]> readStats() {
        Map<String, long[]> stats = new HashMap<>();
        try {
            jdbc.sql("select \"schema\" as schema_name, \"table\" as table_name, tbl_rows, size from svv_table_info")
                    .query((ResultSet rs) -> {
                        Long rows = nullableLong(rs, "tbl_rows");
                        Long megabytes = nullableLong(rs, "size");
                        stats.put(key(rs.getString("schema_name"), rs.getString("table_name")), new long[] {
                                rows == null ? 0 : rows, megabytes == null ? 0 : megabytes * 1024 * 1024});
                    });
        } catch (DataAccessException e) {
            log.warn("Redshift row estimates are not readable: {}", e.getMostSpecificCause().getMessage());
        }
        return stats;
    }

    private Map<String, List<ConstraintMeta>> readConstraints(SchemaFilter filter) {
        CatalogRows.Constraints constraints = new CatalogRows.Constraints();
        try {
            jdbc.sql(" " + """
                    select k.table_schema, k.table_name, k.constraint_name, c.constraint_type, k.column_name,
                           u.table_schema as ref_schema, u.table_name as ref_table, u.column_name as ref_column
                    from information_schema.key_column_usage k
                    join information_schema.table_constraints c
                         on c.constraint_schema = k.constraint_schema and c.constraint_name = k.constraint_name
                    left join information_schema.constraint_column_usage u
                         on c.constraint_type = 'FOREIGN KEY' and u.constraint_schema = k.constraint_schema
                        and u.constraint_name = k.constraint_name
                    where k.table_schema not in %s
                      and c.constraint_type in ('PRIMARY KEY', 'UNIQUE', 'FOREIGN KEY')
                    order by k.table_schema, k.table_name, k.constraint_name, k.ordinal_position, u.column_name"""
                            .formatted(SYSTEM_SCHEMAS))
                    .query((ResultSet rs) -> {
                        String schema = rs.getString("table_schema");
                        if (!filter.accepts(schema)) {
                            return;
                        }
                        ConstraintType type = switch (rs.getString("constraint_type")) {
                            case "PRIMARY KEY" -> ConstraintType.PRIMARY_KEY;
                            case "UNIQUE" -> ConstraintType.UNIQUE;
                            default -> ConstraintType.FOREIGN_KEY;
                        };
                        CatalogRows.PendingConstraint c = constraints.get(schema, rs.getString("table_name"),
                                rs.getString("constraint_name"), type);
                        String column = rs.getString("column_name");
                        if (!c.columns.contains(column)) {
                            c.columns.add(column);
                        }
                        String ref = rs.getString("ref_column");
                        if (type == ConstraintType.FOREIGN_KEY && ref != null && !c.refColumns.contains(ref)) {
                            c.refSchema = rs.getString("ref_schema");
                            c.refTable = rs.getString("ref_table");
                            c.refColumns.add(ref);
                        }
                    });
        } catch (DataAccessException e) {
            log.warn("Redshift keys are not readable: {}", e.getMostSpecificCause().getMessage());
        }
        return constraints.byTable(".");
    }
}
