package com.easybi.knowledge;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.graph.GraphScope;
import com.easybi.graph.relationship.RelationshipModel;
import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.graph.relationship.RelationshipRepository.Draft;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeApi.JoinCheckView;
import com.easybi.knowledge.ValueOverlap.Overlap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Checks joins against the data of one schema, in the background:
 * <ol>
 *   <li>Every suggested single-column join (name inference or an earlier check) gets the share of its referencing
 *   values found on the other side as evidence, and its confidence moves with it.</li>
 *   <li>New joins the names do not reveal: id-like columns of tables with rows are checked against single-column
 *   keys of other tables of the schema, pruned first by type, profiled distinct counts and value ranges. A column
 *   whose values nearly all exist in one or two keys becomes a suggestion (VALUE_PROFILE, PENDING_REVIEW); a column
 *   matching more keys than that says nothing and is skipped.</li>
 * </ol>
 * Nothing is verified automatically: a reviewer decides every suggestion. Only counts leave the source.
 */
@Service
public class JoinCheckService {

    private static final Logger log = LoggerFactory.getLogger(JoinCheckService.class);

    /** Share of values that must be found for a new suggestion. */
    static final double NEW_JOIN_RATIO = 0.95;
    /** A column matching more keys than this is too unspecific (small integers match everything). */
    static final int MAX_TARGETS = 2;

    private static final Pattern ID_LIKE = Pattern.compile("(?i).*(id|key|ref|code|no|num|uuid|guid)_?$");

    private final JdbcClient jdbc;
    private final RelationshipRepository relationships;
    private final SourceRegistry sources;
    private final GraphScope scope;
    private final KnowledgeProperties properties;
    private final AuditService audit;
    private final JsonMapper json;
    private final Executor executor;

    public JoinCheckService(JdbcClient jdbc, RelationshipRepository relationships, SourceRegistry sources,
                            GraphScope scope, KnowledgeProperties properties, AuditService audit, JsonMapper json,
                            @Qualifier("applicationTaskExecutor") Executor executor) {
        this.jdbc = jdbc;
        this.relationships = relationships;
        this.sources = sources;
        this.scope = scope;
        this.properties = properties;
        this.audit = audit;
        this.json = json;
        this.executor = executor;
    }

    // ---- Jobs ----------------------------------------------------------------------------------------------------

    public JoinCheckView start(AppUser user, Long schemaId) {
        if (schemaId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the schema to check");
        }
        String[] schema = jdbc.sql("select name, source_id from bi_schema where id = ? and status = 'ACTIVE'")
                .param(schemaId).query((rs, i) -> new String[] {rs.getString("name"), rs.getString("source_id")})
                .optional().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Schema not found"));
        if (!scope.accepts(schema[0])) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Schema " + schema[0]
                    + " is outside the graph scope (easybi.graph.scope.schemas)");
        }
        long id;
        try {
            id = jdbc.sql("insert into knowledge_join_check (schema_id, triggered_by) values (?, ?) returning id")
                    .params(schemaId, user.username()).query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "The joins of " + schema[0] + " are being checked already");
        }
        audit.record(user.username(), "KNOWLEDGE_JOIN_CHECK_STARTED", "SCHEMA", schemaId, Map.of("job", id));
        executor.execute(() -> run(id, schemaId, schema[1], user.username()));
        return job(id);
    }

    public JoinCheckView job(long id) {
        return jdbc.sql("select * from knowledge_join_check where id = ?").param(id).query(this::view).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Join check not found"));
    }

    public List<JoinCheckView> jobs(Long schemaId, int limit) {
        return jdbc.sql("""
                        select * from knowledge_join_check where (cast(:s as bigint) is null or schema_id = :s)
                        order by id desc limit :limit""")
                .param("s", schemaId).param("limit", Math.max(1, Math.min(limit, 50))).query(this::view).list();
    }

    private JoinCheckView view(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new JoinCheckView(rs.getLong("id"), rs.getLong("schema_id"), rs.getString("status"),
                rs.getInt("scored"), rs.getInt("checked"), rs.getInt("added"), rs.getInt("failed"),
                rs.getString("last_error"), rs.getString("triggered_by"),
                rs.getObject("started_at", java.time.OffsetDateTime.class),
                rs.getObject("finished_at", java.time.OffsetDateTime.class));
    }

    /** Runs a check to the end; a failure of one join counts and the rest go on. */
    void run(long jobId, long schemaId, String connectionKey, String actor) {
        Run state = new Run(jobId);
        String status = "SUCCEEDED";
        try {
            SourceHandle source = sources.forKey(connectionKey);
            score(source, schemaId, state);
            discover(source, schemaId, connectionKey, actor, state);
        } catch (RuntimeException e) {
            status = "FAILED";
            state.lastError = SourceRegistry.safeMessage(e, Map.of());
            log.warn("Join check {} failed: {}", jobId, state.lastError);
        }
        jdbc.sql("""
                        update knowledge_join_check set status = ?, scored = ?, checked = ?, added = ?, failed = ?,
                               last_error = ?, finished_at = now() where id = ?""")
                .params(status, state.scored, state.checked, state.added, state.failed, cut(state.lastError), jobId)
                .update();
        audit.record(actor, "KNOWLEDGE_JOIN_CHECK_FINISHED", "SCHEMA", schemaId,
                "SUCCEEDED".equals(status) ? AuditService.Outcome.SUCCESS : AuditService.Outcome.FAILURE,
                Map.of("job", jobId, "scored", state.scored, "checked", state.checked, "added", state.added,
                        "failed", state.failed));
    }

    private final class Run {
        final long jobId;
        int scored;
        int checked;
        int added;
        int failed;
        String lastError;

        Run(long jobId) {
            this.jobId = jobId;
        }

        void progress() {
            jdbc.sql("update knowledge_join_check set scored = ?, checked = ?, added = ?, failed = ? where id = ?")
                    .params(scored, checked, added, failed, jobId).update();
        }

        void failure(String what, RuntimeException e) {
            failed++;
            lastError = what + ": " + SourceRegistry.safeMessage(e, Map.of());
            log.debug("Join check {}: {}", jobId, lastError);
        }
    }

    // ---- 1. Score suggestions ------------------------------------------------------------------------------------

    private void score(SourceHandle source, long schemaId, Run run) {
        List<Long> ids = jdbc.sql("""
                        select r.id from bi_relationship r
                        join bi_table st on st.id = r.source_table_id join bi_table tt on tt.id = r.target_table_id
                        where r.state = 'PENDING_REVIEW' and cardinality(r.source_columns) = 1
                          and r.discovery_method in ('NAME_INFERENCE', 'VALUE_PROFILE')
                          and st.status = 'ACTIVE' and tt.status = 'ACTIVE'
                          and (st.schema_id = :s or tt.schema_id = :s)
                        order by r.id""")
                .param("s", schemaId).query(Long.class).list();
        Map<String, String> types = new HashMap<>();
        for (long id : ids) {
            Relationship r = relationships.find(id).orElse(null);
            if (r == null) {
                continue;
            }
            // The referencing side is the "many" side; for one-to-one and many-to-many, the source.
            boolean reversed = r.cardinality() == Cardinality.ONE_TO_MANY;
            RelationshipModel.Endpoint from = reversed ? r.target() : r.source();
            RelationshipModel.Endpoint to = reversed ? r.source() : r.target();
            String fromType = type(types, from.tableId(), from.columns().getFirst());
            String toType = type(types, to.tableId(), to.columns().getFirst());
            if (!ValueOverlap.comparable(fromType, toType)) {
                continue;
            }
            try {
                Overlap overlap = ValueOverlap.measure(source, from.schema(), from.table(), from.columns().getFirst(),
                        to.schema(), to.table(), to.columns().getFirst(), properties.joinCheckSampleValues(),
                        properties.joinCheckTimeoutSeconds());
                ObjectNode evidence = r.evidence() instanceof ObjectNode o ? o.deepCopy() : json.createObjectNode();
                evidence.set("valueOverlap", overlapNode(overlap));
                relationships.updateEvidence(id, ValueOverlap.adjust(r.confidence(), overlap), evidence);
                run.scored++;
            } catch (RuntimeException e) {
                run.failure(from.table() + "." + from.columns().getFirst(), e);
            }
            if (run.scored % 10 == 0) {
                run.progress();
            }
        }
        run.progress();
    }

    private String type(Map<String, String> cache, long tableId, String column) {
        return cache.computeIfAbsent(tableId + "." + column, k -> jdbc.sql(
                        "select data_type from bi_column where table_id = ? and name = ?")
                .params(tableId, column).query(String.class).optional().orElse(null));
    }

    ObjectNode overlapNode(Overlap overlap) {
        return json.createObjectNode().put("checked", overlap.checked()).put("matched", overlap.matched())
                .put("ratio", Math.round(overlap.ratio() * 1000) / 1000.0);
    }

    // ---- 2. Find joins the names do not show ---------------------------------------------------------------------

    /** A profiled column of a table with rows. */
    record Col(long tableId, String canonicalId, String schema, String table, String name, String type, String role,
               Long distinct, Long distinctEstimate, String min, String max, boolean sampled, boolean key) {

        long distinctTotal() {
            return Math.max(distinct == null ? 0 : distinct, distinctEstimate == null ? 0 : distinctEstimate);
        }
    }

    /** A pair worth checking, with how promising it looks. */
    record Pair(Col from, Col to, int rank) {
    }

    private void discover(SourceHandle source, long schemaId, String connectionKey, String actor, Run run) {
        if (properties.joinCheckMaxChecks() == 0) {
            return;
        }
        List<Col> columns = columns(schemaId);
        Set<String> linked = linkedColumns(schemaId);
        Set<String> known = knownSignatures(schemaId);
        List<Pair> pairs = pairs(columns, linked, known);
        Map<Col, List<Pair>> byColumn = new HashMap<>();
        for (Pair p : pairs.subList(0, Math.min(pairs.size(), properties.joinCheckMaxChecks()))) {
            byColumn.computeIfAbsent(p.from(), k -> new ArrayList<>()).add(p);
        }
        for (Map.Entry<Col, List<Pair>> e : byColumn.entrySet()) {
            List<Map.Entry<Pair, Overlap>> matches = new ArrayList<>();
            for (Pair p : e.getValue()) {
                try {
                    Overlap overlap = ValueOverlap.measure(source, p.from().schema(), p.from().table(),
                            p.from().name(), p.to().schema(), p.to().table(), p.to().name(),
                            properties.joinCheckSampleValues(), properties.joinCheckTimeoutSeconds());
                    run.checked++;
                    if (overlap.telling() && overlap.ratio() >= NEW_JOIN_RATIO) {
                        matches.add(Map.entry(p, overlap));
                    }
                } catch (RuntimeException ex) {
                    run.failure(p.from().table() + "." + p.from().name(), ex);
                }
                if (run.checked % 20 == 0) {
                    run.progress();
                }
            }
            if (matches.isEmpty() || matches.size() > MAX_TARGETS) {
                if (matches.size() > MAX_TARGETS) {
                    log.debug("Join check {}: {}.{} matches {} keys; skipped", run.jobId, e.getKey().table(),
                            e.getKey().name(), matches.size());
                }
                continue;
            }
            for (Map.Entry<Pair, Overlap> m : matches) {
                insert(connectionKey, actor, m.getKey(), m.getValue(), matches.size() - 1);
                run.added++;
            }
        }
        run.progress();
    }

    private void insert(String connectionKey, String actor, Pair p, Overlap overlap, int competing) {
        Col from = p.from();
        Col to = p.to();
        ObjectNode evidence = json.createObjectNode().put("rule", "VALUE_OVERLAP")
                .put("sourceColumn", from.name()).put("sourceType", from.type())
                .put("targetColumn", to.name()).put("targetType", to.type())
                .put("competingTargets", competing);
        evidence.set("valueOverlap", overlapNode(overlap));
        relationships.insert(new Draft(connectionKey, from.tableId(), from.canonicalId(), List.of(from.name()),
                from.table(), to.tableId(), to.canonicalId(), List.of(to.name()),
                from.key() ? Cardinality.ONE_TO_ONE : Cardinality.MANY_TO_ONE, Method.VALUE_PROFILE,
                confidence(p, overlap, competing), State.PENDING_REVIEW, evidence, null, null), actor, null);
    }

    /** Text keys and columns the AI called references are stronger evidence than numbers that happen to match. */
    static double confidence(Pair p, Overlap overlap, int competing) {
        double c = 0.55;
        if (DataKind.of(p.from().type()) == DataKind.TEXT) {
            c += 0.15;
        }
        if ("REFERENCE".equals(p.from().role())) {
            c += 0.1;
        }
        if (overlap.ratio() >= 0.999) {
            c += 0.05;
        }
        if (competing > 0) {
            c -= 0.15;
        }
        return Math.round(Math.min(0.9, c) * 100) / 100.0;
    }

    /**
     * Pairs to check, most promising first: id-like columns against single-column keys of other tables. A number
     * column is paired only when its name holds the key's table name or the AI read it as a reference; text values
     * (codes, uuids) are distinctive enough on their own.
     */
    static List<Pair> pairs(List<Col> columns, Set<String> linked, Set<String> known) {
        List<Col> keys = columns.stream().filter(Col::key).toList();
        List<Pair> pairs = new ArrayList<>();
        for (Col from : columns) {
            if (!referenceLike(from) || linked.contains(from.tableId() + "." + from.name())) {
                continue;
            }
            for (Col to : keys) {
                if (to.tableId() == from.tableId() || !ValueOverlap.comparable(from.type(), to.type())
                        || known.contains(signature(from, to)) || !fits(from, to)) {
                    continue;
                }
                int rank = rank(from, to);
                // Numbers that happen to match (1, 2, 3…) are common: they need the name or the AI's reading too.
                if (DataKind.of(from.type()) == DataKind.NUMBER && rank < 2) {
                    continue;
                }
                pairs.add(new Pair(from, to, rank));
            }
        }
        pairs.sort(Comparator.comparingInt(Pair::rank).reversed()
                .thenComparing(p -> p.from().table()).thenComparing(p -> p.from().name())
                .thenComparing(p -> p.to().table()));
        return pairs;
    }

    static boolean referenceLike(Col c) {
        if (c.key() || c.distinct() == null || c.distinct() < ValueOverlap.MIN_CHECKED) {
            return false;
        }
        if ("TECHNICAL".equals(c.role()) || "MEASURE".equals(c.role()) || "VERSION".equals(c.role())) {
            return false;
        }
        DataKind kind = DataKind.of(c.type());
        return (kind == DataKind.TEXT || kind == DataKind.NUMBER)
                && ("REFERENCE".equals(c.role()) || ID_LIKE.matcher(c.name()).matches());
    }

    /** Profiles allow the referencing values to be in the key: not more distinct values, and inside its range. */
    static boolean fits(Col from, Col to) {
        if (to.distinctTotal() > 0 && from.distinct() > to.distinctTotal() * 1.2 && !to.sampled()) {
            return false;
        }
        if (to.sampled() || from.min() == null || from.max() == null || to.min() == null || to.max() == null) {
            return true;
        }
        if (DataKind.of(from.type()) == DataKind.NUMBER) {
            try {
                return Double.parseDouble(from.min()) >= Double.parseDouble(to.min())
                        && Double.parseDouble(from.max()) <= Double.parseDouble(to.max());
            } catch (NumberFormatException e) {
                return true;
            }
        }
        return from.min().compareTo(to.min()) >= 0 && from.max().compareTo(to.max()) <= 0;
    }

    static int rank(Col from, Col to) {
        int rank = 0;
        if ("REFERENCE".equals(from.role())) {
            rank += 3;
        }
        String name = from.name().toLowerCase(Locale.ROOT);
        String table = to.table().toLowerCase(Locale.ROOT);
        for (String token : table.split("[^a-z0-9]+")) {
            if (token.length() >= 3 && name.contains(token)) {
                rank += 2;
                break;
            }
        }
        if (DataKind.of(from.type()) == DataKind.TEXT) {
            rank += 1;
        }
        return rank;
    }

    static String signature(Col from, Col to) {
        return RelationshipModel.signature(from.canonicalId(), List.of(from.name()), to.canonicalId(),
                List.of(to.name()));
    }

    private List<Col> columns(long schemaId) {
        Set<String> keys = new HashSet<>();
        jdbc.sql("""
                        select k.table_id, k.columns[1] as name from bi_constraint k join bi_table t on t.id = k.table_id
                        where t.schema_id = ? and k.constraint_type in ('PRIMARY_KEY', 'UNIQUE')
                          and cardinality(k.columns) = 1
                        union
                        select i.table_id, i.columns[1] from bi_index i join bi_table t on t.id = i.table_id
                        where t.schema_id = ? and i.is_unique and cardinality(i.columns) = 1
                          and coalesce(i.definition, '') not ilike '% where %'""")
                .params(schemaId, schemaId).query(rs -> {
                    keys.add(rs.getLong("table_id") + "." + rs.getString("name"));
                });
        return jdbc.sql("""
                        select t.id as table_id, t.canonical_id, s.name as schema_name, t.name as table_name,
                               c.name, c.data_type, c.ai_role, p.distinct_count, p.distinct_estimate, p.min_value,
                               p.max_value, tp.sampled
                        from bi_column c
                        join bi_table t on t.id = c.table_id join bi_schema s on s.id = t.schema_id
                        join bi_table_profile tp on tp.table_id = t.id
                        join bi_column_profile p on p.table_id = c.table_id and p.column_name = c.name
                        where t.schema_id = ? and t.status = 'ACTIVE' and tp.sample_rows > 0
                        order by t.name, c.ordinal""")
                .param(schemaId)
                .query((rs, i) -> new Col(rs.getLong("table_id"), rs.getString("canonical_id"),
                        rs.getString("schema_name"), rs.getString("table_name"), rs.getString("name"),
                        rs.getString("data_type"), rs.getString("ai_role"),
                        (Long) rs.getObject("distinct_count", Long.class),
                        (Long) rs.getObject("distinct_estimate", Long.class), rs.getString("min_value"),
                        rs.getString("max_value"), rs.getBoolean("sampled"),
                        keys.contains(rs.getLong("table_id") + "." + rs.getString("name"))))
                .list();
    }

    /** Columns that already reference something (a join not rejected): another target would be noise. */
    private Set<String> linkedColumns(long schemaId) {
        Set<String> linked = new HashSet<>();
        jdbc.sql("""
                        select r.source_table_id, r.source_columns[1] as name, r.cardinality,
                               r.target_table_id, r.target_columns[1] as target_name
                        from bi_relationship r join bi_table t on t.id = r.source_table_id
                        where r.state <> 'REJECTED' and cardinality(r.source_columns) = 1
                          and (t.schema_id = ? or r.target_table_id in (select id from bi_table where schema_id = ?))""")
                .params(schemaId, schemaId).query(rs -> {
                    boolean reversed = "ONE_TO_MANY".equals(rs.getString("cardinality"));
                    linked.add(reversed ? rs.getLong("target_table_id") + "." + rs.getString("target_name")
                            : rs.getLong("source_table_id") + "." + rs.getString("name"));
                });
        return linked;
    }

    /** Every join already in the registry, in any state: a rejected one is never suggested again. */
    private Set<String> knownSignatures(long schemaId) {
        return new HashSet<>(jdbc.sql("""
                        select r.signature from bi_relationship r join bi_table t on t.id = r.source_table_id
                        where t.schema_id = ? or r.target_table_id in (select id from bi_table where schema_id = ?)""")
                .params(schemaId, schemaId).query(String.class).list());
    }

    static String cut(String text) {
        return text == null || text.length() <= 1000 ? text : text.substring(0, 1000);
    }

    /** The value check of a relationship's evidence, or null. */
    static JsonNode overlapOf(JsonNode evidence) {
        return evidence == null ? null : evidence.get("valueOverlap");
    }
}
