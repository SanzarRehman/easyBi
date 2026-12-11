package com.easybi.catalog.scan;

import static com.easybi.catalog.scan.CatalogRows.blankToNull;
import static com.easybi.catalog.scan.CatalogRows.key;
import static com.easybi.catalog.scan.CatalogRows.nullableLong;

import com.easybi.catalog.scan.SourceSnapshot.ColumnMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintMeta;
import com.easybi.catalog.scan.SourceSnapshot.ConstraintType;
import com.easybi.catalog.scan.SourceSnapshot.IndexMeta;
import com.easybi.catalog.scan.SourceSnapshot.ObjectType;
import com.easybi.catalog.scan.SourceSnapshot.SchemaMeta;
import com.easybi.catalog.scan.SourceSnapshot.TableMeta;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * SQL Server metadata from the {@code sys} catalog views of the connected database. Descriptions come from
 * {@code MS_Description} extended properties; row counts from {@code sys.partitions} (no table is read). Sizes are
 * not read (they need VIEW DATABASE STATE).
 */
public class SqlServerMetadataAdapter implements MetadataAdapter {

    private static final String USER_SCHEMA = """
            s.name not in ('sys', 'INFORMATION_SCHEMA', 'guest') and s.name not like 'db[_]%'""";

    private static final String USER_OBJECT = "o.type in ('U', 'V') and o.is_ms_shipped = 0 and " + USER_SCHEMA;

    private static final Set<String> CHAR_TYPES = Set.of("varchar", "char", "varbinary", "binary");
    private static final Set<String> NCHAR_TYPES = Set.of("nvarchar", "nchar");

    private final JdbcClient jdbc;

    public SqlServerMetadataAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public SourceSnapshot readSnapshot(SchemaFilter filter) {
        String version = jdbc.sql("select @@version").query(String.class).single();
        List<SchemaMeta> schemas = jdbc.sql("""
                        select s.name as name, cast(ep.value as nvarchar(4000)) as comment
                        from sys.schemas s
                        left join sys.extended_properties ep on ep.class = 3 and ep.major_id = s.schema_id
                             and ep.minor_id = 0 and ep.name = 'MS_Description'
                        where %s order by s.name""".formatted(USER_SCHEMA))
                .query((rs, i) -> new SchemaMeta(rs.getString("name"), rs.getString("comment")))
                .list().stream().filter(s -> filter.accepts(s.name())).toList();
        Map<String, List<ColumnMeta>> columns = readColumns(filter);
        Map<String, List<ConstraintMeta>> constraints = readConstraints(filter);
        Map<String, List<IndexMeta>> indexes = readIndexes(filter);

        List<TableMeta> tables = new ArrayList<>();
        jdbc.sql("""
                select s.name as schema_name, o.name as table_name, o.type as object_type,
                       cast(ep.value as nvarchar(4000)) as comment,
                       case when o.type = 'V' then object_definition(o.object_id) end as view_definition,
                       (select sum(p.rows) from sys.partitions p
                        where p.object_id = o.object_id and p.index_id in (0, 1)) as row_estimate
                from sys.objects o
                join sys.schemas s on s.schema_id = o.schema_id
                left join sys.extended_properties ep on ep.class = 1 and ep.major_id = o.object_id
                     and ep.minor_id = 0 and ep.name = 'MS_Description'
                where %s
                order by s.name, o.name""".formatted(USER_OBJECT))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    String name = rs.getString("table_name");
                    boolean view = "V".equals(rs.getString("object_type").trim());
                    String k = key(schema, name);
                    tables.add(new TableMeta(schema, name, view ? ObjectType.VIEW : ObjectType.TABLE,
                            rs.getString("comment"), rs.getString("view_definition"),
                            view ? null : nullableLong(rs, "row_estimate"), null,
                            columns.getOrDefault(k, List.of()), constraints.getOrDefault(k, List.of()),
                            indexes.getOrDefault(k, List.of())));
                });
        return new SourceSnapshot(version, schemas, tables);
    }

    private Map<String, List<ColumnMeta>> readColumns(SchemaFilter filter) {
        Map<String, List<ColumnMeta>> byTable = new HashMap<>();
        jdbc.sql("""
                select s.name as schema_name, o.name as table_name, c.name as column_name, c.column_id,
                       t.name as type_name, c.max_length, c.precision, c.scale, c.is_nullable,
                       object_definition(c.default_object_id) as default_value,
                       cast(ep.value as nvarchar(4000)) as comment
                from sys.columns c
                join sys.objects o on o.object_id = c.object_id
                join sys.schemas s on s.schema_id = o.schema_id
                join sys.types t on t.user_type_id = c.user_type_id
                left join sys.extended_properties ep on ep.class = 1 and ep.major_id = c.object_id
                     and ep.minor_id = c.column_id and ep.name = 'MS_Description'
                where %s""".formatted(USER_OBJECT))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    byTable.computeIfAbsent(key(schema, rs.getString("table_name")), k -> new ArrayList<>())
                            .add(column(rs));
                });
        return byTable;
    }

    private static ColumnMeta column(ResultSet rs) throws SQLException {
        String type = rs.getString("type_name").toLowerCase(Locale.ROOT);
        int maxLength = rs.getInt("max_length");
        int precision = rs.getInt("precision");
        int scale = rs.getInt("scale");
        Integer charLength = null;
        Integer numericPrecision = null;
        Integer numericScale = null;
        String dataType = type;
        if (CHAR_TYPES.contains(type) || NCHAR_TYPES.contains(type)) {
            charLength = maxLength < 0 ? null : NCHAR_TYPES.contains(type) ? maxLength / 2 : maxLength;
            dataType = type + "(" + (charLength == null ? "max" : charLength) + ")";
        } else if (type.equals("decimal") || type.equals("numeric")) {
            numericPrecision = precision;
            numericScale = scale;
            dataType = type + "(" + precision + "," + scale + ")";
        } else if (type.equals("timestamp")) {
            dataType = "rowversion";
        }
        return new ColumnMeta(rs.getString("column_name"), rs.getInt("column_id"), dataType, charLength,
                numericPrecision, numericScale, rs.getBoolean("is_nullable"), rs.getString("default_value"),
                blankToNull(rs.getString("comment")));
    }

    private Map<String, List<ConstraintMeta>> readConstraints(SchemaFilter filter) {
        CatalogRows.Constraints constraints = new CatalogRows.Constraints();
        jdbc.sql("""
                select s.name as schema_name, o.name as table_name, kc.name as constraint_name, kc.type as kind,
                       col.name as column_name
                from sys.key_constraints kc
                join sys.objects o on o.object_id = kc.parent_object_id
                join sys.schemas s on s.schema_id = o.schema_id
                join sys.index_columns ic on ic.object_id = kc.parent_object_id and ic.index_id = kc.unique_index_id
                join sys.columns col on col.object_id = ic.object_id and col.column_id = ic.column_id
                where %s
                order by s.name, o.name, kc.name, ic.key_ordinal""".formatted(USER_OBJECT))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (filter.accepts(schema)) {
                        constraints.get(schema, rs.getString("table_name"), rs.getString("constraint_name"),
                                        "PK".equals(rs.getString("kind").trim()) ? ConstraintType.PRIMARY_KEY
                                                : ConstraintType.UNIQUE)
                                .columns.add(rs.getString("column_name"));
                    }
                });
        jdbc.sql("""
                select s.name as schema_name, o.name as table_name, fk.name as constraint_name,
                       pc.name as column_name, rs.name as ref_schema, ro.name as ref_table, rc.name as ref_column
                from sys.foreign_keys fk
                join sys.foreign_key_columns fkc on fkc.constraint_object_id = fk.object_id
                join sys.objects o on o.object_id = fk.parent_object_id
                join sys.schemas s on s.schema_id = o.schema_id
                join sys.columns pc on pc.object_id = fkc.parent_object_id and pc.column_id = fkc.parent_column_id
                join sys.objects ro on ro.object_id = fk.referenced_object_id
                join sys.schemas rs on rs.schema_id = ro.schema_id
                join sys.columns rc on rc.object_id = fkc.referenced_object_id
                     and rc.column_id = fkc.referenced_column_id
                where %s
                order by s.name, o.name, fk.name, fkc.constraint_column_id""".formatted(USER_OBJECT))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (filter.accepts(schema)) {
                        CatalogRows.PendingConstraint c = constraints.get(schema, rs.getString("table_name"),
                                rs.getString("constraint_name"), ConstraintType.FOREIGN_KEY);
                        c.columns.add(rs.getString("column_name"));
                        c.refSchema = rs.getString("ref_schema");
                        c.refTable = rs.getString("ref_table");
                        c.refColumns.add(rs.getString("ref_column"));
                    }
                });
        jdbc.sql("""
                select s.name as schema_name, o.name as table_name, cc.name as constraint_name, cc.definition
                from sys.check_constraints cc
                join sys.objects o on o.object_id = cc.parent_object_id
                join sys.schemas s on s.schema_id = o.schema_id
                where %s""".formatted(USER_OBJECT))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (filter.accepts(schema)) {
                        constraints.get(schema, rs.getString("table_name"), rs.getString("constraint_name"),
                                ConstraintType.CHECK).definition = "CHECK " + rs.getString("definition");
                    }
                });
        return constraints.byTable(".");
    }

    private Map<String, List<IndexMeta>> readIndexes(SchemaFilter filter) {
        CatalogRows.Indexes indexes = new CatalogRows.Indexes();
        jdbc.sql("""
                select s.name as schema_name, o.name as table_name, i.name as index_name, i.is_unique,
                       i.is_primary_key, i.filter_definition, col.name as column_name
                from sys.indexes i
                join sys.objects o on o.object_id = i.object_id
                join sys.schemas s on s.schema_id = o.schema_id
                join sys.index_columns ic on ic.object_id = i.object_id and ic.index_id = i.index_id
                     and ic.is_included_column = 0
                join sys.columns col on col.object_id = ic.object_id and col.column_id = ic.column_id
                where %s and i.name is not null
                order by s.name, o.name, i.name, ic.key_ordinal""".formatted(USER_OBJECT))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (filter.accepts(schema)) {
                        CatalogRows.PendingIndex index = indexes.get(schema, rs.getString("table_name"),
                                rs.getString("index_name"), rs.getBoolean("is_unique"),
                                rs.getBoolean("is_primary_key"));
                        index.columns.add(rs.getString("column_name"));
                        index.filter = rs.getString("filter_definition");
                    }
                });
        return indexes.byTable(".");
    }
}
