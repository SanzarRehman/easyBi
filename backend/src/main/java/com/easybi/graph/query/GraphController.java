package com.easybi.graph.query;

import com.easybi.common.ApiException;
import com.easybi.graph.GraphScope;
import com.easybi.graph.neo4j.Neo4jGateway;
import com.easybi.graph.query.GraphApi.ImpactResult;
import com.easybi.graph.query.GraphApi.JoinPathResult;
import com.easybi.graph.query.GraphApi.LineageResult;
import com.easybi.graph.query.GraphApi.Neighbourhood;
import com.easybi.graph.query.GraphApi.ObjectType;
import com.easybi.graph.query.GraphApi.Status;
import com.easybi.graph.relationship.RelationshipController;
import com.easybi.graph.sync.GraphSyncService;
import com.easybi.graph.sync.GraphSyncService.SyncView;
import com.easybi.identity.AppUser;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The relationship graph (KG-07, KG-09..12). Reading is for catalog readers, filtered to what they may see; syncing
 * is for data stewards and administrators. Join paths, lineage and impact keep working on the platform database when
 * Neo4j is down; the neighbourhood explorer and syncs answer 503 then.
 */
@RestController
@RequestMapping("/api/graph")
@PreAuthorize(RelationshipController.CATALOG_READERS)
public class GraphController {

    private final Neo4jGateway neo4j;
    private final GraphSyncService sync;
    private final GraphScope scope;
    private final JoinPathService joinPaths;
    private final LineageService lineage;

    public GraphController(Neo4jGateway neo4j, GraphSyncService sync, GraphScope scope, JoinPathService joinPaths,
                           LineageService lineage) {
        this.neo4j = neo4j;
        this.sync = sync;
        this.scope = scope;
        this.joinPaths = joinPaths;
        this.lineage = lineage;
    }

    @GetMapping("/status")
    public Status status() {
        Neo4jGateway.Health health = neo4j.health();
        List<SyncView> recent = sync.recent(50);
        SyncView last = recent.isEmpty() ? null : recent.getFirst();
        SyncView lastOk = recent.stream().filter(s -> "SUCCEEDED".equals(s.status())).findFirst().orElse(null);
        List<SyncView> failures = recent.stream().filter(s -> "FAILED".equals(s.status())).limit(5).toList();
        Map<String, Map<String, Long>> counts = health.available() ? sync.counts() : null;
        return new Status(health.enabled(), health.available(), health.error(), scope.patterns(), last, lastOk,
                counts, failures);
    }

    @GetMapping("/syncs")
    public List<SyncView> syncs(@RequestParam(defaultValue = "20") int limit) {
        return sync.recent(limit);
    }

    @GetMapping("/syncs/{id}")
    public SyncView syncJob(@PathVariable long id) {
        return sync.find(id).orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Sync not found"));
    }

    /** Full rebuild of the projection in the background. */
    @PostMapping("/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize(RelationshipController.REVIEWERS)
    public Map<String, Long> rebuild(@AuthenticationPrincipal AppUser user) {
        return Map.of("id", sync.startRebuild(user.username()));
    }

    @GetMapping("/join-path")
    public JoinPathResult joinPath(@RequestParam long from, @RequestParam long to,
                                   @RequestParam(defaultValue = "false") boolean includePending) {
        return joinPaths.find(from, to, includePending, true);
    }

    @GetMapping("/lineage")
    public LineageResult lineage(@AuthenticationPrincipal AppUser user, @RequestParam ObjectType type,
                                 @RequestParam long id, @RequestParam(defaultValue = "5") int depth) {
        return lineage.lineage(user, type, id, depth, true);
    }

    @GetMapping("/impact")
    public ImpactResult impact(@AuthenticationPrincipal AppUser user, @RequestParam ObjectType type,
                               @RequestParam long id) {
        return lineage.impact(user, type, id, true);
    }

    /** Node by {@code uid}, or by {@code type} and {@code id}; {@code hops} 1..3, {@code limit} 1..300 nodes. */
    @GetMapping("/neighbourhood")
    public Neighbourhood neighbourhood(@AuthenticationPrincipal AppUser user,
                                       @RequestParam(required = false) String uid,
                                       @RequestParam(required = false) ObjectType type,
                                       @RequestParam(required = false) Long id,
                                       @RequestParam(defaultValue = "1") int hops,
                                       @RequestParam(defaultValue = "100") int limit) {
        neo4j.requireAvailable();
        String node = uid;
        if (node == null) {
            if (type == null || id == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Give uid, or type and id");
            }
            node = lineage.uid(type, id);
        }
        return lineage.neighbourhood(user, node, hops, limit);
    }
}
