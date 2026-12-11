package com.easybi.profile;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Column profiling limits ({@code easybi.profile.*}). Profiling reads a bounded sample of each table through the
 * connection's read-only pool.
 *
 * @param sampleRows              rows read per table, at most
 * @param statementTimeoutSeconds timeout of each profiling statement
 * @param maxColumns              columns profiled per table (the rest are skipped)
 * @param topValues               values listed per low-cardinality text column
 * @param lowCardinalityMax       a text column with at most this many distinct sampled values gets top values
 * @param maxValueLength          characters kept of a min, max or top value
 * @param maxTablesPerJob         tables one job profiles, at most
 */
@ConfigurationProperties("easybi.profile")
public record ProfileProperties(Integer sampleRows, Integer statementTimeoutSeconds, Integer maxColumns,
                                Integer topValues, Integer lowCardinalityMax, Integer maxValueLength,
                                Integer maxTablesPerJob) {

    public ProfileProperties {
        sampleRows = clamp(sampleRows, 10_000, 10, 1_000_000);
        statementTimeoutSeconds = clamp(statementTimeoutSeconds, 30, 1, 600);
        maxColumns = clamp(maxColumns, 60, 1, 1000);
        topValues = clamp(topValues, 10, 1, 100);
        lowCardinalityMax = clamp(lowCardinalityMax, 50, 1, 1000);
        maxValueLength = clamp(maxValueLength, 100, 10, 199);
        maxTablesPerJob = clamp(maxTablesPerJob, 200, 1, 10_000);
    }

    private static int clamp(Integer value, int fallback, int min, int max) {
        return value == null ? fallback : Math.max(min, Math.min(max, value));
    }
}
