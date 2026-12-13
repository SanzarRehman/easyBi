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
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Snowflake metadata of the connection's database, from its {@code INFORMATION_SCHEMA} (objects the role can see).
 * Row counts and sizes are Snowflake's own ({@code ROW_COUNT}, {@code BYTES}); no table is read. Keys are not in
 * INFORMATION_SCHEMA per column, so they come from {@code SHOW PRIMARY|UNIQUE|IMPORTED KEYS IN DATABASE}
 * (informational in Snowflake: declared, not enforced); a role that may not run them gets tables without keys.
 * Snowflake has no indexes.
 */
public class SnowflakeMetadataAdapter implements MetadataAdapter {

    private static final Logger log = LoggerFactory.getLogger(SnowflakeMetadataAdapter.class);
    static final String NOT_SYSTEM = "table_schema <> 'INFORMATION_SCHEMA'";

    private final JdbcClient jdbc;

    public SnowflakeMetadataAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public SourceSnapshot readSnapshot(SchemaFilter filter) {
        String version = "Snowflake " + jdbc.sql("select current_version()").query(String.class).single();
        List<SchemaMeta> schemas = jdbc.sql("select schema_name, comment from information_schema.schemata "
                        + "where schema_name <> 'INFORMATION_SCHEMA' order by schema_name")
                .query((rs, i) -> new SchemaMeta(rs.getString("schema_name"), blankToNull(rs.getString("comment"))))
                .list().stream().filter(s -> filter.accepts(s.name())).toList();
        Map<String, List<ColumnMeta>> columns = readColumns(filter);
        Map<String, List<ConstraintMeta>> constraints = readConstraints(filter);
        Map<String, String> views = new HashMap<>();
        jdbc.sql("select table_schema, table_name, view_definition from information_schema.views where "
                        + NOT_SYSTEM)
                .query((ResultSet rs) -> {
                    views.put(key(rs.getString("table_schema"), rs.getString("table_name")),
                            rs.getString("view_definition"));
                });
        List<TableMeta> tables = new ArrayList<>();
        jdbc.sql(" " + """
                select table_schema, table_name, table_type, comment, row_count, bytes
                from information_schema.tables
                where %s and table_type in ('BASE TABLE', 'VIEW', 'MATERIALIZED VIEW', 'EXTERNAL TABLE')
                order by table_schema, table_name""".formatted(NOT_SYSTEM))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("table_schema");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    String name = rs.getString("table_name");
                    String k = key(schema, name);
                    ObjectType type = switch (rs.getString("table_type")) {
                        case "VIEW" -> ObjectType.VIEW;
                        case "MATERIALIZED VIEW" -> ObjectType.MATERIALIZED_VIEW;
                        case "EXTERNAL TABLE" -> ObjectType.FOREIGN_TABLE;
                        default -> ObjectType.TABLE;
                    };
                    boolean view = type == ObjectType.VIEW;
                    tables.add(new TableMeta(schema, name, type, blankToNull(rs.getString("comment")),
                            views.get(k), view ? null : nullableLong(rs, "row_count"),
                            view ? null : nullableLong(rs, "bytes"), columns.getOrDefault(k, List.of()),
                            constraints.getOrDefault(k, List.of()), List.of()));
                });
        return new SourceSnapshot(version, schemas, tables);
    }

    private Map<String, List<ColumnMeta>> readColumns(SchemaFilter filter) {
        Map<String, List<ColumnMeta>> byTable = new HashMap<>();
        jdbc.sql(" " + """
                select table_schema, table_name, column_name, ordinal_position, data_type,
                       character_maximum_length as char_length, numeric_precision, numeric_scale, is_nullable,
                       column_default, comment
                from information_schema.columns
                where %s""".formatted(NOT_SYSTEM))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("table_schema");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    Integer charLength = nullableInt(rs, "char_length");
                    Integer precision = nullableInt(rs, "numeric_precision");
                    Integer scale = nullableInt(rs, "numeric_scale");
                    String type = dataType(rs.getString("data_type"), charLength, precision, scale);
                    boolean number = type.startsWith("number");
                    byTable.computeIfAbsent(key(schema, rs.getString("table_name")), k -> new ArrayList<>())
                            .add(new ColumnMeta(rs.getString("column_name"), rs.getInt("ordinal_position"), type,
                                    type.startsWith("varchar") ? charLength : null, number ? precision : null,
                                    number ? scale : null, "YES".equals(rs.getString("is_nullable")),
                                    rs.getString("column_default"), blankToNull(rs.getString("comment"))));
                });
        return byTable;
    }

    /** {@code number(38,0)}, {@code varchar(16777216)}, {@code timestamp_ntz}, {@code variant}. */
    static String dataType(String raw, Integer charLength, Integer precision, Integer scale) {
        String type = raw == null ? "unknown" : raw.toLowerCase(Locale.ROOT);
        if (type.equals("number") && precision != null) {
            return "number(" + precision + "," + (scale == null ? 0 : scale) + ")";
        }
        if (type.equals("text")) {
            return charLength == null ? "varchar" : "varchar(" + charLength + ")";
        }
        return type;
    }

    /** One row of a SHOW ... KEYS command. */
    record KeyRow(String schema, String table, String name, ConstraintType type, int sequence, String column,
                  String refSchema, String refTable, String refColumn) {
    }

    private Map<String, List<ConstraintMeta>> readConstraints(SchemaFilter filter) {
        List<KeyRow> rows = new ArrayList<>();
        show("show primary keys in database", rs -> rows.add(new KeyRow(rs.getString("schema_name"),
                rs.getString("table_name"), rs.getString("constraint_name"), ConstraintType.PRIMARY_KEY,
                rs.getInt("key_sequence"), rs.getString("column_name"), null, null, null)));
        show("show unique keys in database", rs -> rows.add(new KeyRow(rs.getString("schema_name"),
                rs.getString("table_name"), rs.getString("constraint_name"), ConstraintType.UNIQUE,
                rs.getInt("key_sequence"), rs.getString("column_name"), null, null, null)));
        show("show imported keys in database", rs -> rows.add(new KeyRow(rs.getString("fk_schema_name"),
                rs.getString("fk_table_name"), rs.getString("fk_name"), ConstraintType.FOREIGN_KEY,
                rs.getInt("key_sequence"), rs.getString("fk_column_name"), rs.getString("pk_schema_name"),
                rs.getString("pk_table_name"), rs.getString("pk_column_name"))));
        return constraints(rows, filter);
    }

    /** Key rows (in any order) as constraints, columns in key order. */
    static Map<String, List<ConstraintMeta>> constraints(List<KeyRow> rows, SchemaFilter filter) {
        CatalogRows.Constraints constraints = new CatalogRows.Constraints();
        rows.stream().filter(r -> filter.accepts(r.schema()))
                .sorted(java.util.Comparator.comparing(KeyRow::schema).thenComparing(KeyRow::table)
                        .thenComparing(KeyRow::name).thenComparingInt(KeyRow::sequence))
                .forEach(r -> {
                    CatalogRows.PendingConstraint c = constraints.get(r.schema(), r.table(), r.name(), r.type());
                    c.columns.add(r.column());
                    if (r.type() == ConstraintType.FOREIGN_KEY) {
                        c.refSchema = r.refSchema();
                        c.refTable = r.refTable();
                        c.refColumns.add(r.refColumn());
                    }
                });
        return constraints.byTable(".");
    }

    /** Runs a SHOW command. Without the privilege the keys are left out, not the scan. */
    private void show(String command, org.springframework.jdbc.core.RowCallbackHandler handler) {
        try {
            jdbc.sql(command).query(handler);
        } catch (DataAccessException e) {
            log.warn("Snowflake '{}' failed; keys are left out: {}", command, e.getMostSpecificCause().getMessage());
        }
    }
}
