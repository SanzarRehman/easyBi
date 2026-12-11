package com.easybi.graph.query;

import com.easybi.common.ApiException;
import com.easybi.graph.GraphScope;
import com.easybi.graph.GraphUnavailableException;
import com.easybi.graph.neo4j.Neo4jGateway;
import com.easybi.graph.query.GraphApi.EdgeView;
import com.easybi.graph.query.GraphApi.ImpactResult;
import com.easybi.graph.query.GraphApi.LineageResult;
import com.easybi.graph.query.GraphApi.Neighbourhood;
import com.easybi.graph.query.GraphApi.NodeView;
import com.easybi.graph.query.GraphApi.ObjectType;
import com.easybi.graph.sync.GraphModel.Edge;
import com.easybi.graph.sync.GraphModel.Edges;
import com.easybi.graph.sync.GraphModel.Fragment;
import com.easybi.graph.sync.GraphModel.Labels;
import com.easybi.graph.sync.GraphModel.Node;
import com.easybi.graph.sync.GraphModel.Uids;
import com.easybi.graph.sync.GraphSnapshotBuilder;
import com.easybi.identity.AppUser;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Lineage and impact (KG-11), and the explorer's neighbourhood view (KG-07).
 *
 * <p>Data flows table → view (DERIVED_FROM), table or column → dataset (USED_BY_DATASET), dataset → report
 * (USED_BY_REPORT) and report → dashboard (CONTAINS_VISUAL). Lineage walks those edges upstream and downstream from
 * the object; a column's lineage starts upstream at its table. Traversal never steps into other columns, so a table's
 * lineage lists objects, not every column. Results contain only what the caller may see. Lineage and impact use
 * Neo4j when it is usable and otherwise the same graph built from the platform database; the neighbourhood view
 * needs Neo4j (503 otherwise).
 */
@Service
public class LineageService {

    private static final Logger log = LoggerFactory.getLogger(LineageService.class);
    static final int MAX_NODES = 500;
    static final Set<String> FLOW = Set.of(Edges.DERIVED_FROM, Edges.USED_BY_DATASET, Edges.USED_BY_REPORT,
            Edges.CONTAINS_VISUAL);
    private static final Set<String> REVERSED = Set.of(Edges.DERIVED_FROM, Edges.CONTAINS_VISUAL);

    private final Neo4jGateway neo4j;
    private final GraphSnapshotBuilder builder;
    private final GraphScope scope;
    private final GraphVisibility visibility;
    private final JdbcClient jdbc;

    public LineageService(Neo4jGateway neo4j, GraphSnapshotBuilder builder, GraphScope scope,
                          GraphVisibility visibility, JdbcClient jdbc) {
        this.neo4j = neo4j;
        this.builder = builder;
        this.scope = scope;
        this.visibility = visibility;
        this.jdbc = jdbc;
    }

    public LineageResult lineage(AppUser user, ObjectType type, long id, int depth, boolean allowNeo4j) {
        if (depth < 1 || depth > 10) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "depth must be between 1 and 10");
        }
        String uid = uid(type, id);
        try {
            return lineage(user, reader(allowNeo4j, uid), uid, depth);
        } catch (GraphUnavailableException e) {
            log.info("Lineage falls back to the platform database: {}", e.getMessage());
            return lineage(user, fallback(uid), uid, depth);
        }
    }

    public ImpactResult impact(AppUser user, ObjectType type, long id, boolean allowNeo4j) {
        if (type != ObjectType.TABLE && type != ObjectType.COLUMN) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Impact analysis is for TABLE or COLUMN");
        }
        LineageResult lineage = lineage(user, type, id, 10, allowNeo4j);
        List<NodeView> views = new ArrayList<>();
        List<NodeView> datasets = new ArrayList<>();
        List<NodeView> reports = new ArrayList<>();
        List<NodeView> dashboards = new ArrayList<>();
        for (NodeView n : lineage.downstream()) {
            switch (n.kind()) {
                case Labels.VIEW -> views.add(n);
                case Labels.DATASET -> datasets.add(n);
                case Labels.REPORT -> reports.add(n);
                case Labels.DASHBOARD -> dashboards.add(n);
                default -> { }
            }
        }
        return new ImpactResult(lineage.root(), views, datasets, reports, dashboards, lineage.truncated(),
                lineage.source());
    }

    /** The node and everything within {@code hops} steps along any edge, at most {@code limit} nodes. Neo4j only. */
    public Neighbourhood neighbourhood(AppUser user, String uid, int hops, int limit) {
        if (hops < 1 || hops > 3) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "hops must be between 1 and 3");
        }
        if (limit < 1 || limit > 300) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit must be between 1 and 300");
        }
        GraphReader reader = new Neo4jGraphReader(neo4j);
        NodeView root = reader.node(uid).orElseThrow(LineageService::notInGraph);
        if (!visibility.visible(user, List.of(root)).contains(uid)) {
            throw notInGraph();
        }
        Set<String> all = allEdgeTypes();
        Map<String, NodeView> nodes = new LinkedHashMap<>();
        nodes.put(uid, root);
        Map<String, EdgeView> edges = new LinkedHashMap<>();
        Set<String> frontier = Set.of(uid);
        boolean truncated = false;
        for (int step = 0; step < hops && !frontier.isEmpty() && !truncated; step++) {
            GraphReader.Touching touching = reader.touching(frontier, all);
            Set<String> next = new LinkedHashSet<>();
            for (EdgeView e : touching.edges()) {
                for (String end : List.of(e.from(), e.to())) {
                    if (!nodes.containsKey(end)) {
                        if (nodes.size() >= limit) {
                            truncated = true;
                            continue;
                        }
                        nodes.put(end, touching.nodes().get(end));
                        next.add(end);
                    }
                }
                if (nodes.containsKey(e.from()) && nodes.containsKey(e.to())) {
                    edges.put(e.type() + "|" + e.from() + "|" + e.to() + "|" + e.properties(), e);
                }
            }
            frontier = next;
        }
        Set<String> visible = visibility.visible(user, nodes.values());
        List<NodeView> shown = nodes.values().stream().filter(n -> visible.contains(n.uid()) && !n.uid().equals(uid))
                .toList();
        return new Neighbourhood(root, shown, edges.values().stream()
                .filter(e -> visible.contains(e.from()) && visible.contains(e.to())).toList(), truncated);
    }

    private Set<String> allEdgeTypes() {
        return neo4j.read(tx -> new HashSet<>(tx.run("CALL db.relationshipTypes() YIELD relationshipType "
                + "RETURN collect(relationshipType) AS types").single().get("types").asList(v -> v.asString())));
    }

    private LineageResult lineage(AppUser user, GraphReader reader, String uid, int depth) {
        NodeView root = reader.node(uid).orElseThrow(LineageService::notInGraph);
        if (!visibility.visible(user, List.of(root)).contains(uid)) {
            throw notInGraph();
        }
        Map<String, NodeView> up = new LinkedHashMap<>();
        Map<String, NodeView> down = new LinkedHashMap<>();
        Map<String, EdgeView> edges = new LinkedHashMap<>();
        boolean[] truncated = {false};
        Set<String> upStart = Set.of(uid);
        if (Labels.COLUMN.equals(root.kind())) {
            GraphReader.Touching owner = reader.touching(Set.of(uid), Set.of(Edges.HAS_COLUMN));
            Set<String> tables = new LinkedHashSet<>();
            for (EdgeView e : owner.edges()) {
                if (e.to().equals(uid)) {
                    up.put(e.from(), owner.nodes().get(e.from()));
                    edges.put(key(e), e);
                    tables.add(e.from());
                }
            }
            upStart = tables;
        }
        walk(reader, upStart, uid, false, depth, up, edges, truncated);
        walk(reader, Set.of(uid), uid, true, depth, down, edges, truncated);
        Set<NodeView> candidates = new LinkedHashSet<>(up.values());
        candidates.addAll(down.values());
        Set<String> visible = visibility.visible(user, candidates);
        visible.add(uid);
        Comparator<NodeView> order = Comparator.comparing(NodeView::kind).thenComparing(n -> n.name() == null ? ""
                : n.name()).thenComparing(NodeView::uid);
        return new LineageResult(root,
                up.values().stream().filter(n -> visible.contains(n.uid())).sorted(order).toList(),
                down.values().stream().filter(n -> visible.contains(n.uid())).sorted(order).toList(),
                edges.values().stream().filter(e -> visible.contains(e.from()) && visible.contains(e.to()))
                        .sorted(Comparator.comparing(LineageService::key)).toList(),
                truncated[0], reader.source());
    }

    /** Breadth-first along flow edges; {@code downstream} follows data from producers to consumers. */
    private static void walk(GraphReader reader, Set<String> start, String root, boolean downstream, int depth,
                             Map<String, NodeView> found, Map<String, EdgeView> edges, boolean[] truncated) {
        Set<String> frontier = start;
        for (int step = 0; step < depth && !frontier.isEmpty(); step++) {
            GraphReader.Touching touching = reader.touching(frontier, FLOW);
            Set<String> next = new LinkedHashSet<>();
            for (EdgeView e : touching.edges()) {
                boolean reversed = REVERSED.contains(e.type());
                String producer = reversed ? e.to() : e.from();
                String consumer = reversed ? e.from() : e.to();
                String from = downstream ? producer : consumer;
                String to = downstream ? consumer : producer;
                NodeView target = touching.nodes().get(to);
                if (!frontier.contains(from) || target == null || Labels.COLUMN.equals(target.kind())
                        || to.equals(root)) {
                    continue;
                }
                edges.put(key(e), e);
                if (!found.containsKey(to)) {
                    if (found.size() >= MAX_NODES) {
                        truncated[0] = true;
                        continue;
                    }
                    found.put(to, target);
                    next.add(to);
                }
            }
            frontier = next;
        }
    }

    private static String key(EdgeView e) {
        return e.type() + "|" + e.from() + "|" + e.to();
    }

    private GraphReader reader(boolean allowNeo4j, String uid) {
        return allowNeo4j && neo4j.usable() ? new Neo4jGraphReader(neo4j) : fallback(uid);
    }

    /** The lineage graph from the platform database: in-scope catalogs (without columns), content, the root column. */
    GraphReader fallback(String rootUid) {
        List<Fragment> fragments = new ArrayList<>();
        for (String key : scope.connectionKeys()) {
            fragments.add(builder.catalog(key, false));
        }
        fragments.add(builder.content());
        if (rootUid.startsWith("column:")) {
            String canonical = rootUid.substring("column:".length());
            jdbc.sql("""
                            select c.id, c.name, c.data_type, c.ordinal, c.table_id, t.canonical_id as table_canonical_id
                            from bi_column c join bi_table t on t.id = c.table_id where c.canonical_id = ?""")
                    .param(canonical)
                    .query(rs -> {
                        Map<String, Object> p = new LinkedHashMap<>();
                        p.put("id", rs.getLong("id"));
                        p.put("name", rs.getString("name"));
                        p.put("canonicalId", canonical);
                        p.put("dataType", rs.getString("data_type"));
                        p.put("tableId", rs.getLong("table_id"));
                        p.put("ordinal", rs.getInt("ordinal"));
                        fragments.add(new Fragment(List.of(new Node(rootUid, Labels.COLUMN, p)), List.of(new Edge(
                                Edges.HAS_COLUMN, Uids.table(rs.getString("table_canonical_id")), rootUid))));
                    });
        }
        return new PostgresGraphReader(fragments);
    }

    /** The node uid of a platform object; 404 when it does not exist. */
    String uid(ObjectType type, long id) {
        String sql = switch (type) {
            case TABLE -> "select 'table:' || canonical_id from bi_table where id = ?";
            case COLUMN -> "select 'column:' || canonical_id from bi_column where id = ?";
            case DATASET -> "select 'dataset:' || id from bi_dataset where id = ?";
            case REPORT -> "select 'report:' || id from bi_report where id = ?";
            case DASHBOARD -> "select 'dashboard:' || id from bi_dashboard where id = ?";
        };
        return jdbc.sql(sql).param(id).query(String.class).optional().orElseThrow(LineageService::notInGraph);
    }

    private static ApiException notInGraph() {
        return new ApiException(HttpStatus.NOT_FOUND,
                "Not found, or not in the graph scope (easybi.graph.scope.schemas)");
    }
}
