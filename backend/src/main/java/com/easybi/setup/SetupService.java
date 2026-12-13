package com.easybi.setup;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.catalog.CatalogQueryService;
import com.easybi.catalog.CatalogViews.ScanJobView;
import com.easybi.common.ApiException;
import com.easybi.connection.ConnectionRepository;
import com.easybi.connection.DataConnection;
import com.easybi.connector.ConnectorCapability;
import com.easybi.connector.ConnectorRegistry;
import com.easybi.connector.ConnectorType;
import com.easybi.graph.GraphScope;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.knowledge.JoinCheckService;
import com.easybi.knowledge.JoinPreferenceService;
import com.easybi.knowledge.KnowledgeApi.Ambiguity;
import com.easybi.knowledge.KnowledgeApi.JoinCheckView;
import com.easybi.knowledge.KnowledgeApi.Readiness;
import com.easybi.knowledge.KnowledgeService;
import com.easybi.setup.SetupApi.AiAvailability;
import com.easybi.setup.SetupApi.ConnectionSetup;
import com.easybi.setup.SetupApi.ConnectionSummary;
import com.easybi.setup.SetupApi.DescribeJob;
import com.easybi.setup.SetupApi.Overview;
import com.easybi.setup.SetupApi.Permissions;
import com.easybi.setup.SetupApi.SchemaDetail;
import com.easybi.setup.SetupApi.SchemaSummary;
import com.easybi.setup.SetupApi.Status;
import com.easybi.setup.SetupSteps.Result;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The guided setup flow: for each connection and schema, how far it is from "connected" to "ready for questions",
 * read from what already exists (connections, scans, the catalog, AI descriptions, the relationship registry, join
 * clarifications and preferences, the glossary, AI channel settings and running jobs). Everything is aggregated in
 * SQL per schema, so a connection with thousands of tables costs a handful of queries.
 */
@Service
public class SetupService {

    /** Join clarifications read to find where Ask had to ask (as on the Knowledge page). */
    static final int RECENT_CLARIFICATIONS = 500;

    private static final String SCHEMAS = "s.status = 'ACTIVE' and s.source_id = :key"
            + " and (cast(:s as bigint) is null or s.id = :s)";
    private static final String DESCRIBED = "(nullif(btrim(%1$s.db_comment), '') is not null"
            + " or %1$s.ai_status in ('SUGGESTED', 'APPROVED'))";
    private static final String REVIEWED = "(nullif(btrim(%1$s.db_comment), '') is not null"
            + " or %1$s.ai_status = 'APPROVED')";

    private final JdbcClient jdbc;
    private final ConnectionRepository connections;
    private final ConnectorRegistry connectors;
    private final CatalogQueryService catalog;
    private final GraphScope scope;
    private final KnowledgeService knowledge;
    private final JoinCheckService joinChecks;
    private final JoinPreferenceService preferences;
    private final AiGateway ai;

    public SetupService(JdbcClient jdbc, ConnectionRepository connections, ConnectorRegistry connectors,
                        CatalogQueryService catalog, GraphScope scope, KnowledgeService knowledge,
                        JoinCheckService joinChecks, JoinPreferenceService preferences, AiGateway ai) {
        this.jdbc = jdbc;
        this.connections = connections;
        this.connectors = connectors;
        this.catalog = catalog;
        this.scope = scope;
        this.knowledge = knowledge;
        this.joinChecks = joinChecks;
        this.preferences = preferences;
        this.ai = ai;
    }

    /** Per-schema counts from the grouped queries (the same definitions as the knowledge readiness). */
    record Counts(long id, String name, int tables, int described, int reviewed, int columnDrafts, int verified,
                  int pending) {
    }

    /** Running jobs across the platform: at most one description job, one join check per schema. */
    record Running(Set<Long> describing, boolean describingAll, Set<Long> checking) {

        boolean otherDescribing(long schemaId) {
            return describingAll || describing.stream().anyMatch(id -> id != schemaId);
        }
    }

    // ---- overview -------------------------------------------------------------------------------------------------

    public Overview overview(AppUser user) {
        Permissions permissions = permissions(user);
        AiAvailability availability = availability();
        Map<String, Long> tables = connections.tableCounts();
        Running running = running();
        Ambiguities ambiguities = ambiguities();
        List<ConnectionSetup> out = new ArrayList<>();
        for (DataConnection c : connections.list()) {
            ConnectionSummary summary = summary(c, tables.getOrDefault(c.key(), 0L), permissions.canManage());
            ScanJobView scan = catalog.latestScan(c.key()).orElse(null);
            List<SchemaSummary> schemas = new ArrayList<>();
            for (Counts k : counts(c.key(), null).values()) {
                schemas.add(schemaSummary(summary, scan, k, running, ambiguities.open(k.id()), availability));
            }
            int ready = (int) schemas.stream().filter(SchemaSummary::ready).count();
            out.add(new ConnectionSetup(summary, scan, schemas, ready));
        }
        return new Overview(out, availability, permissions);
    }

    // ---- one connection and schema --------------------------------------------------------------------------------

    public Status status(AppUser user, long connectionId, Long schemaId) {
        DataConnection c = connections.find(connectionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Connection not found"));
        Permissions permissions = permissions(user);
        AiAvailability availability = availability();
        ConnectionSummary connection = summary(c, connections.tableCounts().getOrDefault(c.key(), 0L),
                permissions.canManage());
        ScanJobView scan = catalog.latestScan(c.key()).orElse(null);
        Running running = running();
        Ambiguities ambiguities = ambiguities();
        Map<Long, Counts> all = counts(c.key(), null);
        if (schemaId != null && !all.containsKey(schemaId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Schema not found in this connection");
        }
        Counts chosen = schemaId != null ? all.get(schemaId) : defaultSchema(all);

        SchemaDetail detail = null;
        DescribeJob job = null;
        JoinCheckView check = null;
        SetupFacts facts = facts(connection, scan, availability);
        if (chosen != null) {
            detail = detail(chosen, ambiguities.of(chosen.id()));
            job = describeJob(chosen.id());
            check = joinChecks.jobs(chosen.id(), 1).stream().findFirst().orElse(null);
            facts.schema(scope.accepts(chosen.name()), detail.tables(), detail.columns(), detail.foreignKeys())
                    .descriptions(detail.described(), detail.reviewed(), detail.columnDrafts())
                    .describeJob(availability.describe(), job == null ? null : job.status(),
                            job == null ? 0 : job.processed(), job == null ? 0 : job.totalTables(),
                            running.otherDescribing(chosen.id()))
                    .joins(detail.joinsVerified(), detail.joinsPending(), detail.ambiguitiesOpen(),
                            check != null && "RUNNING".equals(check.status()))
                    .linked(detail.tablesWithRows(), detail.linkedTables())
                    .terms(detail.termsApproved(), detail.termsInReview(), detail.metrics());
        } else {
            facts.describeJob(availability.describe(), null, 0, 0, !running.describing().isEmpty()
                    || running.describingAll());
        }
        Result result = SetupSteps.evaluate(facts);
        List<SchemaSummary> schemas = new ArrayList<>();
        SchemaSummary selected = null;
        for (Counts k : all.values()) {
            SchemaSummary s = k == chosen
                    ? new SchemaSummary(k.id(), k.name(), detail.tables(), detail.described(), detail.reviewed(),
                            scope.accepts(k.name()), result.requiredDone(), result.requiredTotal(), result.ready(),
                            result.next())
                    : schemaSummary(connection, scan, k, running, ambiguities.open(k.id()), availability);
            schemas.add(s);
            if (k == chosen) {
                selected = s;
            }
        }
        return new Status(connection, schemas, selected, scan, job, running.otherDescribing(
                chosen == null ? -1 : chosen.id()), check, detail, availability, permissions, result.steps(),
                result.next(), result.requiredDone(), result.requiredTotal(), result.ready());
    }

    /** Without a choice: the first schema in the graph scope that has tables, else the first with tables. */
    private Counts defaultSchema(Map<Long, Counts> all) {
        Counts first = null;
        for (Counts k : all.values()) {
            if (k.tables() > 0 && scope.accepts(k.name())) {
                return k;
            }
            if (first == null && k.tables() > 0) {
                first = k;
            }
        }
        return first != null ? first : all.values().stream().findFirst().orElse(null);
    }

    private SchemaDetail detail(Counts k, List<Ambiguity> ambiguities) {
        Readiness r = readiness(k.id());
        Map<String, Object> extra = jdbc.sql("""
                        select (select count(*) from bi_relationship r join bi_table t on t.id = r.source_table_id
                                where t.schema_id = :s and t.status = 'ACTIVE'
                                  and r.discovery_method = 'DATABASE_CONSTRAINT' and r.state <> 'REJECTED') as fks,
                               (select count(*) from knowledge_join_preference p
                                join bi_table ta on ta.id = p.table_a join bi_table tb on tb.id = p.table_b
                                where ta.schema_id = :s or tb.schema_id = :s) as preferred""")
                .param("s", k.id()).query().singleRow();
        Map<String, Object> terms = jdbc.sql("""
                        select count(distinct g.id) filter (where g.status = 'APPROVED') as approved,
                               count(distinct g.id) filter (where g.status = 'IN_REVIEW'
                                                               or g.revision_status = 'IN_REVIEW') as in_review,
                               count(distinct g.id) filter (where g.status = 'APPROVED' and r.kind = 'METRIC') as metrics
                        from glossary_term g left join glossary_term_rule r on r.term_id = g.id
                        where g.status <> 'DEPRECATED'
                          and (exists (select 1 from glossary_term_mapping m where m.term_id = g.id
                                         and m.target_type in ('TABLE', 'COLUMN')
                                         and starts_with(m.canonical_id, :prefix))
                               or r.table_id in (select id from bi_table where schema_id = :s and status = 'ACTIVE'))""")
                .param("s", k.id()).param("prefix", schemaPrefix(k.id())).query().singleRow();
        int open = (int) ambiguities.stream().filter(a -> a.preferenceId() == null).count();
        int tables = r == null ? k.tables() : r.tables();
        int described = r == null ? k.described() : r.described();
        int reviewed = r == null ? k.reviewed() : r.reviewed();
        int columnsDescribed = r == null ? 0 : r.columnsDescribed();
        int columnsReviewed = r == null ? 0 : r.columnsReviewed();
        return new SchemaDetail(r == null ? "DRAFTS" : r.aiUse().name(), r == null ? 0 : r.score(), tables,
                r == null ? 0 : r.columns(), num(extra, "fks"), r == null ? 0 : r.profiled(), described, reviewed,
                Math.max(0, described - reviewed), Math.max(0, tables - described), columnsDescribed, columnsReviewed,
                Math.max(0, columnsDescribed - columnsReviewed), r == null ? k.verified() : r.joinsVerified(),
                r == null ? k.pending() : r.joinsPending(), r == null ? 0 : r.tablesWithRows(),
                r == null ? 0 : r.linkedTables(), open, ambiguities.size() - open, num(extra, "preferred"),
                num(terms, "approved"), num(terms, "in_review"), num(terms, "metrics"));
    }

    /** The knowledge readiness of a schema that has tables (null for an empty one). */
    private Readiness readiness(long schemaId) {
        try {
            return knowledge.readiness(schemaId).stream().findFirst().orElse(null);
        } catch (ApiException e) {
            return null;
        }
    }

    private String schemaPrefix(long schemaId) {
        return jdbc.sql("select canonical_id from bi_schema where id = ?").param(schemaId).query(String.class)
                .single() + "/";
    }

    private DescribeJob describeJob(long schemaId) {
        return jdbc.sql("""
                        select id, status, total_tables, processed, described, failed, started_at, finished_at,
                               last_error
                        from bi_ai_description_job where schema_id = ? order by id desc limit 1""")
                .param(schemaId)
                .query((rs, i) -> new DescribeJob(rs.getLong("id"), rs.getString("status"),
                        rs.getInt("total_tables"), rs.getInt("processed"), rs.getInt("described"),
                        rs.getInt("failed"), rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("finished_at", OffsetDateTime.class), rs.getString("last_error")))
                .optional().orElse(null);
    }

    // ---- shared ---------------------------------------------------------------------------------------------------

    private SchemaSummary schemaSummary(ConnectionSummary connection, ScanJobView scan, Counts k, Running running,
                                        int ambiguitiesOpen, AiAvailability availability) {
        boolean inScope = scope.accepts(k.name());
        // Columns, keys and terms do not change any required step's state, so the summary leaves them out.
        SetupFacts facts = facts(connection, scan, availability)
                .schema(inScope, k.tables(), 0, 0)
                .descriptions(k.described(), k.reviewed(), k.columnDrafts())
                .describeJob(availability.describe(), running.describing().contains(k.id()) ? "RUNNING" : null, 0,
                        0, running.otherDescribing(k.id()))
                .joins(k.verified(), k.pending(), ambiguitiesOpen, running.checking().contains(k.id()));
        Result r = SetupSteps.evaluate(facts);
        return new SchemaSummary(k.id(), k.name(), k.tables(), k.described(), k.reviewed(), inScope, r.requiredDone(),
                r.requiredTotal(), r.ready(), r.next());
    }

    private static SetupFacts facts(ConnectionSummary c, ScanJobView scan, AiAvailability availability) {
        return new SetupFacts()
                .connection(c.status(), c.lastTestOk(), c.imported(), c.tables())
                .scan(scan == null ? null : scan.status(), scan == null ? null : scan.error())
                .ask(availability.ask());
    }

    private ConnectionSummary summary(DataConnection c, long tables, boolean admin) {
        ConnectorType type = connectors.find(c.type()).orElse(null);
        boolean imported = type != null && type.capabilities().contains(ConnectorCapability.IMPORT);
        return new ConnectionSummary(c.id(), c.key(), c.name(), c.type(),
                type == null ? c.type() : type.displayName(), type == null ? null : type.category().name(), imported,
                c.status().name(), c.lastTestedAt(), c.lastTestOk(), admin ? c.lastError() : null, tables);
    }

    /** Per schema of the connection (or only {@code schemaId}): tables, descriptions and joins, grouped in SQL. */
    Map<Long, Counts> counts(String key, Long schemaId) {
        Map<Long, int[]> columns = new HashMap<>();
        jdbc.sql("select t.schema_id, count(*) filter (where " + DESCRIBED.formatted("c") + ") as described,"
                        + " count(*) filter (where " + REVIEWED.formatted("c") + ") as reviewed"
                        + " from bi_column c join bi_table t on t.id = c.table_id and t.status = 'ACTIVE'"
                        + " join bi_schema s on s.id = t.schema_id where " + SCHEMAS + " group by t.schema_id")
                .param("key", key).param("s", schemaId)
                .query(rs -> {
                    columns.put(rs.getLong("schema_id"), new int[] {rs.getInt("described"), rs.getInt("reviewed")});
                });
        Map<Long, int[]> joins = new HashMap<>();
        String side = " select t.schema_id, r.id, r.state from bi_relationship r join bi_table t on t.id = r.%s"
                + " and t.status = 'ACTIVE' join bi_schema s on s.id = t.schema_id where " + SCHEMAS;
        jdbc.sql("select x.schema_id, count(distinct x.id) filter (where x.state = 'VERIFIED') as verified,"
                        + " count(distinct x.id) filter (where x.state = 'PENDING_REVIEW') as pending from ("
                        + side.formatted("source_table_id") + " union all" + side.formatted("target_table_id")
                        + ") x group by x.schema_id")
                .param("key", key).param("s", schemaId)
                .query(rs -> {
                    joins.put(rs.getLong("schema_id"), new int[] {rs.getInt("verified"), rs.getInt("pending")});
                });
        Map<Long, Counts> out = new LinkedHashMap<>();
        jdbc.sql("select s.id, s.name, count(t.id) as tables,"
                        + " count(t.id) filter (where " + DESCRIBED.formatted("t") + ") as described,"
                        + " count(t.id) filter (where " + REVIEWED.formatted("t") + ") as reviewed"
                        + " from bi_schema s left join bi_table t on t.schema_id = s.id and t.status = 'ACTIVE'"
                        + " where " + SCHEMAS + " group by s.id, s.name order by s.name")
                .param("key", key).param("s", schemaId)
                .query(rs -> {
                    long id = rs.getLong("id");
                    int[] col = columns.getOrDefault(id, new int[2]);
                    int[] rel = joins.getOrDefault(id, new int[2]);
                    out.put(id, new Counts(id, rs.getString("name"), rs.getInt("tables"), rs.getInt("described"),
                            rs.getInt("reviewed"), Math.max(0, col[0] - col[1]), rel[0], rel[1]));
                });
        return out;
    }

    private Running running() {
        Set<Long> describing = new HashSet<>();
        boolean[] all = {false};
        jdbc.sql("select schema_id from bi_ai_description_job where status = 'RUNNING'")
                .query(rs -> {
                    Long id = (Long) rs.getObject("schema_id", Long.class);
                    if (id == null) {
                        all[0] = true;
                    } else {
                        describing.add(id);
                    }
                });
        Set<Long> checking = new HashSet<>(jdbc.sql(
                "select schema_id from knowledge_join_check where status = 'RUNNING'").query(Long.class).list());
        return new Running(describing, all[0], checking);
    }

    /**
     * Where Ask had to ask which way two tables join (the recent clarifications, as on the Knowledge page), with the
     * schema of each end. One touching two schemas counts for both.
     */
    record Ambiguities(List<Ambiguity> all, Map<Long, Long> schemaOf) {

        List<Ambiguity> of(long schemaId) {
            Long id = schemaId;
            return all.stream().filter(a -> id.equals(schemaOf.get(a.fromTableId()))
                    || id.equals(schemaOf.get(a.toTableId()))).toList();
        }

        int open(long schemaId) {
            return (int) of(schemaId).stream().filter(a -> a.preferenceId() == null).count();
        }
    }

    private Ambiguities ambiguities() {
        List<Ambiguity> all = preferences.ambiguities(null, RECENT_CLARIFICATIONS);
        Map<Long, Long> schemaOf = new HashMap<>();
        if (all.isEmpty()) {
            return new Ambiguities(all, schemaOf);
        }
        Set<Long> tableIds = new HashSet<>();
        all.forEach(a -> {
            tableIds.add(a.fromTableId());
            tableIds.add(a.toTableId());
        });
        jdbc.sql("select id, schema_id from bi_table where id in (:ids)").param("ids", List.copyOf(tableIds))
                .query(rs -> {
                    schemaOf.put(rs.getLong("id"), rs.getLong("schema_id"));
                });
        return new Ambiguities(all, schemaOf);
    }

    private AiAvailability availability() {
        return new AiAvailability(ai.enabled(Feature.TABLE_DESCRIPTION), ai.enabled(Feature.ASK));
    }

    private static Permissions permissions(AppUser user) {
        boolean admin = user.hasRole(Role.PLATFORM_ADMIN) || user.hasRole(Role.DATA_ADMIN);
        return new Permissions(admin, user.hasRole(Role.PLATFORM_ADMIN));
    }

    private static int num(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? 0 : ((Number) v).intValue();
    }
}
