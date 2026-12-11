package com.easybi.graph.query;

import com.easybi.graph.query.GraphApi.EdgeView;
import com.easybi.graph.query.GraphApi.NodeView;
import com.easybi.graph.query.GraphApi.Source;
import com.easybi.graph.sync.GraphModel.Edge;
import com.easybi.graph.sync.GraphModel.Fragment;
import com.easybi.graph.sync.GraphModel.Node;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Traversal steps answered from an in-memory graph built from the platform database (the fallback while Neo4j is
 * down or not configured). Property values are normalized the way Neo4j returns them (whole numbers as Long).
 */
final class PostgresGraphReader implements GraphReader {

    private final Map<String, NodeView> nodes = new HashMap<>();
    private final Map<String, List<EdgeView>> byNode = new HashMap<>();

    PostgresGraphReader(List<Fragment> fragments) {
        Set<String> seenEdges = new LinkedHashSet<>();
        List<Edge> edges = new ArrayList<>();
        for (Fragment f : fragments) {
            for (Node n : f.nodes()) {
                nodes.putIfAbsent(n.uid(), view(n));
            }
            edges.addAll(f.edges());
        }
        for (Edge e : edges) {
            if (e.from() == null || e.to() == null || !nodes.containsKey(e.from()) || !nodes.containsKey(e.to())
                    || !seenEdges.add(e.type() + "|" + e.uid() + "|" + e.from() + "|" + e.to())) {
                continue;
            }
            EdgeView view = new EdgeView(e.type(), e.from(), e.to(), normalize(e.properties()));
            byNode.computeIfAbsent(e.from(), k -> new ArrayList<>()).add(view);
            if (!e.from().equals(e.to())) {
                byNode.computeIfAbsent(e.to(), k -> new ArrayList<>()).add(view);
            }
        }
    }

    @Override
    public Source source() {
        return Source.POSTGRES;
    }

    @Override
    public Optional<NodeView> node(String uid) {
        return Optional.ofNullable(nodes.get(uid));
    }

    @Override
    public Touching touching(Collection<String> uids, Set<String> types) {
        List<EdgeView> edges = new ArrayList<>();
        Map<String, NodeView> others = new LinkedHashMap<>();
        for (String uid : uids) {
            for (EdgeView e : byNode.getOrDefault(uid, List.of())) {
                if (types.contains(e.type())) {
                    edges.add(e);
                    String other = e.from().equals(uid) ? e.to() : e.from();
                    others.put(other, nodes.get(other));
                }
            }
        }
        return new Touching(edges, others);
    }

    private static NodeView view(Node n) {
        Map<String, Object> p = normalize(n.properties());
        Object id = p.remove("id");
        Object name = p.remove("name");
        return new NodeView(n.uid(), n.label(), id instanceof Number num ? num.longValue() : null,
                name == null ? null : name.toString(), p);
    }

    static Map<String, Object> normalize(Map<String, Object> props) {
        Map<String, Object> p = new TreeMap<>();
        props.forEach((k, v) -> {
            if (v != null) {
                p.put(k, v instanceof Integer || v instanceof Short ? ((Number) v).longValue()
                        : v instanceof Float f ? f.doubleValue() : v instanceof Collection<?> c ? List.copyOf(c) : v);
            }
        });
        return p;
    }
}
