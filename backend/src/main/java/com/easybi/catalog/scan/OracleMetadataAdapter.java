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
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Oracle 12.2+ metadata from the {@code ALL_*} dictionary views: everything the account can see in schemas that are
 * not Oracle-maintained. Row counts are the optimizer statistics ({@code NUM_ROWS}); no user table is read. Column
 * defaults and check constraints are LONG columns in the dictionary and are not read; view text is the first 4000
 * characters ({@code TEXT_VC}).
 */
public class OracleMetadataAdapter implements MetadataAdapter {

    static final String USER_SCHEMAS = "(select username from all_users where oracle_maintained = 'N')";

    private final JdbcClient jdbc;

    public OracleMetadataAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public SourceSnapshot readSnapshot(SchemaFilter filter) {
        String version = jdbc.sql("select banner from v$version where rownum = 1").query(String.class).single();
        List<SchemaMeta> schemas = jdbc.sql("select username as name from all_users where oracle_maintained = 'N' "
                        + "order by username")
                .query((rs, i) -> new SchemaMeta(rs.getString("name"), null))
                .list().stream().filter(s -> filter.accepts(s.name())).toList();
        Map<String, List<ColumnMeta>> columns = readColumns(filter);
        Map<String, List<ConstraintMeta>> constraints = readConstraints(filter);
        Map<String, List<IndexMeta>> indexes = readIndexes(filter);
        Set<String> materialized = new HashSet<>();
        jdbc.sql("select owner, mview_name from all_mviews where owner in " + USER_SCHEMAS)
                .query((ResultSet rs) -> {
                    materialized.add(key(rs.getString("owner"), rs.getString("mview_name")));
                });

        List<TableMeta> tables = new ArrayList<>();
        jdbc.sql(" " + """
                select t.owner as schema_name, t.table_name as table_name, t.partitioned as partitioned,
                       c.comments as table_comment, t.num_rows as row_estimate
                from all_tables t
                left join all_tab_comments c on c.owner = t.owner and c.table_name = t.table_name
                where t.owner in %s and t.nested = 'NO' and t.secondary = 'N' and t.dropped = 'NO'
                  and (t.iot_type is null or t.iot_type = 'IOT')
                order by t.owner, t.table_name""".formatted(USER_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    String name = rs.getString("table_name");
                    String k = key(schema, name);
                    ObjectType type = materialized.contains(k) ? ObjectType.MATERIALIZED_VIEW
                            : "YES".equals(rs.getString("partitioned")) ? ObjectType.PARTITIONED_TABLE
                            : ObjectType.TABLE;
                    tables.add(new TableMeta(schema, name, type, blankToNull(rs.getString("table_comment")), null,
                            nullableLong(rs, "row_estimate"), null, columns.getOrDefault(k, List.of()),
                            constraints.getOrDefault(k, List.of()), indexes.getOrDefault(k, List.of())));
                });
        jdbc.sql(" " + """
                select v.owner as schema_name, v.view_name as table_name, v.text_vc as view_definition,
                       c.comments as table_comment
                from all_views v
                left join all_tab_comments c on c.owner = v.owner and c.table_name = v.view_name
                where v.owner in %s
                order by v.owner, v.view_name""".formatted(USER_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    String name = rs.getString("table_name");
                    String k = key(schema, name);
                    tables.add(new TableMeta(schema, name, ObjectType.VIEW, blankToNull(rs.getString("table_comment")),
                            rs.getString("view_definition"), null, null, columns.getOrDefault(k, List.of()),
                            List.of(), List.of()));
                });
        return new SourceSnapshot(version, schemas, tables);
    }

    private Map<String, List<ColumnMeta>> readColumns(SchemaFilter filter) {
        Map<String, List<ColumnMeta>> byTable = new HashMap<>();
        jdbc.sql(" " + """
                select c.owner as schema_name, c.table_name as table_name, c.column_name as column_name,
                       c.column_id as column_id, c.data_type as data_type, c.char_length as char_length,
                       c.data_precision as data_precision, c.data_scale as data_scale, c.nullable as nullable,
                       m.comments as column_comment
                from all_tab_columns c
                left join all_col_comments m on m.owner = c.owner and m.table_name = c.table_name
                     and m.column_name = c.column_name
                where c.owner in %s""".formatted(USER_SCHEMAS))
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

    static ColumnMeta column(ResultSet rs) throws SQLException {
        String raw = rs.getString("data_type");
        Integer charLength = nullableInt(rs, "char_length");
        Integer precision = nullableInt(rs, "data_precision");
        Integer scale = nullableInt(rs, "data_scale");
        String type = dataType(raw, charLength, precision, scale);
        boolean number = type.startsWith("number");
        boolean text = charLength != null && charLength > 0;
        return new ColumnMeta(rs.getString("column_name"), rs.getInt("column_id"), type,
                text ? charLength : null, number ? precision : null, number ? scale : null,
                "Y".equals(rs.getString("nullable")), null, blankToNull(rs.getString("column_comment")));
    }

    /** {@code varchar2(40)}, {@code number(12,2)}, {@code number}, {@code timestamp(6) with time zone}. */
    static String dataType(String raw, Integer charLength, Integer precision, Integer scale) {
        String type = raw == null ? "unknown" : raw.toLowerCase(Locale.ROOT);
        if (type.equals("number")) {
            if (precision == null) {
                return scale != null && scale == 0 ? "number(38,0)" : "number";
            }
            return "number(" + precision + "," + (scale == null ? 0 : scale) + ")";
        }
        if (Set.of("varchar2", "nvarchar2", "char", "nchar", "varchar").contains(type) && charLength != null) {
            return type + "(" + charLength + ")";
        }
        return type;
    }

    private Map<String, List<ConstraintMeta>> readConstraints(SchemaFilter filter) {
        CatalogRows.Constraints constraints = new CatalogRows.Constraints();
        jdbc.sql(" " + """
                select c.owner as schema_name, c.table_name as table_name, c.constraint_name as constraint_name,
                       c.constraint_type as constraint_type, cc.column_name as column_name,
                       r.owner as ref_schema, r.table_name as ref_table, rc.column_name as ref_column
                from all_constraints c
                join all_cons_columns cc on cc.owner = c.owner and cc.constraint_name = c.constraint_name
                     and cc.table_name = c.table_name
                left join all_constraints r on r.owner = c.r_owner and r.constraint_name = c.r_constraint_name
                left join all_cons_columns rc on rc.owner = r.owner and rc.constraint_name = r.constraint_name
                     and rc.position = cc.position
                where c.owner in %s and c.constraint_type in ('P', 'U', 'R')
                order by c.owner, c.table_name, c.constraint_name, cc.position""".formatted(USER_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (!filter.accepts(schema)) {
                        return;
                    }
                    ConstraintType type = switch (rs.getString("constraint_type")) {
                        case "P" -> ConstraintType.PRIMARY_KEY;
                        case "U" -> ConstraintType.UNIQUE;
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
        jdbc.sql(" " + """
                select i.table_owner as schema_name, i.table_name as table_name, i.index_name as index_name,
                       i.uniqueness as uniqueness, ic.column_name as column_name,
                       case when exists (select 1 from all_constraints p where p.owner = i.table_owner
                            and p.table_name = i.table_name and p.constraint_type = 'P'
                            and p.index_name = i.index_name) then 1 else 0 end as is_primary
                from all_indexes i
                join all_ind_columns ic on ic.index_owner = i.owner and ic.index_name = i.index_name
                where i.table_owner in %s and i.index_type not in ('LOB', 'IOT - TOP')
                order by i.table_owner, i.table_name, i.index_name, ic.column_position""".formatted(USER_SCHEMAS))
                .query((ResultSet rs) -> {
                    String schema = rs.getString("schema_name");
                    if (filter.accepts(schema)) {
                        indexes.get(schema, rs.getString("table_name"), rs.getString("index_name"),
                                        "UNIQUE".equals(rs.getString("uniqueness")), rs.getInt("is_primary") == 1)
                                .columns.add(rs.getString("column_name"));
                    }
                });
        return indexes.byTable(".");
    }
}
