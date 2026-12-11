package com.easybi.graph;

import com.easybi.catalog.scan.ScanService.CatalogScanned;
import com.easybi.graph.relationship.RelationshipDiscovery;
import com.easybi.graph.relationship.ViewLineage;
import com.easybi.graph.sync.GraphSyncService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * What happens after every successful scan, on the scanning thread: view lineage, relationship discovery, then an
 * incremental graph sync of the connection when something changed. Each step is independent and never fails the
 * scan; a failed step is logged (and lineage failures become failed objects).
 */
@Component
public class PostScanPipeline {

    private static final Logger log = LoggerFactory.getLogger(PostScanPipeline.class);

    private final ViewLineage lineage;
    private final RelationshipDiscovery discovery;
    private final GraphSyncService sync;

    public PostScanPipeline(ViewLineage lineage, RelationshipDiscovery discovery, GraphSyncService sync) {
        this.lineage = lineage;
        this.discovery = discovery;
        this.sync = sync;
    }

    @EventListener
    public void afterScan(CatalogScanned scan) {
        boolean changed = scan.changed() > 0 || !"INCREMENTAL".equals(scan.scanType());
        try {
            ViewLineage.Result views = lineage.refresh(scan.connectionKey(), scan.scanJobId());
            changed |= views.added() + views.removed() > 0;
        } catch (RuntimeException e) {
            log.warn("View lineage after scan {} failed: {}", scan.scanJobId(), e.toString());
        }
        try {
            changed |= discovery.discover(scan.connectionKey(), scan.scanJobId()).changed();
        } catch (RuntimeException e) {
            log.warn("Relationship discovery after scan {} failed: {}", scan.scanJobId(), e.toString());
        }
        if (changed) {
            try {
                sync.syncConnection(scan.connectionKey(), "scan:" + scan.scanJobId());
            } catch (RuntimeException e) {
                log.warn("Graph sync after scan {} failed: {}", scan.scanJobId(), e.toString());
            }
        }
    }
}
