package com.easybi.virtualtable;

import com.easybi.virtualtable.VirtualTableApi.Column;
import com.easybi.virtualtable.VirtualTableApi.Drift;
import com.easybi.virtualtable.VirtualTableApi.Status;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Storage of custom SQL tables (bi_virtual_table). */
@Repository
public class VirtualTableRepository {

    /** A stored custom SQL table, with its connection's key and name. */
    public record Stored(long id, long connectionId, String connectionKey, String connectionName, String name,
                         String description, String sql, Status status, List<Column> columns, Drift drift,
                         String lastError, OffsetDateTime checkedAt, Long catalogTableId, String createdBy,
                         OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt) {
    }

    private static final String SELECT = """
            select v.*, c.key as connection_key, c.name as connection_name
            from bi_virtual_table v join data_connection c on c.id = v.connection_id
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public VirtualTableRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<Stored> list(Long connectionId) {
        return jdbc.sql(SELECT + " where cast(:connection as bigint) is null or v.connection_id = :connection"
                        + " order by c.name, v.name")
                .param("connection", connectionId).query(this::map).list();
    }

    public Optional<Stored> find(long id) {
        return jdbc.sql(SELECT + " where v.id = ?").param(id).query(this::map).optional();
    }

    public Optional<Stored> find(long connectionId, String name) {
        return jdbc.sql(SELECT + " where v.connection_id = ? and v.name = ?").params(connectionId, name)
                .query(this::map).optional();
    }

    public long insert(long connectionId, String name, String description, CustomSql.Checked sql,
                       List<Column> columns, String actor) {
        return jdbc.sql("""
                        insert into bi_virtual_table (connection_id, name, description, sql_text, run_sql, columns,
                                                      checked_at, created_by, updated_by)
                        values (?, ?, ?, ?, ?, cast(? as jsonb), now(), ?, ?) returning id""")
                .params(connectionId, name, description, sql.sql(), sql.runnable(), json.writeValueAsString(columns),
                        actor, actor)
                .query(Long.class).single();
    }

    /** A save by an author: new text and columns, status back to OK. */
    public void update(long id, String description, CustomSql.Checked sql, List<Column> columns, String actor) {
        jdbc.sql("""
                        update bi_virtual_table set description = ?, sql_text = ?, run_sql = ?,
                               columns = cast(? as jsonb), status = 'OK', drift = null, last_error = null,
                               checked_at = now(), updated_by = ?, updated_at = now()
                        where id = ?""")
                .params(description, sql.sql(), sql.runnable(), json.writeValueAsString(columns), actor, id)
                .update();
    }

    /** The outcome of a refresh. */
    public void refreshed(long id, Status status, List<Column> columns, Drift drift, String error) {
        jdbc.sql("""
                        update bi_virtual_table set status = ?, columns = cast(? as jsonb), drift = cast(? as jsonb),
                               last_error = ?, checked_at = now()
                        where id = ?""")
                .params(status.name(), json.writeValueAsString(columns),
                        drift == null ? null : json.writeValueAsString(drift), error, id)
                .update();
    }

    public void linkCatalog(long id, long tableId) {
        jdbc.sql("update bi_virtual_table set catalog_table_id = ? where id = ?").params(tableId, id).update();
    }

    public void delete(long id) {
        jdbc.sql("delete from bi_virtual_table where id = ?").param(id).update();
    }

    /** Datasets that use the catalog table. */
    public long datasetCount(Long catalogTableId) {
        if (catalogTableId == null) {
            return 0;
        }
        return jdbc.sql("select count(distinct dataset_id) from bi_dataset_table where table_id = ?")
                .param(catalogTableId).query(Long.class).single();
    }

    private Stored map(ResultSet rs, int row) throws SQLException {
        String drift = rs.getString("drift");
        return new Stored(rs.getLong("id"), rs.getLong("connection_id"), rs.getString("connection_key"),
                rs.getString("connection_name"), rs.getString("name"), rs.getString("description"),
                rs.getString("sql_text"), Status.valueOf(rs.getString("status")),
                json.readValue(rs.getString("columns"), new TypeReference<List<Column>>() { }),
                drift == null ? null : json.readValue(drift, Drift.class), rs.getString("last_error"),
                rs.getObject("checked_at", OffsetDateTime.class), rs.getObject("catalog_table_id", Long.class),
                rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getString("updated_by"), rs.getObject("updated_at", OffsetDateTime.class));
    }
}
