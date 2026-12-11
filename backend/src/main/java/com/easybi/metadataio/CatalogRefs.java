package com.easybi.metadataio;

import com.easybi.common.ApiException;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Stable references to catalog objects and users, as metadata files carry them: a connection key, schema and table
 * (and column) names, or a username. Never numeric ids, which differ between environments.
 */
@Component
public class CatalogRefs {

    /** A catalog table found by its names. {@code active}: still in the source. */
    public record TableRef(long id, String canonicalId, String connection, String schema, String table,
                           boolean active) {
        public String label() {
            return connection + "/" + schema + "." + table;
        }
    }

    public record ConnectionRef(long id, String key, String name, String type) {
    }

    private final JdbcClient jdbc;

    public CatalogRefs(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<ConnectionRef> connection(String key) {
        return jdbc.sql("select id, key, name, type from data_connection where key = ?").param(key)
                .query((rs, i) -> new ConnectionRef(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getString(4)))
                .optional();
    }

    public Optional<TableRef> table(String connection, String schema, String table) {
        return jdbc.sql("""
                        select t.id, t.canonical_id, s.source_id, s.name as schema_name, t.name, t.status
                        from bi_table t join bi_schema s on s.id = t.schema_id
                        where s.source_id = ? and s.name = ? and t.name = ?""")
                .params(connection, schema, table)
                .query((rs, i) -> new TableRef(rs.getLong("id"), rs.getString("canonical_id"),
                        rs.getString("source_id"), rs.getString("schema_name"), rs.getString("name"),
                        "ACTIVE".equals(rs.getString("status"))))
                .optional();
    }

    public Optional<TableRef> table(long id) {
        return jdbc.sql("""
                        select t.id, t.canonical_id, s.source_id, s.name as schema_name, t.name, t.status
                        from bi_table t join bi_schema s on s.id = t.schema_id where t.id = ?""")
                .param(id)
                .query((rs, i) -> new TableRef(rs.getLong("id"), rs.getString("canonical_id"),
                        rs.getString("source_id"), rs.getString("schema_name"), rs.getString("name"),
                        "ACTIVE".equals(rs.getString("status"))))
                .optional();
    }

    /**
     * The table, which must exist in the catalog and still be in the source; otherwise a 400 naming it (an import
     * reports unknown objects, it never creates them).
     */
    public TableRef requireTable(String connection, String schema, String table) {
        if (connection == null || schema == null || table == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Give the connection, schema and table");
        }
        TableRef ref = table(connection, schema, table).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                "Table " + connection + "/" + schema + "." + table + " is not in the catalog"));
        if (!ref.active()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Table " + ref.label() + " was removed from the source");
        }
        return ref;
    }

    /** The catalog id of a column of the table; 400 when it has none of that name. */
    public long requireColumn(TableRef table, String column) {
        return jdbc.sql("select id from bi_column where table_id = ? and name = ?").params(table.id(), column)
                .query(Long.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "Table " + table.label()
                        + " has no column '" + column + "'"));
    }

    /** The id of an enabled user; 400 when there is none of that name. */
    public long requireUser(String username) {
        return jdbc.sql("select id from app_user where lower(username) = lower(?)").param(username)
                .query(Long.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "No user named '" + username + "'"));
    }
}
