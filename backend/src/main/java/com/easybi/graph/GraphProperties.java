package com.easybi.graph;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Relationship graph settings ({@code easybi.graph.*}). A blank {@code uri} turns the Neo4j projection off: the
 * relationship registry, view lineage, join paths and lineage still work on the platform database.
 *
 * @param uri               Bolt URI of Neo4j, for example {@code bolt://localhost:7687}; blank disables the projection
 * @param database          Neo4j database name (Community has one: {@code neo4j})
 * @param scope             which source schemas graph sync, join inference, view lineage and profiling may touch
 * @param contentPollMillis how often datasets, reports and dashboards are checked for changes to project
 */
@ConfigurationProperties("easybi.graph")
public record GraphProperties(String uri, String username, String password, String database, Scope scope,
                              Sync sync, Inference inference, Long contentPollMillis) {

    public GraphProperties {
        uri = blankToNull(uri);
        username = blankToNull(username);
        password = blankToNull(password);
        database = blankToNull(database) == null ? "neo4j" : database.trim();
        scope = scope == null ? new Scope(List.of()) : scope;
        sync = sync == null ? new Sync(null, null, null, null) : sync;
        inference = inference == null ? new Inference(null, null, null) : inference;
        contentPollMillis = contentPollMillis == null || contentPollMillis < 1000 ? 60_000L : contentPollMillis;
    }

    public boolean enabled() {
        return uri != null;
    }

    /** @param schemas SQL LIKE patterns of schema names; empty means every schema */
    public record Scope(List<String> schemas) {
        public Scope {
            schemas = schemas == null ? List.of()
                    : schemas.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
    }

    /**
     * @param batchSize             rows per Neo4j write
     * @param connectTimeoutSeconds Bolt connection timeout
     * @param queryTimeoutSeconds   timeout of one Neo4j transaction
     * @param healthCacheSeconds    how long a reachability check is trusted
     */
    public record Sync(Integer batchSize, Integer connectTimeoutSeconds, Integer queryTimeoutSeconds,
                       Integer healthCacheSeconds) {
        public Sync {
            batchSize = clamp(batchSize, 500, 1, 10_000);
            connectTimeoutSeconds = clamp(connectTimeoutSeconds, 5, 1, 120);
            queryTimeoutSeconds = clamp(queryTimeoutSeconds, 60, 1, 3600);
            healthCacheSeconds = clamp(healthCacheSeconds, 15, 0, 3600);
        }
    }

    /**
     * @param maxTables     name inference is skipped for a connection with more tables than this in scope
     * @param maxCandidates candidates proposed per connection and run, at most
     * @param minConfidence candidates with a lower confidence (0..0.95) are not proposed
     */
    public record Inference(Integer maxTables, Integer maxCandidates, Double minConfidence) {
        public Inference {
            maxTables = clamp(maxTables, 2000, 1, 100_000);
            maxCandidates = clamp(maxCandidates, 2000, 0, 100_000);
            minConfidence = minConfidence == null ? 0.5 : Math.max(0, Math.min(0.95, minConfidence));
        }
    }

    static int clamp(Integer value, int fallback, int min, int max) {
        return value == null ? fallback : Math.max(min, Math.min(max, value));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
