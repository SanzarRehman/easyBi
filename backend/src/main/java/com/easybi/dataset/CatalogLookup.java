package com.easybi.dataset;

import com.easybi.connector.ConnectorRegistry;
import com.easybi.connector.ImportConnector;
import com.easybi.connector.LiveDatabaseConnector;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.JoinColumn;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What the dataset builder needs to know from the metadata catalog: tables, their columns and keys, and the
 * foreign-key relationships between them in both directions.
 */
@Component
public class CatalogLookup {

    public enum Direction {
        /** The table's own foreign key points at the other table. */
        OUTGOING,
        /** The other table's foreign key points at this table. */
        INCOMING
    }

    public record ColumnInfo(String name, String dataType, boolean nullable) {
    }

    /** {@code sourceId}: key of the data connection the table belongs to. */
    public record TableInfo(long id, String canonicalId, String schema, String name, String objectType,
                            boolean active, Long rowEstimate, List<ColumnInfo> columns,
                            List<Set<String>> uniqueKeys, Set<String> keyColumns, String sourceId) {

        public Optional<ColumnInfo> column(String name) {
            return columns.stream().filter(c -> c.name().equals(name)).findFirst();
        }

        public boolean unique(List<String> columnNames) {
            Set<String> set = new HashSet<>(columnNames);
            return uniqueKeys.stream().anyMatch(set::containsAll);
        }
    }

    /**
     * A foreign key seen from {@code parent}: joining {@code otherTableId} as its child uses {@code joinColumns}
     * and has {@code cardinality}.
     */
    public record Relationship(String constraintName, Direction direction, long otherTableId, String otherSchema,
                               String otherTable, List<JoinColumn> joinColumns, Cardinality cardinality) {
    }

    private final JdbcClient jdbc;
    private final ConnectorRegistry types;

    public CatalogLookup(JdbcClient jdbc, ConnectorRegistry types) {
        this.jdbc = jdbc;
        this.types = types;
    }

    /**
     * Whether the connection's tables live in EasyBI's managed data store (CSV, Excel, API imports and database
     * copies): those are all one PostgreSQL database, so a dataset can join tables of several of them.
     */
    public boolean managedStore(String sourceId) {
        return jdbc.sql("select type from data_connection where key = ?").param(sourceId).query(String.class)
                .optional().flatMap(types::find).map(t -> t instanceof ImportConnector).orElse(false);
    }

    /**
     * The SQL dialect queries on the connection's tables are written in: the managed store's (PostgreSQL) for imported
     * and copied data, the engine's for live databases, PostgreSQL for a connection that is not registered (the
     * property-configured source).
     */
    public SqlDialect dialect(String sourceId) {
        return jdbc.sql("select type from data_connection where key = ?").param(sourceId).query(String.class)
                .optional().flatMap(types::find)
                .map(t -> t instanceof LiveDatabaseConnector live ? live.dialect() : PostgresDialect.INSTANCE)
                .orElse(PostgresDialect.INSTANCE);
    }

    public Optional<TableInfo> table(long tableId) {
        return jdbc.sql("""
                        select t.id, t.canonical_id, s.name as schema_name, t.name, t.object_type, t.status,
                               t.row_estimate, s.source_id
                        from bi_table t join bi_schema s on s.id = t.schema_id where t.id = ?""")
                .param(tableId)
                .query((rs, i) -> new TableRow(rs.getString("canonical_id"), rs.getString("schema_name"),
                        rs.getString("name"), rs.getString("object_type"), "ACTIVE".equals(rs.getString("status")),
                        nullableLong(rs, "row_estimate"), rs.getString("source_id")))
                .optional()
                .map(row -> {
                    List<ColumnInfo> columns = jdbc.sql("""
                                    select name, data_type, nullable from bi_column where table_id = ?
                                    order by ordinal""")
                            .param(tableId)
                            .query((rs, i) -> new ColumnInfo(rs.getString("name"), rs.getString("data_type"),
                                    rs.getBoolean("nullable")))
                            .list();
                    List<Set<String>> unique = uniqueKeys(tableId);
                    Set<String> keyColumns = new HashSet<>();
                    jdbc.sql("""
                                    select columns from bi_constraint
                                    where table_id = ? and constraint_type in ('PRIMARY_KEY', 'FOREIGN_KEY')""")
                            .param(tableId)
                            .query(rs -> {
                                keyColumns.addAll(textArray(rs, "columns"));
                            });
                    return new TableInfo(tableId, row.canonicalId(), row.schema(), row.name(), row.objectType(),
                            row.active(), row.rowEstimate(), columns, unique, Set.copyOf(keyColumns),
                            row.sourceId());
                });
    }

    private record TableRow(String canonicalId, String schema, String name, String objectType, boolean active,
                            Long rowEstimate, String sourceId) {
    }

    private record IncomingRow(String name, List<String> columns, List<String> refColumns, long otherId,
                               String otherSchema, String otherTable) {
    }

    /** Primary keys, unique constraints and full (non-partial) unique indexes. */
    List<Set<String>> uniqueKeys(long tableId) {
        List<Set<String>> keys = new ArrayList<>(jdbc.sql("""
                        select columns from bi_constraint
                        where table_id = ? and constraint_type in ('PRIMARY_KEY', 'UNIQUE')""")
                .param(tableId).query((rs, i) -> Set.copyOf(textArray(rs, "columns"))).list());
        keys.addAll(jdbc.sql("""
                        select columns from bi_index
                        where table_id = ? and is_unique and cardinality(columns) > 0
                          and coalesce(definition, '') not ilike '% where %'""")
                .param(tableId).query((rs, i) -> Set.copyOf(textArray(rs, "columns"))).list());
        return keys;
    }

    /** Every foreign key between {@code tableId} and another active table, in both directions. */
    public List<Relationship> relationships(long tableId) {
        TableInfo self = table(tableId).orElseThrow();
        List<Relationship> result = new ArrayList<>();
        jdbc.sql("""
                        select k.name, k.columns, k.ref_columns, rt.id as other_id, rs.name as other_schema,
                               rt.name as other_table
                        from bi_constraint k
                        join bi_table rt on rt.canonical_id = k.ref_table_canonical_id and rt.status = 'ACTIVE'
                        join bi_schema rs on rs.id = rt.schema_id
                        where k.table_id = ? and k.constraint_type = 'FOREIGN_KEY'
                        order by k.name""")
                .param(tableId)
                .query(rs -> {
                    List<String> own = textArray(rs, "columns");
                    List<String> other = textArray(rs, "ref_columns");
                    result.add(new Relationship(rs.getString("name"), Direction.OUTGOING, rs.getLong("other_id"),
                            rs.getString("other_schema"), rs.getString("other_table"), pairs(own, other),
                            self.unique(own) ? Cardinality.ONE_TO_ONE : Cardinality.MANY_TO_ONE));
                });
        List<IncomingRow> incoming = jdbc.sql("""
                        select k.name, k.columns, k.ref_columns, src.id as other_id, s.name as other_schema,
                               src.name as other_table
                        from bi_constraint k
                        join bi_table src on src.id = k.table_id and src.status = 'ACTIVE'
                        join bi_schema s on s.id = src.schema_id
                        where k.constraint_type = 'FOREIGN_KEY' and k.ref_table_canonical_id = ?
                        order by s.name, src.name, k.name""")
                .param(self.canonicalId())
                .query((rs, i) -> new IncomingRow(rs.getString("name"), textArray(rs, "columns"),
                        textArray(rs, "ref_columns"), rs.getLong("other_id"), rs.getString("other_schema"),
                        rs.getString("other_table")))
                .list();
        for (IncomingRow row : incoming) {
            Set<String> theirs = new HashSet<>(row.columns());
            boolean oneToOne = uniqueKeys(row.otherId()).stream().anyMatch(theirs::containsAll);
            result.add(new Relationship(row.name(), Direction.INCOMING, row.otherId(), row.otherSchema(),
                    row.otherTable(), pairs(row.refColumns(), row.columns()),
                    oneToOne ? Cardinality.ONE_TO_ONE : Cardinality.ONE_TO_MANY));
        }
        return result;
    }

    private static List<JoinColumn> pairs(List<String> parent, List<String> child) {
        List<JoinColumn> pairs = new ArrayList<>();
        for (int i = 0; i < Math.min(parent.size(), child.size()); i++) {
            pairs.add(new JoinColumn(parent.get(i), child.get(i)));
        }
        return pairs;
    }

    static List<String> textArray(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return array == null ? List.of() : Arrays.asList((String[]) array.getArray());
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
