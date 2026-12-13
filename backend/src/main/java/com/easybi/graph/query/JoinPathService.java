package com.easybi.graph.query;

import com.easybi.common.ApiException;
import com.easybi.graph.GraphScope;
import com.easybi.graph.GraphUnavailableException;
import com.easybi.graph.neo4j.Neo4jGateway;
import com.easybi.graph.query.GraphApi.Hop;
import com.easybi.graph.query.GraphApi.JoinPath;
import com.easybi.graph.query.GraphApi.JoinPathResult;
import com.easybi.graph.query.GraphApi.Source;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.graph.sync.GraphModel.Uids;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Shortest join paths between two tables through the relationship registry (KG-09, KG-10). Only VERIFIED
 * relationships count unless pending ones are asked for (then they are marked {@code verified: false}). When several
 * paths are equally short the answer is flagged ambiguous and every path is listed, so nothing picks one silently.
 *
 * <p>Neo4j answers when it is usable ({@code allShortestPaths} over REFERENCES edges); otherwise a breadth-first
 * search over the same relationships in the platform database does, with the same result. Both only consider tables
 * in the graph scope. Paths are ordered by their relationship ids, so the first one is stable.
 */
@Service
public class JoinPathService {

    private static final Logger log = LoggerFactory.getLogger(JoinPathService.class);
    static final int MAX_HOPS = 8;
    static final int MAX_PATHS = 20;

    private final Neo4jGateway neo4j;
    private final RelationshipRepository relationships;
    private final GraphScope scope;
    private final JdbcClient jdbc;

    public JoinPathService(Neo4jGateway neo4j, RelationshipRepository relationships, GraphScope scope,
                           JdbcClient jdbc) {
        this.neo4j = neo4j;
        this.relationships = relationships;
        this.scope = scope;
        this.jdbc = jdbc;
    }

    public JoinPathResult find(long from, long to, boolean includePending, boolean allowNeo4j) {
        if (from == to) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose two different tables");
        }
        String fromCanonical = canonical(from);
        String toCanonical = canonical(to);
        Set<State> states = includePending ? Set.of(State.VERIFIED, State.PENDING_REVIEW, State.INFERRED)
                : Set.of(State.VERIFIED);
        Map<Long, Relationship> edges = new HashMap<>();
        for (Relationship r : relationships.activeInStates(states)) {
            if (scope.accepts(r.source().schema()) && scope.accepts(r.target().schema())) {
                edges.put(r.id(), r);
            }
        }
        List<List<Long>> paths = null;
        Source source = Source.POSTGRES;
        if (allowNeo4j && neo4j.usable()) {
            try {
                paths = neo4jPaths(fromCanonical, toCanonical, states, edges);
                source = Source.NEO4J;
            } catch (GraphUnavailableException e) {
                log.info("Join path falls back to the platform database: {}", e.getMessage());
            }
        }
        if (paths == null) {
            paths = bfs(from, to, edges);
        }
        List<JoinPath> joinPaths = paths.stream().sorted(JoinPathService::compare).limit(MAX_PATHS)
                .map(ids -> toPath(from, ids, edges)).toList();
        if (joinPaths.isEmpty()) {
            return new JoinPathResult(from, to, false, null, false, List.of(), includePending, source);
        }
        return new JoinPathResult(from, to, true, joinPaths.getFirst(), joinPaths.size() > 1,
                joinPaths.subList(1, joinPaths.size()), includePending, source);
    }

    private List<List<Long>> neo4jPaths(String from, String to, Set<State> states, Map<Long, Relationship> known) {
        List<List<Long>> paths = neo4j.read(tx -> tx.run("""
                        MATCH (a:Entity {uid: $from}), (b:Entity {uid: $to})
                        MATCH p = allShortestPaths((a)-[:REFERENCES*..%d]-(b))
                        WHERE all(r IN relationships(p) WHERE r.state IN $states)
                        RETURN [r IN relationships(p) | r.relationshipId] AS ids
                        LIMIT 100""".formatted(MAX_HOPS),
                Map.of("from", Uids.table(from), "to", Uids.table(to),
                        "states", states.stream().map(Enum::name).toList()))
                .list(r -> r.get("ids").asList(v -> v.asLong())));
        // A projection that lags behind the registry may name a relationship that changed since: re-check them all.
        List<List<Long>> current = paths.stream().filter(ids -> known.keySet().containsAll(ids)).toList();
        if (current.size() != paths.size()) {
            throw new GraphUnavailableException("The graph projection is out of date");
        }
        return current;
    }

    /** All shortest paths as relationship-id lists, by breadth-first search over undirected relationships. */
    static List<List<Long>> bfs(long from, long to, Map<Long, Relationship> edges) {
        Map<Long, List<long[]>> adjacent = new HashMap<>();
        for (Relationship r : edges.values()) {
            long a = r.source().tableId();
            long b = r.target().tableId();
            adjacent.computeIfAbsent(a, k -> new ArrayList<>()).add(new long[] {b, r.id()});
            if (a != b) {
                adjacent.computeIfAbsent(b, k -> new ArrayList<>()).add(new long[] {a, r.id()});
            }
        }
        Map<Long, Integer> distance = new HashMap<>();
        Map<Long, List<long[]>> parents = new HashMap<>();
        Deque<Long> queue = new ArrayDeque<>();
        distance.put(from, 0);
        queue.add(from);
        while (!queue.isEmpty()) {
            long node = queue.poll();
            int d = distance.get(node);
            if (node == to || d >= MAX_HOPS) {
                continue;
            }
            for (long[] next : adjacent.getOrDefault(node, List.of())) {
                Integer known = distance.get(next[0]);
                if (known == null) {
                    distance.put(next[0], d + 1);
                    queue.add(next[0]);
                }
                if (known == null || known == d + 1) {
                    parents.computeIfAbsent(next[0], k -> new ArrayList<>()).add(new long[] {node, next[1]});
                }
            }
        }
        List<List<Long>> paths = new ArrayList<>();
        if (distance.containsKey(to)) {
            collect(to, from, parents, new ArrayDeque<>(), paths);
        }
        return paths;
    }

    private static void collect(long node, long from, Map<Long, List<long[]>> parents, Deque<Long> suffix,
                                List<List<Long>> out) {
        if (out.size() >= 100) {
            return;
        }
        if (node == from) {
            out.add(new ArrayList<>(suffix));
            return;
        }
        for (long[] parent : parents.getOrDefault(node, List.of())) {
            suffix.addFirst(parent[1]);
            collect(parent[0], from, parents, suffix, out);
            suffix.removeFirst();
        }
    }

    private static int compare(List<Long> a, List<Long> b) {
        for (int i = 0; i < Math.min(a.size(), b.size()); i++) {
            int c = Long.compare(a.get(i), b.get(i));
            if (c != 0) {
                return c;
            }
        }
        return Integer.compare(a.size(), b.size());
    }

    /**
     * Verified relationships from a table to itself (an employee's manager, a category's parent), each as a one-hop
     * path from the referencing columns to the referenced row, in relationship id order.
     */
    public List<JoinPath> selfPaths(long tableId) {
        List<JoinPath> self = new ArrayList<>();
        for (Relationship r : relationships.activeInStates(Set.of(State.VERIFIED))) {
            if (r.source().tableId() == tableId && r.target().tableId() == tableId
                    && scope.accepts(r.source().schema())) {
                self.add(toPath(tableId, List.of(r.id()), Map.of(r.id(), r)));
            }
        }
        self.sort(java.util.Comparator.comparingLong(p -> p.hops().getFirst().relationshipId()));
        return self;
    }

    private static JoinPath toPath(long from, List<Long> ids, Map<Long, Relationship> edges) {
        List<Hop> hops = new ArrayList<>();
        long at = from;
        for (long id : ids) {
            Relationship r = edges.get(id);
            boolean forward = r.source().tableId() == at;
            var near = forward ? r.source() : r.target();
            var far = forward ? r.target() : r.source();
            hops.add(new Hop(near.tableId(), near.schema() + "." + near.table(), far.tableId(),
                    far.schema() + "." + far.table(), r.id(), r.key(), near.columns(), far.columns(),
                    forward ? r.cardinality() : r.cardinality().reversed(), r.state(), r.method(), r.confidence(),
                    r.state() == State.VERIFIED));
            at = far.tableId();
        }
        return new JoinPath(hops, hops.stream().allMatch(Hop::verified));
    }

    private String canonical(long tableId) {
        return jdbc.sql("select canonical_id from bi_table where id = ? and status = 'ACTIVE'").param(tableId)
                .query(String.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table not found"));
    }
}
