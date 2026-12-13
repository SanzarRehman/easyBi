package com.easybi.query;

import com.easybi.query.QueryCompiler.AppliedSecurity;
import com.easybi.query.QueryCompiler.ResultColumn;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * The answer to a {@link QueryDefinition}: one entry in {@code columns} per dimension then measure, rows as arrays
 * in the same order. Numbers and booleans are JSON numbers and booleans; dates, timestamps and text are strings.
 * {@code truncated} says more rows existed than the limit. {@code sql} is only filled for platform and data
 * administrators. {@code totals} is set only when the definition asked for {@link QueryDefinition.Totals}.
 */
public record QueryResult(Long datasetId, List<ResultColumn> columns, List<List<Object>> rows, int rowCount,
                          boolean truncated, List<String> warnings, AppliedSecurity appliedSecurity, String sql,
                          long elapsedMillis, OffsetDateTime executedAt, List<TotalRows> totals) {

    public QueryResult(Long datasetId, List<ResultColumn> columns, List<List<Object>> rows, int rowCount,
                       boolean truncated, List<String> warnings, AppliedSecurity appliedSecurity, String sql,
                       long elapsedMillis, OffsetDateTime executedAt) {
        this(datasetId, columns, rows, rowCount, truncated, warnings, appliedSecurity, sql, elapsedMillis, executedAt,
                null);
    }

    /**
     * The measures aggregated by {@code groupedBy} only (result column names of dimensions; empty for the grand
     * total). Rows have the main result's layout: one cell per column of {@code columns}, with null for the
     * dimensions not grouped by and for measures that have no value at that level (a rank, or a period comparison
     * whose dimension is folded away).
     */
    public record TotalRows(List<String> groupedBy, List<List<Object>> rows, boolean truncated) {
    }

    /** The same result with other warnings. */
    public QueryResult withWarnings(List<String> newWarnings) {
        return new QueryResult(datasetId, columns, rows, rowCount, truncated, newWarnings, appliedSecurity, sql,
                elapsedMillis, executedAt, totals);
    }

    /** The same result with totals. */
    public QueryResult withTotals(List<TotalRows> newTotals) {
        return new QueryResult(datasetId, columns, rows, rowCount, truncated, warnings, appliedSecurity, sql,
                elapsedMillis, executedAt, newTotals);
    }
}
