package com.easybi.access;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.SecuredQueryBuilder.SecuredQuery;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * A governed look at a table's rows (DS-03): the user's access plan applied, read-only, row-capped, audited.
 * This is the first data path in EasyBi; reports and dashboards will reuse the same plan and query builder.
 */
@Service
public class DataPreviewService {

    static final int MAX_ROWS = 200;
    private static final int MAX_TEXT = 1000;
    private static final Logger log = LoggerFactory.getLogger(DataPreviewService.class);

    public record PreviewColumn(String name, String dataType, boolean masked) {
    }

    public record AppliedFilter(String column, String attribute, int allowedValues) {
    }

    public record Preview(long tableId, String schema, String table, List<PreviewColumn> columns,
                          List<String> hiddenColumns, List<AppliedFilter> rowFilters, boolean noRows,
                          String noRowsReason, List<List<Object>> rows, int rowLimit, long elapsedMillis) {
    }

    private final AccessPlanner planner;
    private final SourceRegistry sources;
    private final AuditService audit;

    public DataPreviewService(AccessPlanner planner, SourceRegistry sources, AuditService audit) {
        this.planner = planner;
        this.sources = sources;
        this.audit = audit;
    }

    public Preview preview(AppUser user, long tableId, int requestedRows) {
        int limit = Math.clamp(requestedRows, 1, MAX_ROWS);
        TableAccessPlan plan = planner.plan(user, tableId);
        List<AppliedFilter> filters = plan.rowFilters().stream()
                .map(f -> new AppliedFilter(f.column(), f.attribute(), f.values().size())).toList();
        List<PreviewColumn> columns = plan.columns().stream()
                .map((PlannedColumn c) -> new PreviewColumn(c.name(), c.dataType(), c.masked())).toList();

        Instant start = Instant.now();
        List<List<Object>> rows = plan.noRows() ? List.of() : run(sources.forTable(tableId), plan, limit);
        long elapsed = Duration.between(start, Instant.now()).toMillis();

        audit.record(user.username(), "DATA_PREVIEW", "TABLE", tableId, Map.of(
                "table", plan.schema() + "." + plan.table(), "rows", rows.size(), "rowFilters", filters.size(),
                "maskedColumns", columns.stream().filter(PreviewColumn::masked).count(),
                "hiddenColumns", plan.hiddenColumns().size(), "millis", elapsed));
        return new Preview(tableId, plan.schema(), plan.table(), columns, plan.hiddenColumns(), filters,
                plan.noRows(), plan.noRowsReason(), rows, limit, elapsed);
    }

    private List<List<Object>> run(SourceHandle source, TableAccessPlan plan, int limit) {
        SecuredQuery query = SecuredQueryBuilder.selectRows(plan, limit, source.dialect());
        try {
            return source.jdbc().sql(query.sql()).params(query.params()).withMaxRows(limit)
                    .query((rs, i) -> row(rs)).list();
        } catch (DataAccessException e) {
            log.warn("Preview of {}.{} failed: {}", plan.schema(), plan.table(), e.getMostSpecificCause().getMessage());
            String state = e.getMostSpecificCause() instanceof SQLException sql ? sql.getSQLState() : null;
            if (state != null && state.startsWith("22")) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "A row policy value does not match the type of the column it restricts. Check the policy.");
            }
            if ("57014".equals(state) || e instanceof org.springframework.dao.QueryTimeoutException) {
                throw new ApiException(HttpStatus.GATEWAY_TIMEOUT, "The source database took too long to answer");
            }
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The source database could not run the preview");
        }
    }

    private static List<Object> row(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        List<Object> row = new ArrayList<>(meta.getColumnCount());
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            row.add(value(rs, i, meta.getColumnType(i)));
        }
        return row;
    }

    /** JSON-friendly cell values: numbers and booleans as they are, everything else as (capped) text. */
    public static Object value(ResultSet rs, int index, int sqlType) throws SQLException {
        Object raw = rs.getObject(index);
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number || raw instanceof Boolean) {
            return raw;
        }
        if (raw instanceof byte[] || sqlType == Types.BINARY || sqlType == Types.VARBINARY) {
            return "(binary data)";
        }
        String text = raw instanceof java.sql.Array array ? java.util.Arrays.toString((Object[]) array.getArray())
                : rs.getString(index);
        return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) + "…" : text;
    }
}
