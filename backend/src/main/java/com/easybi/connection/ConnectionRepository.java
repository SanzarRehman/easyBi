package com.easybi.connection;

import com.easybi.connection.DataConnection.Origin;
import com.easybi.connection.DataConnection.Status;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Rows of {@code data_connection}. */
@Repository
public class ConnectionRepository {

    private static final String SELECT = """
            select id, key, name, type, status, origin, config, secrets, secret_key_id, created_by, created_at,
                   updated_by, updated_at, last_tested_at, last_test_ok, last_error
            from data_connection""";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final RowMapper<DataConnection> mapper;

    public ConnectionRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.mapper = this::map;
    }

    public List<DataConnection> list() {
        return jdbc.sql(SELECT + " order by lower(name)").query(mapper).list();
    }

    public Optional<DataConnection> find(long id) {
        return jdbc.sql(SELECT + " where id = ?").param(id).query(mapper).optional();
    }

    public Optional<DataConnection> findByKey(String key) {
        return jdbc.sql(SELECT + " where key = ?").param(key).query(mapper).optional();
    }

    public boolean keyTaken(String key) {
        return jdbc.sql("select count(*) from data_connection where key = ?").param(key).query(Long.class)
                .single() > 0;
    }

    public boolean nameTaken(String name, Long exceptId) {
        return jdbc.sql("select count(*) from data_connection where lower(name) = lower(?) and id <> ?")
                .params(name, exceptId == null ? -1 : exceptId).query(Long.class).single() > 0;
    }

    public long insert(String key, String name, String type, Origin origin, Map<String, Object> config,
                       String secrets, String secretKeyId, String actor) {
        return jdbc.sql("""
                        insert into data_connection (key, name, type, origin, config, secrets, secret_key_id,
                                                     created_by, updated_by)
                        values (?, ?, ?, ?, cast(? as jsonb), ?, ?, ?, ?) returning id""")
                .params(key, name, type, origin.name(), json.writeValueAsString(config), secrets, secretKeyId, actor,
                        actor)
                .query(Long.class).single();
    }

    public void update(long id, String name, Map<String, Object> config, String secrets, String secretKeyId,
                       Status status, String actor) {
        jdbc.sql("""
                        update data_connection set name = ?, config = cast(? as jsonb), secrets = ?, secret_key_id = ?,
                               status = ?, updated_by = ?, updated_at = now()
                        where id = ?""")
                .params(name, json.writeValueAsString(config), secrets, secretKeyId, status.name(), actor, id)
                .update();
    }

    /** Records a test or scan outcome; an ACTIVE/ERROR connection follows it, a DISABLED one stays disabled. */
    public void recordHealth(long id, boolean ok, String error) {
        jdbc.sql("""
                        update data_connection set last_tested_at = now(), last_test_ok = ?, last_error = ?,
                               status = case when status = 'DISABLED' then status
                                             when ? then 'ACTIVE' else 'ERROR' end
                        where id = ?""")
                .params(ok, error == null ? null : truncate(error, 1000), ok, id).update();
    }

    public void delete(long id) {
        jdbc.sql("delete from data_connection where id = ?").param(id).update();
    }

    /** Active catalog tables and the latest scan job per connection key. */
    public Map<String, Long> tableCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbc.sql("""
                        select s.source_id, count(t.id) as tables
                        from bi_schema s join bi_table t on t.schema_id = s.id and t.status = 'ACTIVE'
                        where s.status = 'ACTIVE' group by s.source_id""")
                .query(rs -> {
                    counts.put(rs.getString("source_id"), rs.getLong("tables"));
                });
        return counts;
    }

    /** Datasets that use a table of the connection. */
    public long datasetCount(String key) {
        return jdbc.sql("""
                        select count(distinct dt.dataset_id)
                        from bi_dataset_table dt
                        join bi_table t on t.id = dt.table_id
                        join bi_schema s on s.id = t.schema_id
                        where s.source_id = ?""")
                .param(key).query(Long.class).single();
    }

    private DataConnection map(ResultSet rs, int row) throws SQLException {
        Map<String, Object> config = new LinkedHashMap<>(
                json.readValue(rs.getString("config"), new TypeReference<Map<String, Object>>() { }));
        // JSON numbers come back as Integer when small; settings use Long throughout.
        config.replaceAll((k, v) -> v instanceof Integer i ? Long.valueOf(i) : v);
        Boolean lastOk = rs.getObject("last_test_ok") == null ? null : rs.getBoolean("last_test_ok");
        return new DataConnection(rs.getLong("id"), rs.getString("key"), rs.getString("name"), rs.getString("type"),
                Status.valueOf(rs.getString("status")), Origin.valueOf(rs.getString("origin")), config,
                rs.getString("secrets"), rs.getString("secret_key_id"), rs.getString("created_by"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getString("updated_by"),
                rs.getObject("updated_at", OffsetDateTime.class), rs.getObject("last_tested_at", OffsetDateTime.class),
                lastOk, rs.getString("last_error"));
    }

    static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
