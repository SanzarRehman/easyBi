package com.easybi.graph.sync;

import com.easybi.graph.neo4j.Neo4jGateway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps the content partition (datasets, reports, dashboards) of the projection current without hooks in those
 * modules: every {@code easybi.graph.content-poll-millis} it compares a cheap fingerprint of the content tables (row
 * counts and latest change) with the last synced one and syncs when it differs. Off when the projection or the
 * scheduler is off.
 */
@Component
public class ContentWatcher {

    private final JdbcClient jdbc;
    private final Neo4jGateway neo4j;
    private final GraphSyncService sync;
    private final boolean schedulerEnabled;
    private volatile String lastFingerprint;

    public ContentWatcher(JdbcClient jdbc, Neo4jGateway neo4j, GraphSyncService sync,
                          @Value("${easybi.scheduler.enabled:true}") boolean schedulerEnabled) {
        this.jdbc = jdbc;
        this.neo4j = neo4j;
        this.sync = sync;
        this.schedulerEnabled = schedulerEnabled;
    }

    @Scheduled(fixedDelayString = "${easybi.graph.content-poll-millis:60000}",
            initialDelayString = "${easybi.graph.content-poll-millis:60000}")
    public void poll() {
        if (schedulerEnabled) {
            check();
        }
    }

    /** Syncs the content partition when it changed since the last check. Returns whether it synced. */
    public boolean check() {
        if (!neo4j.usable()) {
            return false;
        }
        String fingerprint = fingerprint();
        if (fingerprint.equals(lastFingerprint)) {
            return false;
        }
        sync.syncNow(java.util.List.of(GraphSnapshotBuilder.CONTENT), "system");
        lastFingerprint = fingerprint;
        return true;
    }

    String fingerprint() {
        return jdbc.sql("""
                select (select count(*) || '/' || coalesce(max(updated_at)::text, '') from bi_dataset) || '|' ||
                       (select count(*) || '/' || coalesce(max(updated_at)::text, '') from bi_report) || '|' ||
                       (select count(*) || '/' || coalesce(max(updated_at)::text, '') from bi_dashboard) || '|' ||
                       (select count(*) || '/' || coalesce(max(id), 0) from bi_report_version) || '|' ||
                       (select count(*) || '/' || coalesce(max(id), 0) from bi_dashboard_version)""")
                .query(String.class).single();
    }
}
