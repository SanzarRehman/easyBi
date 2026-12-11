package com.easybi.graph.query;

import com.easybi.graph.neo4j.Neo4jGateway;
import com.easybi.graph.query.GraphApi.EdgeView;
import com.easybi.graph.query.GraphApi.NodeView;
import com.easybi.graph.query.GraphApi.Source;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.neo4j.driver.Value;

/** Traversal steps answered by Neo4j. */
final class Neo4jGraphReader implements GraphReader {

    private final Neo4jGateway neo4j;

    Neo4jGraphReader(Neo4jGateway neo4j) {
        this.neo4j = neo4j;
    }

    @Override
    public Source source() {
        return Source.NEO4J;
    }

    @Override
    public Optional<NodeView> node(String uid) {
        return neo4j.read(tx -> tx.run("MATCH (n:Entity {uid: $uid}) RETURN properties(n) AS p", Map.of("uid", uid))
                .list().stream().findFirst().map(r -> nodeView(r.get("p"))));
    }

    @Override
    public Touching touching(Collection<String> uids, Set<String> types) {
        if (uids.isEmpty()) {
            return new Touching(List.of(), Map.of());
        }
        return neo4j.read(tx -> {
            List<EdgeView> edges = new ArrayList<>();
            Map<String, NodeView> nodes = new LinkedHashMap<>();
            tx.run("""
                            UNWIND $uids AS u
                            MATCH (n:Entity {uid: u})-[e]-(m:Entity)
                            WHERE type(e) IN $types
                            RETURN DISTINCT type(e) AS type, startNode(e).uid AS from, endNode(e).uid AS to,
                                   properties(e) AS ep, properties(m) AS mp""",
                    Map.of("uids", List.copyOf(uids), "types", List.copyOf(types))).list()
                    .forEach(r -> {
                        edges.add(new EdgeView(r.get("type").asString(), r.get("from").asString(),
                                r.get("to").asString(), clean(r.get("ep").asMap())));
                        NodeView other = nodeView(r.get("mp"));
                        nodes.put(other.uid(), other);
                    });
            return new Touching(edges, nodes);
        });
    }

    static NodeView nodeView(Value props) {
        Map<String, Object> p = new HashMap<>(props.asMap());
        String uid = (String) p.remove("uid");
        String kind = (String) p.remove("kind");
        Object id = p.remove("id");
        Object name = p.remove("name");
        p.remove("partition");
        p.remove("syncId");
        return new NodeView(uid, kind, id instanceof Number n ? n.longValue() : null,
                name == null ? null : name.toString(), new java.util.TreeMap<>(p));
    }

    private static Map<String, Object> clean(Map<String, Object> props) {
        Map<String, Object> p = new java.util.TreeMap<>(props);
        p.remove("uid");
        p.remove("partition");
        p.remove("syncId");
        return p;
    }
}
