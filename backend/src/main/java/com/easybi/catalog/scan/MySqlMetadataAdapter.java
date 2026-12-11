package com.easybi.catalog.scan;

import static com.easybi.catalog.scan.CatalogRows.blankToNull;
import static com.easybi.catalog.scan.CatalogRows.key;
import static com.easybi.catalog.scan.CatalogRows.nullableInt;
import static com.easybi.catalog.scan.CatalogRows.nullableLong;

import com.easybi.catalog.scan.SourceSnapshot.ColumnMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintType;
import com.easybi.catalog.scan.SourceSnapshot.IndexMeta;
import com.easybi.catalog.scan.SourceSnapshot.ObjectType;
import com.easybi.catalog.scan.SourceSnapshot.SchemaMeta;
import com.easybi.catalog.scan.SourceSnapshot.TableMeta;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * MySQL 8 / MariaDB metadata from {@code information_schema}: in MySQL a "schema" is a database. Five set-based
 * queries read every table, column, key and index at once. Row counts are InnoDB's estimates
 * ({@code TABLE_ROWS}); no user table is ever read. Check constraints are not read.
 */
public class MySqlMetadataAdapter implements MetadataAdapter {

    static final String SYSTEM_SCHEMAS = "('mysql', 'information_schema', 'performance_schema', 'sys')";

    private final JdbcClient jdbc;

    public MySqlMetadataAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public SourceSnapshot readSnapshot(SchemaFilter filter) {
        String version = jdbc.sql("select version()").query(String.class).single();
        List<SchemaMeta> schemas = jdbc.sql("""
                        select schema_name as name from information_schema.schemata
                        where schema_name not in %s order by schema_name""".formatted(SYSTEM_SCHEMAS))
                .query((rs, i) -> new SchemaMeta(rs.getString("name"), null))
                .list().stream().filter(s -> filter.accepts(s.name())).toList();
        Map<String, List<ColumnMeta>> columns = readColumns(filter);
        Map<String, List<ConstraintMeta>> constraints = readConstraints(filter);
        Map<String, List<IndexMeta>> indexes = readIndexes(filter);

        List<TableMeta> tables = new ArrayList<>();
        jdbc.sql("""
                select t.table_schema as schema_name, t.table_name as table_name, t.table_type as table_type,
                       t.table_comment as table_comment, t.table_rows as table_rows,
                       t.data_length + t.index_length as size_bytes, v.view_definition as view_definition
                from information_schema.tables t
                left join information_schema.views v
                       on v.table_schema = t.table_schema and v.table_name = t.table_name
                where t.table_schema not in %s
                  and t.table_type in ('BASE TABLE', 'VIEW', 'SYSTEM VERSIONED')
                order by t.table_schema, t.table_name""".formatted(SYSTEM_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    String name = rs.getString("table_name");
                    boolean view = "VIEW".equals(rs.getString("table_type"));
                    String k = key(schema, name);
                    tables.add(new TableMeta(schema, name, view ? ObjectType.VIEW : ObjectType.TABLE,
                            view ? null : blankToNull(rs.getString("table_comment")),
                            view ? rs.getString("view_definition") : null,
                            view ? null : nullableLong(rs, "table_rows"),
                            view ? null : nullableLong(rs, "size_bytes"),
                            columns.getOrDefault(k, List.of()), constraints.getOrDefault(k, List.of()),
                            indexes.getOrDefault(k, List.of())));
                });
        return new SourceSnapshot(version, schemas, tables);
    }

    private Map<String, List<ColumnMeta>> readColumns(SchemaFilter filter) {
        Map<String, List<ColumnMeta>> byTable = new HashMap<>();
        jdbc.sql("""
                select table_schema as schema_name, table_name as table_name, column_name as column_name,
                       ordinal_position as ordinal_position, column_type as column_type,
                       character_maximum_length as char_length, numeric_precision as numeric_precision,
                       numeric_scale as numeric_scale, is_nullable as is_nullable, column_default as column_default,
                       column_comment as column_comment
                from information_schema.columns
                where table_schema not in %s""".formatted(SYSTEM_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    String type = rs.getString("column_type");
                    boolean decimal = type != null && (type.startsWith("decimal") || type.startsWith("numeric"));
                    byTable.computeIfAbsent(key(schema, rs.getString("table_name")), k -> new ArrayList<>())
                            .add(new ColumnMeta(rs.getString("column_name"), rs.getInt("ordinal_position"), type,
                                    nullableInt(rs, "char_length"),
                                    decimal ? nullableInt(rs, "numeric_precision") : null,
                                    decimal ? nullableInt(rs, "numeric_scale") : null,
                                    "YES".equals(rs.getString("is_nullable")), rs.getString("column_default"),
                                    blankToNull(rs.getString("column_comment"))));
                });
        return byTable;
    }

    private Map<String, List<ConstraintMeta>> readConstraints(SchemaFilter filter) {
        CatalogRows.Constraints constraints = new CatalogRows.Constraints();
        jdbc.sql("""
                select k.table_schema as schema_name, k.table_name as table_name,
                       k.constraint_name as constraint_name, c.constraint_type as constraint_type,
                       k.column_name as column_name, k.referenced_table_schema as ref_schema,
                       k.referenced_table_name as ref_table, k.referenced_column_name as ref_column
                from information_schema.key_column_usage k
                join information_schema.table_constraints c
                     on c.constraint_schema = k.constraint_schema and c.constraint_name = k.constraint_name
                    and c.table_schema = k.table_schema and c.table_name = k.table_name
                where k.table_schema not in %s
                  and c.constraint_type in ('PRIMARY KEY', 'UNIQUE', 'FOREIGN KEY')
                order by k.table_schema, k.table_name, k.constraint_name, k.ordinal_position"""
                        .formatted(SYSTEM_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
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
                    c.columns.add(rs.getString("column_name"));
                    if (type == ConstraintType.FOREIGN_KEY) {
                        c.refSchema = rs.getString("ref_schema");
                        c.refTable = rs.getString("ref_table");
                        c.refColumns.add(rs.getString("ref_column"));
                    }
                });
        return constraints.byTable(".");
    }

    private Map<String, List<IndexMeta>> readIndexes(SchemaFilter filter) {
        CatalogRows.Indexes indexes = new CatalogRows.Indexes();
        jdbc.sql("""
                select table_schema as schema_name, table_name as table_name, index_name as index_name,
                       non_unique as non_unique, column_name as column_name
                from information_schema.statistics
                where table_schema not in %s
                order by table_schema, table_name, index_name, seq_in_index""".formatted(SYSTEM_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    String name = rs.getString("index_name");
                    String column = rs.getString("column_name");
                    indexes.get(schema, rs.getString("table_name"), name, rs.getInt("non_unique") == 0,
                            "PRIMARY".equals(name)).columns.add(column == null ? "(expression)" : column);
                });
        return indexes.byTable(".");
    }
}
