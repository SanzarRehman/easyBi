package com.easybi.catalog.scan;

import com.easybi.catalog.scan.SourceSnapshot.ColumnMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintType;
import com.easybi.catalog.scan.SourceSnapshot.IndexMeta;
import com.easybi.catalog.scan.SourceSnapshot.IssueObjectType;
import com.easybi.catalog.scan.SourceSnapshot.IssueStage;
import com.easybi.catalog.scan.SourceSnapshot.ObjectIssue;
import com.easybi.catalog.scan.SourceSnapshot.ObjectType;
import com.easybi.catalog.scan.SourceSnapshot.SchemaMeta;
import com.easybi.catalog.scan.SourceSnapshot.TableMeta;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * PostgreSQL metadata extraction straight from {@code pg_catalog}.
 *
 * <p>Five set-based queries read the whole catalog, whatever the table count, instead of one round trip per table.
 * Nothing here touches table data: row counts are the planner's estimates ({@code reltuples}), so no scan of a
 * user table is ever issued (META-08). A table that was never vacuumed or analyzed has no estimate
 * ({@code reltuples = -1}); then the live-row count of the statistics collector is used, and a table whose heap is
 * empty (zero bytes) has 0 rows. Only when neither is known is the estimate left empty. Partitions are folded into
 * their partitioned parent.
 */
public class PostgresMetadataAdapter implements MetadataAdapter {

    private static final String SYSTEM_SCHEMA_FILTER = """
            n.nspname not in ('pg_catalog', 'information_schema')
            and n.nspname not like 'pg\\_toast%' and n.nspname not like 'pg\\_temp\\_%'""";

    private static final String RELATION_FILTER = SYSTEM_SCHEMA_FILTER
            + " and c.relkind in ('r', 'p', 'v', 'm', 'f') and not c.relispartition";

    private final JdbcClient jdbc;

    public PostgresMetadataAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public SourceSnapshot readSnapshot(SchemaFilter filter) {
        String version = jdbc.sql("select version()").query(String.class).single();

        List<SchemaMeta> schemas = readSchemas(jdbc, filter);
        Map<String, List<ColumnMeta>> columns = readColumns(jdbc, filter);
        Map<String, List<ConstraintMeta>> constraints = readConstraints(jdbc, filter);
        Map<String, List<IndexMeta>> indexes = readIndexes(jdbc, filter);
        List<TableMeta> tables = readTables(jdbc, filter, columns, constraints, indexes);
        return new SourceSnapshot(version, schemas, tables, readIssues(jdbc, filter));
    }

    /**
     * Objects the scan account can see but not read (META-15): schemas without USAGE (their tables are invisible)
     * and tables or views without SELECT (catalogued, but they cannot be queried or profiled).
     */
    private static List<ObjectIssue> readIssues(JdbcClient jdbc, SchemaFilter filter) {
        List<ObjectIssue> issues = new ArrayList<>();
        jdbc.sql("""
                        select n.nspname as name from pg_namespace n
                        where %s and not has_schema_privilege(n.oid, 'USAGE') order by n.nspname"""
                        .formatted(SYSTEM_SCHEMA_FILTER))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("name");
                    if (filter.accepts(schema)) {
                        issues.add(new ObjectIssue(schema, null, IssueObjectType.SCHEMA, IssueStage.SCHEMA_ACCESS,
                                "The scan account has no USAGE privilege on this schema; its objects are not listed"));
                    }
                });
        jdbc.sql("""
                        select n.nspname as schema_name, c.relname as table_name, c.relkind
                        from pg_class c join pg_namespace n on n.oid = c.relnamespace
                        where %s and has_schema_privilege(n.oid, 'USAGE') and not has_table_privilege(c.oid, 'SELECT')
                        order by n.nspname, c.relname""".formatted(RELATION_FILTER))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (filter.accepts(schema)) {
                        String kind = rs.getString("relkind");
                        boolean view = "v".equals(kind) || "m".equals(kind);
                        issues.add(new ObjectIssue(schema, rs.getString("table_name"),
                                view ? IssueObjectType.VIEW : IssueObjectType.TABLE, IssueStage.PRIVILEGES,
                                "The scan account has no SELECT privilege; the object cannot be queried or profiled"));
                    }
                });
        return issues;
    }

    private static List<SchemaMeta> readSchemas(JdbcClient jdbc, SchemaFilter filter) {
        return jdbc.sql("""
                        select n.nspname as name, obj_description(n.oid, 'pg_namespace') as comment
                        from pg_namespace n
                        where %s and has_schema_privilege(n.oid, 'USAGE')
                        order by n.nspname""".formatted(SYSTEM_SCHEMA_FILTER))
                .query((rs, i) -> new SchemaMeta(rs.getString("name"), rs.getString("comment")))
                .list().stream()
                .filter(s -> filter.accepts(s.name()))
                .toList();
    }

    private static List<TableMeta> readTables(JdbcClient jdbc, SchemaFilter filter,
                                              Map<String, List<ColumnMeta>> columns,
                                              Map<String, List<ConstraintMeta>> constraints,
                                              Map<String, List<IndexMeta>> indexes) {
        List<TableMeta> tables = new ArrayList<>();
        jdbc.sql("""
                select n.nspname as schema_name, c.relname as table_name, c.relkind,
                       obj_description(c.oid, 'pg_class') as comment,
                       case when c.relkind in ('v', 'm') then pg_get_viewdef(c.oid) end as view_definition,
                       case when c.reltuples >= 0 then c.reltuples::bigint
                            when pg_stat_get_live_tuples(c.oid) > 0 then pg_stat_get_live_tuples(c.oid)
                            when c.relkind in ('r', 'm') and pg_relation_size(c.oid) = 0 then 0
                       end as row_estimate,
                       case when c.relkind in ('r', 'm') then pg_total_relation_size(c.oid) end as size_bytes
                from pg_class c
                join pg_namespace n on n.oid = c.relnamespace
                where %s and has_schema_privilege(n.oid, 'USAGE')
                order by n.nspname, c.relname""".formatted(RELATION_FILTER))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    String name = rs.getString("table_name");
                    String key = key(schema, name);
                    tables.add(new TableMeta(schema, name, objectType(rs.getString("relkind")),
                            rs.getString("comment"), rs.getString("view_definition"),
                            nullableLong(rs, "row_estimate"), nullableLong(rs, "size_bytes"),
                            columns.getOrDefault(key, List.of()), constraints.getOrDefault(key, List.of()),
                            indexes.getOrDefault(key, List.of())));
                });
        return tables;
    }

    private static Map<String, List<ColumnMeta>> readColumns(JdbcClient jdbc, SchemaFilter filter) {
        Map<String, List<ColumnMeta>> byTable = new HashMap<>();
        jdbc.sql("""
                select n.nspname as schema_name, c.relname as table_name, a.attname, a.attnum,
                       format_type(a.atttypid, a.atttypmod) as data_type,
                       case when t.typname in ('varchar', 'bpchar') and a.atttypmod > 4 then a.atttypmod - 4 end
                           as char_length,
                       case when t.typname = 'numeric' and a.atttypmod > 4 then ((a.atttypmod - 4) >> 16) & 65535 end
                           as numeric_precision,
                       case when t.typname = 'numeric' and a.atttypmod > 4 then (a.atttypmod - 4) & 65535 end
                           as numeric_scale,
                       not a.attnotnull as nullable,
                       pg_get_expr(d.adbin, d.adrelid) as default_value,
                       col_description(c.oid, a.attnum) as comment
                from pg_attribute a
                join pg_class c on c.oid = a.attrelid
                join pg_namespace n on n.oid = c.relnamespace
                join pg_type t on t.oid = a.atttypid
                left join pg_attrdef d on d.adrelid = a.attrelid and d.adnum = a.attnum
                where %s and a.attnum > 0 and not a.attisdropped""".formatted(RELATION_FILTER))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    byTable.computeIfAbsent(key(schema, rs.getString("table_name")), k -> new ArrayList<>())
                            .add(new ColumnMeta(rs.getString("attname"), rs.getInt("attnum"),
                                    rs.getString("data_type"), nullableInt(rs, "char_length"),
                                    nullableInt(rs, "numeric_precision"), nullableInt(rs, "numeric_scale"),
                                    rs.getBoolean("nullable"), rs.getString("default_value"),
                                    rs.getString("comment")));
                });
        return byTable;
    }

    private static Map<String, List<ConstraintMeta>> readConstraints(JdbcClient jdbc, SchemaFilter filter) {
        Map<String, List<ConstraintMeta>> byTable = new HashMap<>();
        jdbc.sql("""
                select n.nspname as schema_name, c.relname as table_name, con.conname, con.contype,
                       array(select a.attname::text
                             from unnest(con.conkey) with ordinality k(attnum, ord)
                             join pg_attribute a on a.attrelid = con.conrelid and a.attnum = k.attnum
                             order by k.ord) as columns,
                       fn.nspname as ref_schema, fc.relname as ref_table,
                       array(select a.attname::text
                             from unnest(con.confkey) with ordinality k(attnum, ord)
                             join pg_attribute a on a.attrelid = con.confrelid and a.attnum = k.attnum
                             order by k.ord) as ref_columns,
                       pg_get_constraintdef(con.oid) as definition
                from pg_constraint con
                join pg_class c on c.oid = con.conrelid
                join pg_namespace n on n.oid = c.relnamespace
                left join pg_class fc on fc.oid = con.confrelid
                left join pg_namespace fn on fn.oid = fc.relnamespace
                where %s and con.contype in ('p', 'u', 'f', 'c')""".formatted(RELATION_FILTER))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    byTable.computeIfAbsent(key(schema, rs.getString("table_name")), k -> new ArrayList<>())
                            .add(new ConstraintMeta(rs.getString("conname"), constraintType(rs.getString("contype")),
                                    textArray(rs, "columns"), rs.getString("ref_schema"), rs.getString("ref_table"),
                                    textArray(rs, "ref_columns"), rs.getString("definition")));
                });
        return byTable;
    }

    private static Map<String, List<IndexMeta>> readIndexes(JdbcClient jdbc, SchemaFilter filter) {
        Map<String, List<IndexMeta>> byTable = new HashMap<>();
        jdbc.sql("""
                select n.nspname as schema_name, c.relname as table_name, i.relname as index_name,
                       x.indisunique, x.indisprimary,
                       array(select coalesce(a.attname::text, '(expression)')
                             from unnest(x.indkey::int2[]) with ordinality k(attnum, ord)
                             left join pg_attribute a on a.attrelid = x.indrelid and a.attnum = k.attnum
                             where k.ord <= x.indnkeyatts
                             order by k.ord) as columns,
                       pg_get_indexdef(x.indexrelid) as definition
                from pg_index x
                join pg_class c on c.oid = x.indrelid
                join pg_class i on i.oid = x.indexrelid
                join pg_namespace n on n.oid = c.relnamespace
                where %s""".formatted(RELATION_FILTER))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    byTable.computeIfAbsent(key(schema, rs.getString("table_name")), k -> new ArrayList<>())
                            .add(new IndexMeta(rs.getString("index_name"), rs.getBoolean("indisunique"),
                                    rs.getBoolean("indisprimary"), textArray(rs, "columns"),
                                    rs.getString("definition")));
                });
        return byTable;
    }

    static ObjectType objectType(String relkind) {
        return switch (relkind) {
            case "r" -> ObjectType.TABLE;
            case "p" -> ObjectType.PARTITIONED_TABLE;
            case "v" -> ObjectType.VIEW;
            case "m" -> ObjectType.MATERIALIZED_VIEW;
            case "f" -> ObjectType.FOREIGN_TABLE;
            default -> throw new IllegalArgumentException("Unsupported relkind: " + relkind);
        };
    }

    static ConstraintType constraintType(String contype) {
        return switch (contype) {
            case "p" -> ConstraintType.PRIMARY_KEY;
            case "u" -> ConstraintType.UNIQUE;
            case "f" -> ConstraintType.FOREIGN_KEY;
            case "c" -> ConstraintType.CHECK;
            default -> throw new IllegalArgumentException("Unsupported contype: " + contype);
        };
    }

    private static String key(String schema, String table) {
        return schema + '\u0000' + table;
    }

    private static List<String> textArray(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        if (array == null) {
            return List.of();
        }
        return Arrays.asList((String[]) array.getArray());
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }
}
