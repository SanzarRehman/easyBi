package com.easybi.query;

import com.easybi.query.QueryCompiler.AppliedSecurity;
import com.easybi.query.QueryCompiler.ResultColumn;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * The answer to a {@link QueryDefinition}: one entry in {@code columns} per dimension then measure, rows as arrays
 * in the same order. Numbers and booleans are JSON numbers and booleans; dates, timestamps and text are strings.
 * {@code truncated} says more rows existed than the limit. {@code sql} is only filled for platform and data
 * administrators.
 */
public record QueryResult(Long datasetId, List<ResultColumn> columns, List<List<Object>> rows, int rowCount,
                          boolean truncated, List<String> warnings, AppliedSecurity appliedSecurity, String sql,
                          long elapsedMillis, OffsetDateTime executedAt) {
}
