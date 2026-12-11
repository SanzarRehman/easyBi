package com.easybi.source;

import com.easybi.common.ApiException;
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Status of the bootstrap source (the one configured by {@code easybi.source.*}) for administrators (SRC-04,
 * SRC-11). Kept for compatibility; {@code /api/connections} covers every source. Never returns credentials.
 */
@RestController
@RequestMapping("/api/source")
@PreAuthorize("hasAnyRole('PLATFORM_ADMIN', 'DATA_ADMIN')")
public class SourceController {

    private static final Logger log = LoggerFactory.getLogger(SourceController.class);

    private final SourceRegistry sources;

    public SourceController(SourceRegistry sources) {
        this.sources = sources;
    }

    public record SourceHealth(String sourceId, boolean reachable, boolean readOnly, String version,
                               long responseMillis, String error) {
    }

    public record SourceView(SourceHealth health, List<String> includeSchemas, List<String> excludeSchemas,
                             int maxPoolSize, int statementTimeoutSeconds) {
    }

    @GetMapping
    public SourceView status() {
        String key = sources.bootstrapKey().orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                "No source is configured on the server; see /api/connections"));
        SourceProperties p = sources.bootstrapProperties();
        return new SourceView(checkHealth(key), p.includeSchemas(), p.excludeSchemas(), p.maxPoolSize(),
                p.statementTimeoutSeconds());
    }

    /** Connection health check (SRC-04). Never throws; reports the failure instead. */
    SourceHealth checkHealth(String key) {
        Instant start = Instant.now();
        try {
            SourceHandle source = sources.forKey(key);
            String version = source.jdbc().sql("select version()").query(String.class).single();
            boolean readOnly = "on".equals(source.jdbc().sql("show transaction_read_only").query(String.class)
                    .single());
            return new SourceHealth(key, true, readOnly, version, Duration.between(start, Instant.now()).toMillis(),
                    null);
        } catch (RuntimeException e) {
            log.warn("Source database health check failed: {}", e.getMessage());
            return new SourceHealth(key, false, false, null, Duration.between(start, Instant.now()).toMillis(),
                    "Source database is not reachable");
        }
    }
}
