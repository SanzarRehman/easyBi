package com.easybi.glossary;

import com.easybi.graph.neo4j.Neo4jGateway;
import com.easybi.graph.sync.GraphSyncService;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Keeps the glossary partition of the graph current without hooks in the term workflow: on the content poll it
 * compares a cheap fingerprint of terms, mappings, rules and relations with the last synced one.
 */
@Component
public class GlossaryGraphWatcher {

    private final JdbcClient jdbc;
    private final Neo4jGateway neo4j;
    private final GraphSyncService sync;
    private final boolean schedulerEnabled;
    private volatile String lastFingerprint;

    public GlossaryGraphWatcher(JdbcClient jdbc, Neo4jGateway neo4j, GraphSyncService sync,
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

    /** Syncs the glossary partition when it changed since the last check. Returns whether it synced. */
    public boolean check() {
        if (!neo4j.usable()) {
            return false;
        }
        String fingerprint = fingerprint();
        if (fingerprint.equals(lastFingerprint)) {
            return false;
        }
        sync.syncNow(List.of(GlossaryGraphContributor.PARTITION), "system");
        lastFingerprint = fingerprint;
        return true;
    }

    String fingerprint() {
        return jdbc.sql("""
                select (select count(*) || '/' || coalesce(max(updated_at)::text, '') from glossary_term) || '|' ||
                       (select count(*) || '/' || coalesce(max(id), 0) from glossary_term_mapping) || '|' ||
                       (select count(*) || '/' || coalesce(max(updated_at)::text, '') from glossary_term_rule) || '|' ||
                       (select count(*) || '/' || coalesce(max(id), 0) from glossary_term_relation) || '|' ||
                       (select count(*) || '/' || coalesce(max(updated_at)::text, '') from glossary_domain)""")
                .query(String.class).single();
    }
}
