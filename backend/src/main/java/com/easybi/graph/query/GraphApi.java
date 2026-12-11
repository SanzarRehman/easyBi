package com.easybi.graph.query;

import com.easybi.graph.relationship.RelationshipModel.Cardinality;
import com.easybi.graph.relationship.RelationshipModel.Method;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.sync.GraphSyncService.SyncView;
import java.util.List;
import java.util.Map;

/** Response shapes of the graph API. {@code source} says which store answered: NEO4J or POSTGRES (the fallback). */
public final class GraphApi {

    private GraphApi() {
    }

    public enum Source { NEO4J, POSTGRES }

    /** Object types accepted by lineage and impact. */
    public enum ObjectType { TABLE, COLUMN, DATASET, REPORT, DASHBOARD }

    /** A node: {@code kind} is its label (Table, View, Column, Dataset, ...), {@code id} its platform id. */
    public record NodeView(String uid, String kind, Long id, String name, Map<String, Object> properties) {
    }

    public record EdgeView(String type, String from, String to, Map<String, Object> properties) {
    }

    /** One join step, oriented along the path: {@code cardinality} is seen from {@code fromTable}. */
    public record Hop(long fromTableId, String fromTable, long toTableId, String toTable, long relationshipId,
                      String relationshipKey, List<String> fromColumns, List<String> toColumns,
                      Cardinality cardinality, State state, Method method, double confidence, boolean verified) {
    }

    /** {@code verified}: every hop is VERIFIED. */
    public record JoinPath(List<Hop> hops, boolean verified) {
    }

    /**
     * {@code path}: the first shortest path (null when none); {@code ambiguous}: several paths are equally short, all
     * listed in {@code alternatives} (besides {@code path}); {@code includesPending}: PENDING_REVIEW and INFERRED
     * relationships were allowed (their hops have {@code verified: false}).
     */
    public record JoinPathResult(long fromTableId, long toTableId, boolean found, JoinPath path, boolean ambiguous,
                                 List<JoinPath> alternatives, boolean includesPending, Source source) {
    }

    /** {@code upstream}: what the object is built from; {@code downstream}: what is built on it. */
    public record LineageResult(NodeView root, List<NodeView> upstream, List<NodeView> downstream,
                                List<EdgeView> edges, boolean truncated, Source source) {
    }

    /** Everything downstream of a table or column that the caller may see, grouped by kind. */
    public record ImpactResult(NodeView root, List<NodeView> views, List<NodeView> datasets, List<NodeView> reports,
                               List<NodeView> dashboards, boolean truncated, Source source) {
    }

    public record Neighbourhood(NodeView root, List<NodeView> nodes, List<EdgeView> edges, boolean truncated) {
    }

    /**
     * {@code enabled}: easybi.graph.uri is set; {@code available}: Neo4j answers; {@code counts}: nodes by label and
     * edges by type (only when available).
     */
    public record Status(boolean enabled, boolean available, String error, List<String> scopeSchemas,
                         SyncView lastSync, SyncView lastSuccessfulSync, Map<String, Map<String, Long>> counts,
                         List<SyncView> recentFailures) {
    }
}
