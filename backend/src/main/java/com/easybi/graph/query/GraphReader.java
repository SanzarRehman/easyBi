package com.easybi.graph.query;

import com.easybi.graph.query.GraphApi.EdgeView;
import com.easybi.graph.query.GraphApi.NodeView;
import com.easybi.graph.query.GraphApi.Source;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Read access to the graph for traversals. Two implementations, Neo4j and an in-memory graph built from the platform
 * database, answer the same questions in the same way, so lineage and impact give identical results either way.
 */
interface GraphReader {

    Source source();

    Optional<NodeView> node(String uid);

    /** Edges of the given types touching any of the nodes, with the nodes at their other ends. */
    Touching touching(Collection<String> uids, Set<String> types);

    record Touching(List<EdgeView> edges, Map<String, NodeView> nodes) {
    }
}
