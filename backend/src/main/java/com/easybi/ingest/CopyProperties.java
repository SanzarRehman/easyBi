package com.easybi.ingest;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Import mode for live databases ({@code easybi.connectors.copy.*}): {@code defaultRowLimit} rows per copied table
 * unless the request says otherwise, at most {@code maxRowLimit} (and never more than
 * {@code easybi.connectors.imports.max-rows}); all copies together at most {@code maxTotalMb} in the managed store;
 * the source is read {@code fetchSize} rows at a time, each read limited to {@code statementTimeoutSeconds}.
 */
@ConfigurationProperties("easybi.connectors.copy")
public record CopyProperties(Long defaultRowLimit, Long maxRowLimit, Long maxTotalMb, Integer fetchSize,
                             Integer statementTimeoutSeconds) {

    public CopyProperties {
        maxRowLimit = maxRowLimit == null ? 1_000_000L : Math.max(1, maxRowLimit);
        defaultRowLimit = defaultRowLimit == null ? Math.min(100_000L, maxRowLimit)
                : Math.clamp(defaultRowLimit, 1, maxRowLimit);
        maxTotalMb = maxTotalMb == null ? 1024L : Math.max(1, maxTotalMb);
        fetchSize = fetchSize == null ? 1000 : Math.clamp(fetchSize, 10, 100_000);
        statementTimeoutSeconds = statementTimeoutSeconds == null ? 600
                : Math.clamp(statementTimeoutSeconds, 1, 86_400);
    }

    public long maxTotalBytes() {
        return maxTotalMb * 1024 * 1024;
    }
}
