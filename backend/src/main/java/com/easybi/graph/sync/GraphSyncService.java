package com.easybi.graph.sync;

import com.easybi.audit.AuditService;
import com.easybi.graph.GraphScope;
import com.easybi.graph.GraphUnavailableException;
import com.easybi.graph.neo4j.Neo4jGateway;
import com.easybi.graph.sync.GraphModel.Edge;
import com.easybi.graph.sync.GraphModel.Fragment;
import com.easybi.graph.sync.GraphModel.Labels;
import com.easybi.graph.sync.GraphModel.Node;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Projects the platform database into Neo4j, idempotently (KG-01, KG-02, KG-12). The graph is split into partitions
 * (one per connection's catalog, one for content, one per {@link GraphContributor}); a partition sync MERGEs every
 * node and edge by its stable uid, stamps it with a sync id, then deletes whatever of that partition carries an
 * older stamp. A full rebuild syncs every partition and drops nodes of partitions that no longer exist. Syncs of one
 * instance run one at a time; each is recorded in {@code bi_graph_sync}.
 */
@Service
public class GraphSyncService {

    private static final Logger log = LoggerFactory.getLogger(GraphSyncService.class);
    private static final Pattern PARTITION = Pattern.compile("[a-z][a-z0-9_.-]{0,99}");
    private static final List<String> BUILT_IN_LABELS = List.of(Labels.DATABASE, Labels.SCHEMA, Labels.TABLE,
            Labels.VIEW, Labels.COLUMN, Labels.DATASET, Labels.REPORT, Labels.DASHBOARD);

    public record SyncView(long id, String mode, List<String> partitions, String status, String triggeredBy,
                           OffsetDateTime startedAt, OffsetDateTime finishedAt, Integer nodesWritten,
                           Integer edgesWritten, Integer nodesRemoved, Integer edgesRemoved, String error) {
    }

    private record Counts(int nodes, int edges, int nodesRemoved, int edgesRemoved) {
        Counts plus(Counts o) {
            return new Counts(nodes + o.nodes, edges + o.edges, nodesRemoved + o.nodesRemoved,
                    edgesRemoved + o.edgesRemoved);
        }
    }

    private final Neo4jGateway neo4j;
    private final GraphSnapshotBuilder builder;
    private final GraphScope scope;
    private final List<GraphContributor> contributors;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final Executor executor;
    private final int batchSize;
    private final ReentrantLock lock = new ReentrantLock();
    private volatile boolean schemaReady;

    public GraphSyncService(Neo4jGateway neo4j, GraphSnapshotBuilder builder, GraphScope scope,
                            List<GraphContributor> contributors, JdbcClient jdbc, AuditService audit,
                            @Qualifier("applicationTaskExecutor") Executor executor,
                            com.easybi.graph.GraphProperties properties) {
        this.neo4j = neo4j;
        this.builder = builder;
        this.scope = scope;
        this.contributors = List.copyOf(contributors);
        this.jdbc = jdbc;
        this.audit = audit;
        this.executor = executor;
        this.batchSize = properties.sync().batchSize();
        for (GraphContributor c : this.contributors) {
            if (!PARTITION.matcher(c.partition()).matches() || c.partition().startsWith("catalog-")
                    || c.partition().equals(GraphSnapshotBuilder.CONTENT)) {
                throw new IllegalStateException("Invalid graph contributor partition: " + c.partition());
            }
        }
    }

    /** Every partition that exists now: in-scope connections, content and contributors. */
    public List<String> partitions() {
        List<String> all = new ArrayList<>();
        scope.connectionKeys().forEach(k -> all.add(GraphSnapshotBuilder.catalogPartition(k)));
        all.add(GraphSnapshotBuilder.CONTENT);
        contributors.forEach(c -> all.add(c.partition()));
        return all;
    }

    /** Starts a full rebuild in the background (503 when Neo4j is not usable). Returns the sync id. */
    public long startRebuild(String actor) {
        neo4j.requireAvailable();
        long id = createSync("FULL", List.of(), actor);
        audit.record(actor, "GRAPH_REBUILD_STARTED", "GRAPH_SYNC", id, Map.of());
        executor.execute(() -> run(id, null, actor));
        return id;
    }

    /** Full rebuild on the calling thread (tests, admin tools). Returns the sync id. */
    public long rebuildNow(String actor) {
        neo4j.requireAvailable();
        long id = createSync("FULL", List.of(), actor);
        run(id, null, actor);
        return id;
    }

    /**
     * Syncs the given partitions on the calling thread, when the projection is configured. While Neo4j is down the
     * attempt is recorded as FAILED and nothing else happens: the next sync or a rebuild catches up.
     */
    public Optional<Long> syncNow(List<String> partitions, String actor) {
        if (!neo4j.enabled()) {
            return Optional.empty();
        }
        long id = createSync("PARTITION", partitions, actor);
        run(id, partitions, actor);
        return Optional.of(id);
    }

    /** A connection's catalog changed (scan, relationship review): its partition and content (which link to it). */
    public Optional<Long> syncConnection(String connectionKey, String actor) {
        return syncNow(List.of(GraphSnapshotBuilder.catalogPartition(connectionKey), GraphSnapshotBuilder.CONTENT),
                actor);
    }

    /** Same, in the background, after the current transaction commits. */
    public void requestConnection(String connectionKey, String actor) {
        later(() -> syncConnection(connectionKey, actor));
    }

    /**
     * Asks for a background sync of one partition, for example a contributor's after its data changed. Runs after
     * the current transaction (if any) commits, so the sync reads the change.
     */
    public void requestPartition(String partition, String actor) {
        later(() -> syncNow(List.of(partition), actor));
    }

    private void later(Runnable work) {
        if (!neo4j.enabled()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executor.execute(work);
                }
            });
        } else {
            executor.execute(work);
        }
    }

    private void run(long syncId, List<String> requested, String actor) {
        lock.lock();
        try {
            neo4j.requireAvailable();
            ensureSchema();
            boolean full = requested == null;
            List<String> partitions = full ? partitions() : requested;
            Counts total = new Counts(0, 0, 0, 0);
            for (String partition : partitions) {
                total = total.plus(syncPartition(partition, fragment(partition)));
            }
            if (full) {
                total = total.plus(dropOtherPartitions(partitions));
                jdbc.sql("update bi_graph_sync set partitions = ? where id = ?")
                        .params(partitions.toArray(new String[0]), syncId).update();
            }
            jdbc.sql("""
                            update bi_graph_sync set status = 'SUCCEEDED', finished_at = now(), nodes_written = ?,
                                   edges_written = ?, nodes_removed = ?, edges_removed = ?
                            where id = ?""")
                    .params(total.nodes(), total.edges(), total.nodesRemoved(), total.edgesRemoved(), syncId)
                    .update();
            log.info("Graph sync {} ({}): {} nodes, {} edges written, {} nodes and {} edges removed", syncId,
                    full ? "full" : String.join(",", partitions), total.nodes(), total.edges(), total.nodesRemoved(),
                    total.edgesRemoved());
            if (full) {
                audit.record(actor, "GRAPH_REBUILD_SUCCEEDED", "GRAPH_SYNC", syncId, Map.of("nodes", total.nodes(),
                        "edges", total.edges()));
            }
        } catch (RuntimeException e) {
            String message = e instanceof GraphUnavailableException ? e.getMessage()
                    : "The graph sync failed: " + e.getClass().getSimpleName();
            log.warn("Graph sync {} failed: {}", syncId, e.toString());
            jdbc.sql("update bi_graph_sync set status = 'FAILED', finished_at = now(), error_message = ? where id = ?")
                    .params(message, syncId).update();
            if (requested == null) {
                audit.record(actor, "GRAPH_REBUILD_FAILED", "GRAPH_SYNC", syncId, AuditService.Outcome.FAILURE,
                        Map.of("error", message));
            }
        } finally {
            lock.unlock();
        }
    }

    Fragment fragment(String partition) {
        if (partition.equals(GraphSnapshotBuilder.CONTENT)) {
            return builder.content();
        }
        if (partition.startsWith("catalog-")) {
            return builder.catalog(partition.substring("catalog-".length()), true);
        }
        return contributors.stream().filter(c -> c.partition().equals(partition)).findFirst()
                .map(GraphContributor::contribute).orElse(Fragment.empty());
    }

    private void ensureSchema() {
        if (!schemaReady) {
            neo4j.schema("CREATE CONSTRAINT easybi_entity_uid IF NOT EXISTS FOR (n:Entity) REQUIRE n.uid IS UNIQUE");
            neo4j.schema("CREATE INDEX easybi_entity_partition IF NOT EXISTS FOR (n:Entity) ON (n.partition)");
            schemaReady = true;
        }
    }

    private Counts syncPartition(String partition, Fragment fragment) {
        String stamp = UUID.randomUUID().toString();
        Map<String, List<Map<String, Object>>> nodesByLabel = new LinkedHashMap<>();
        Set<String> uids = new LinkedHashSet<>();
        for (Node n : fragment.nodes()) {
            if (uids.add(n.uid())) {
                Map<String, Object> props = new HashMap<>(n.properties());
                props.put("kind", n.label());
                nodesByLabel.computeIfAbsent(n.label(), k -> new ArrayList<>())
                        .add(Map.of("uid", n.uid(), "props", props));
            }
        }
        Map<String, List<Map<String, Object>>> edgesByType = new LinkedHashMap<>();
        Set<String> edgeIds = new LinkedHashSet<>();
        for (Edge e : fragment.edges()) {
            if (e.from() != null && e.to() != null && edgeIds.add(e.type() + "|" + e.uid())) {
                edgesByType.computeIfAbsent(e.type(), k -> new ArrayList<>()).add(Map.of("from", e.from(),
                        "to", e.to(), "uid", e.uid(), "props", e.properties()));
            }
        }
        int nodes = 0;
        for (Map.Entry<String, List<Map<String, Object>>> group : nodesByLabel.entrySet()) {
            String removeLabels = BUILT_IN_LABELS.stream().filter(l -> !l.equals(group.getKey()))
                    .map(l -> "n:" + l).reduce((a, b) -> a + ", " + b).orElse("n:Entity");
            String cypher = """
                    UNWIND $rows AS r
                    MERGE (n:Entity {uid: r.uid})
                    SET n = r.props, n.uid = r.uid, n.partition = $partition, n.syncId = $stamp
                    SET n:%s
                    REMOVE %s
                    RETURN count(n) AS written""".formatted(group.getKey(), removeLabels);
            nodes += writeInBatches(cypher, group.getValue(), partition, stamp);
        }
        int edges = 0;
        for (Map.Entry<String, List<Map<String, Object>>> group : edgesByType.entrySet()) {
            String cypher = """
                    UNWIND $rows AS r
                    MATCH (a:Entity {uid: r.from})
                    MATCH (b:Entity {uid: r.to})
                    MERGE (a)-[e:%s {uid: r.uid}]->(b)
                    SET e = r.props, e.uid = r.uid, e.partition = $partition, e.syncId = $stamp
                    RETURN count(e) AS written""".formatted(group.getKey());
            edges += writeInBatches(cypher, group.getValue(), partition, stamp);
        }
        int edgesRemoved = neo4j.write(tx -> tx.run("""
                        MATCH (n:Entity {partition: $partition})-[e]-()
                        WHERE e.partition = $partition AND e.syncId <> $stamp
                        WITH DISTINCT e DELETE e RETURN count(e) AS removed""",
                Map.of("partition", partition, "stamp", stamp)).single().get("removed").asInt());
        int nodesRemoved = neo4j.write(tx -> tx.run("""
                        MATCH (n:Entity {partition: $partition}) WHERE n.syncId <> $stamp
                        DETACH DELETE n RETURN count(n) AS removed""",
                Map.of("partition", partition, "stamp", stamp)).single().get("removed").asInt());
        return new Counts(nodes, edges, nodesRemoved, edgesRemoved);
    }

    private int writeInBatches(String cypher, List<Map<String, Object>> rows, String partition, String stamp) {
        int written = 0;
        for (int i = 0; i < rows.size(); i += batchSize) {
            List<Map<String, Object>> batch = rows.subList(i, Math.min(rows.size(), i + batchSize));
            written += neo4j.write(tx -> tx.run(cypher, Map.of("rows", batch, "partition", partition,
                    "stamp", stamp)).single().get("written").asInt());
        }
        return written;
    }

    private Counts dropOtherPartitions(List<String> partitions) {
        int removed = neo4j.write(tx -> tx.run("""
                        MATCH (n:Entity) WHERE n.partition IS NULL OR NOT n.partition IN $partitions
                        DETACH DELETE n RETURN count(n) AS removed""",
                Map.of("partitions", partitions)).single().get("removed").asInt());
        return new Counts(0, 0, removed, 0);
    }

    private long createSync(String mode, List<String> partitions, String actor) {
        return jdbc.sql("""
                        insert into bi_graph_sync (mode, partitions, status, triggered_by)
                        values (?, ?, 'RUNNING', ?) returning id""")
                .params(mode, partitions.toArray(new String[0]), actor).query(Long.class).single();
    }

    public List<SyncView> recent(int limit) {
        return jdbc.sql("select * from bi_graph_sync order by id desc limit ?").param(Math.max(1, Math.min(100, limit)))
                .query(GraphSyncService::mapSync).list();
    }

    public Optional<SyncView> find(long id) {
        return jdbc.sql("select * from bi_graph_sync where id = ?").param(id).query(GraphSyncService::mapSync)
                .optional();
    }

    private static SyncView mapSync(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new SyncView(rs.getLong("id"), rs.getString("mode"),
                java.util.Arrays.asList((String[]) rs.getArray("partitions").getArray()), rs.getString("status"),
                rs.getString("triggered_by"), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class), rs.getObject("nodes_written", Integer.class),
                rs.getObject("edges_written", Integer.class), rs.getObject("nodes_removed", Integer.class),
                rs.getObject("edges_removed", Integer.class), rs.getString("error_message"));
    }

    /** Node counts by label and edge counts by type, straight from Neo4j. */
    public Map<String, Map<String, Long>> counts() {
        Map<String, Long> nodes = new LinkedHashMap<>();
        Map<String, Long> edges = new LinkedHashMap<>();
        neo4j.read(tx -> {
            tx.run("MATCH (n:Entity) RETURN n.kind AS kind, count(*) AS c ORDER BY kind").list()
                    .forEach(r -> nodes.put(r.get("kind").asString("?"), r.get("c").asLong()));
            tx.run("MATCH (:Entity)-[e]->(:Entity) RETURN type(e) AS t, count(*) AS c ORDER BY t").list()
                    .forEach(r -> edges.put(r.get("t").asString(), r.get("c").asLong()));
            return null;
        });
        return Map.of("nodes", nodes, "edges", edges);
    }

    /** A restart kills running syncs; mark them failed. */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedSyncs() {
        jdbc.sql("""
                update bi_graph_sync set status = 'FAILED', finished_at = now(),
                       error_message = 'Interrupted by an application restart'
                where status = 'RUNNING'""").update();
    }
}
