package com.easybi.graph.relationship;

import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Endpoint;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Storage of the relationship registry ({@code bi_relationship}). */
@Repository
public class RelationshipRepository {

    static final String SELECT = """
            select r.*, st.name as s_table, ss.name as s_schema, st.status as s_status,
                   tt.name as t_table, ts.name as t_schema, tt.status as t_status
            from bi_relationship r
            join bi_table st on st.id = r.source_table_id join bi_schema ss on ss.id = st.schema_id
            join bi_table tt on tt.id = r.target_table_id join bi_schema ts on ts.id = tt.schema_id
            """;

    /**
     * Filters of the review list; null fields mean "any". {@code q} matches schema, table ({@code schema.table})
     * and column names of either side (case-insensitive substring).
     */
    public record Filter(State state, Method method, Long tableId, Long schemaId, String connectionKey,
                         Double minConfidence, boolean includeRemoved, String q) {
        public Filter(State state, Method method, Long tableId, Long schemaId, String connectionKey,
                      Double minConfidence, boolean includeRemoved) {
            this(state, method, tableId, schemaId, connectionKey, minConfidence, includeRemoved, null);
        }
    }

    /** What to write for a new or changed relationship. */
    public record Draft(String connectionKey, long sourceTableId, String sourceCanonicalId, List<String> sourceColumns,
                        String sourceTable, long targetTableId, String targetCanonicalId, List<String> targetColumns,
                        Cardinality cardinality, Method method, double confidence, State state, JsonNode evidence,
                        String constraintName, String note) {

        public String signature() {
            return RelationshipModel.signature(sourceCanonicalId, sourceColumns, targetCanonicalId, targetColumns);
        }
    }

    private final JdbcClient jdbc;
    private final JdbcTemplate template;
    private final JsonMapper json;

    public RelationshipRepository(JdbcClient jdbc, JdbcTemplate template, JsonMapper json) {
        this.jdbc = jdbc;
        this.template = template;
        this.json = json;
    }

    public Optional<Relationship> find(long id) {
        return jdbc.sql(SELECT + " where r.id = ?").param(id).query(this::map).optional();
    }

    public Optional<Relationship> findBySignature(String signature) {
        return jdbc.sql(SELECT + " where r.signature = ?").param(signature).query(this::map).optional();
    }

    public List<Relationship> list(Filter f, int page, int size) {
        return where(SELECT, f, " order by r.confidence desc, ss.name, st.name, r.id limit :size offset :offset")
                .param("size", size).param("offset", (long) page * size).query(this::map).list();
    }

    public long count(Filter f) {
        return where("""
                select count(*) from bi_relationship r
                join bi_table st on st.id = r.source_table_id join bi_schema ss on ss.id = st.schema_id
                join bi_table tt on tt.id = r.target_table_id join bi_schema ts on ts.id = tt.schema_id
                """, f, "").query(Long.class).single();
    }

    private JdbcClient.StatementSpec where(String select, Filter f, String tail) {
        return jdbc.sql(select + """
                        where (cast(:state as varchar) is null or r.state = :state)
                          and (cast(:method as varchar) is null or r.discovery_method = :method)
                          and (cast(:tableId as bigint) is null or r.source_table_id = :tableId
                               or r.target_table_id = :tableId)
                          and (cast(:schemaId as bigint) is null or st.schema_id = :schemaId
                               or tt.schema_id = :schemaId)
                          and (cast(:source as varchar) is null or r.source_id = :source)
                          and (cast(:minConfidence as numeric) is null or r.confidence >= :minConfidence)
                          and (:includeRemoved or (st.status = 'ACTIVE' and tt.status = 'ACTIVE'))
                          and (cast(:q as varchar) is null
                               or lower(ss.name || '.' || st.name || ' ' || ts.name || '.' || tt.name || ' '
                                        || array_to_string(r.source_columns, ' ') || ' '
                                        || array_to_string(r.target_columns, ' ')) like :q escape '\\')""" + tail)
                .param("state", f.state() == null ? null : f.state().name())
                .param("method", f.method() == null ? null : f.method().name())
                .param("tableId", f.tableId()).param("schemaId", f.schemaId()).param("source", f.connectionKey())
                .param("minConfidence", f.minConfidence() == null ? null : BigDecimal.valueOf(f.minConfidence()))
                .param("includeRemoved", f.includeRemoved())
                .param("q", f.q() == null || f.q().isBlank() ? null
                        : "%" + PostgresDialect.INSTANCE.escapeLike(f.q().trim().toLowerCase(Locale.ROOT)) + "%");
    }

    /** Every relationship between active tables in one of the states (join paths, graph sync). */
    public List<Relationship> activeInStates(Collection<State> states) {
        return jdbc.sql(SELECT + """
                         where r.state in (:states) and st.status = 'ACTIVE' and tt.status = 'ACTIVE'
                         order by r.id""")
                .param("states", states.stream().map(Enum::name).toList()).query(this::map).list();
    }

    /** Relationships of a connection, by source or target table schema. */
    public List<Relationship> ofConnection(String connectionKey) {
        return jdbc.sql(SELECT + " where r.source_id = ? order by r.id").param(connectionKey).query(this::map).list();
    }

    public long insert(Draft d, String actor, Long scanJobId) {
        String signature = d.signature();
        String key = RelationshipModel.key(d.sourceTable(), d.sourceColumns(), tableName(d.targetCanonicalId()),
                signature);
        return template.execute((Connection con) -> {
            try (PreparedStatement ps = con.prepareStatement("""
                    insert into bi_relationship (key, source_id, signature, source_table_id, source_table_canonical_id,
                        source_columns, target_table_id, target_table_canonical_id, target_columns, cardinality,
                        discovery_method, confidence, state, evidence, constraint_name, note, created_by,
                        last_seen_scan, reviewed_by, reviewed_at)
                    values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), ?, ?, ?, ?, ?, ?)
                    returning id""")) {
                boolean reviewed = d.method() == Method.HUMAN_DEFINED;
                ps.setString(1, key);
                ps.setString(2, d.connectionKey());
                ps.setString(3, signature);
                ps.setLong(4, d.sourceTableId());
                ps.setString(5, d.sourceCanonicalId());
                ps.setArray(6, con.createArrayOf("text", d.sourceColumns().toArray()));
                ps.setLong(7, d.targetTableId());
                ps.setString(8, d.targetCanonicalId());
                ps.setArray(9, con.createArrayOf("text", d.targetColumns().toArray()));
                ps.setString(10, d.cardinality().name());
                ps.setString(11, d.method().name());
                ps.setBigDecimal(12, confidence(d.confidence()));
                ps.setString(13, d.state().name());
                ps.setString(14, json.writeValueAsString(d.evidence()));
                ps.setString(15, d.constraintName());
                ps.setString(16, d.note());
                ps.setString(17, actor);
                ps.setObject(18, scanJobId);
                ps.setString(19, reviewed ? actor : null);
                ps.setObject(20, reviewed ? OffsetDateTime.now() : null);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    /** Rewrites the discovered facts of a row (method, state, confidence, evidence) after a scan. */
    public void updateDiscovered(long id, Method method, State state, double confidence, Cardinality cardinality,
                                 JsonNode evidence, String constraintName, Long scanJobId) {
        jdbc.sql("""
                        update bi_relationship set discovery_method = ?, state = ?, confidence = ?, cardinality = ?,
                               evidence = cast(? as jsonb), constraint_name = ?, last_seen_scan = ?, updated_at = now()
                        where id = ?""")
                .params(method.name(), state.name(), confidence(confidence), cardinality.name(),
                        json.writeValueAsString(evidence), constraintName, scanJobId, id)
                .update();
    }

    /** New confidence and evidence of a suggestion (a data check), keeping everything else. */
    public void updateEvidence(long id, double confidence, JsonNode evidence) {
        jdbc.sql("update bi_relationship set confidence = ?, evidence = cast(? as jsonb), updated_at = now() where id = ?")
                .params(confidence(confidence), json.writeValueAsString(evidence), id).update();
    }

    public void touch(long id, Long scanJobId) {
        jdbc.sql("update bi_relationship set last_seen_scan = ? where id = ?").params(scanJobId, id).update();
    }

    public void review(long id, State state, String reviewer, String note) {
        jdbc.sql("""
                        update bi_relationship set state = ?, reviewed_by = ?, reviewed_at = now(), updated_at = now(),
                               note = coalesce(?, note)
                        where id = ?""")
                .params(state.name(), reviewer, note, id).update();
    }

    public void edit(long id, List<String> sourceColumns, List<String> targetColumns, Cardinality cardinality,
                     String signature, JsonNode evidence) {
        template.execute((Connection con) -> {
            try (PreparedStatement ps = con.prepareStatement("""
                    update bi_relationship set source_columns = ?, target_columns = ?, cardinality = ?, signature = ?,
                           evidence = cast(? as jsonb), updated_at = now()
                    where id = ?""")) {
                ps.setArray(1, con.createArrayOf("text", sourceColumns.toArray()));
                ps.setArray(2, con.createArrayOf("text", targetColumns.toArray()));
                ps.setString(3, cardinality.name());
                ps.setString(4, signature);
                ps.setString(5, json.writeValueAsString(evidence));
                ps.setLong(6, id);
                return ps.executeUpdate();
            }
        });
    }

    public void delete(long id) {
        jdbc.sql("delete from bi_relationship where id = ?").param(id).update();
    }

    public int deleteIds(Collection<Long> ids) {
        if (ids.isEmpty()) {
            return 0;
        }
        return jdbc.sql("delete from bi_relationship where id in (:ids)").param("ids", List.copyOf(ids)).update();
    }

    private static String tableName(String canonicalId) {
        String last = canonicalId.substring(canonicalId.lastIndexOf('/') + 1);
        return last.replace("%2F", "/").replace("%25", "%");
    }

    private static BigDecimal confidence(double value) {
        return BigDecimal.valueOf(Math.max(0, Math.min(1, value))).setScale(3, java.math.RoundingMode.HALF_UP);
    }

    Relationship map(ResultSet rs, int row) throws SQLException {
        Endpoint source = new Endpoint(rs.getLong("source_table_id"), rs.getString("source_table_canonical_id"),
                rs.getString("s_schema"), rs.getString("s_table"), textArray(rs, "source_columns"),
                "ACTIVE".equals(rs.getString("s_status")));
        Endpoint target = new Endpoint(rs.getLong("target_table_id"), rs.getString("target_table_canonical_id"),
                rs.getString("t_schema"), rs.getString("t_table"), textArray(rs, "target_columns"),
                "ACTIVE".equals(rs.getString("t_status")));
        return new Relationship(rs.getLong("id"), rs.getString("key"), rs.getString("source_id"), source, target,
                Cardinality.valueOf(rs.getString("cardinality")), Method.valueOf(rs.getString("discovery_method")),
                rs.getBigDecimal("confidence").doubleValue(), State.valueOf(rs.getString("state")),
                json.readTree(rs.getString("evidence")), rs.getString("constraint_name"), rs.getString("note"),
                rs.getString("reviewed_by"), rs.getObject("reviewed_at", OffsetDateTime.class),
                rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    public static List<String> textArray(ResultSet rs, String column) throws SQLException {
        Array array = rs.getArray(column);
        return array == null ? List.of() : new ArrayList<>(Arrays.asList((String[]) array.getArray()));
    }
}
