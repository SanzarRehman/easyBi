package com.easybi.query;

import com.easybi.access.AccessPlanner;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.DataPreviewService;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.query.QueryCompiler.Compiled;
import com.easybi.query.QueryHistoryService.Execution;
import com.easybi.query.QueryHistoryService.Status;
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs report queries: loads the dataset, plans the caller's access to each of its tables, compiles, executes on
 * the read-only source pool, and records every execution in the audit trail and query history (never with filter
 * or row-policy values).
 */
@Service
public class QueryService {

    private static final Logger log = LoggerFactory.getLogger(QueryService.class);
    static final int MAX_DISTINCT_VALUES = 200;

    /** Where a query comes from, for history and audit. */
    public record Origin(Long reportId, Long dashboardId) {
        public static final Origin AD_HOC = new Origin(null, null);
    }

    /**
     * Access plans already made for this user within one request (a dashboard runs many tiles over the same
     * tables). Never shared between users or requests.
     */
    public static final class PlanCache {
        private final long userId;
        private final Map<Long, TableAccessPlan> plans = new ConcurrentHashMap<>();

        public PlanCache(AppUser user) {
            this.userId = user.id();
        }
    }

    public record DistinctValues(String field, List<Object> values, boolean truncated, boolean masked) {
    }

    /** A definition checked for the caller: the columns it gives, without running it. */
    public record QueryCheck(Long datasetId, List<QueryCompiler.ResultColumn> columns, List<String> warnings,
                             QueryCompiler.AppliedSecurity appliedSecurity) {
    }

    /** The SQL a definition compiles to for the caller, with its parameters (developers and administrators). */
    public record Explanation(Long datasetId, String dialect, String sql, Map<String, Object> params,
                              List<QueryCompiler.ResultColumn> columns, List<String> warnings,
                              QueryCompiler.AppliedSecurity appliedSecurity) {
    }

    /** Platform roles that may see compiled SQL and its parameters. */
    static final java.util.Set<Role> EXPLAIN_ROLES = java.util.EnumSet.of(Role.PLATFORM_ADMIN, Role.DATA_ADMIN,
            Role.BI_DEVELOPER);

    private final DatasetService datasets;
    private final AccessPlanner planner;
    private final SourceRegistry sources;
    private final AuditService audit;
    private final QueryHistoryService history;
    private final JsonMapper json;
    private final Clock clock;

    public QueryService(DatasetService datasets, AccessPlanner planner, SourceRegistry sources, AuditService audit,
                        QueryHistoryService history, JsonMapper json) {
        this.datasets = datasets;
        this.planner = planner;
        this.sources = sources;
        this.audit = audit;
        this.history = history;
        this.json = json;
        this.clock = Clock.systemDefaultZone();
    }

    /** An ad-hoc query: the caller must be able to read the dataset (viewers: published datasets only). */
    public QueryResult run(AppUser user, QueryDefinition definition) {
        Dataset dataset = readableDataset(user, definition);
        return execute(user, dataset, definition, Origin.AD_HOC, new PlanCache(user));
    }

    /**
     * Checks a definition for the caller (fields, formulas, modifiers, their column policies) and returns the
     * result columns without running it. Errors are the same as {@link #run}'s, with codes and paths.
     */
    public QueryCheck check(AppUser user, QueryDefinition definition) {
        Dataset dataset = readableDataset(user, definition);
        Compiled compiled = compileFor(user, dataset, definition);
        return new QueryCheck(dataset.id(), compiled.columns(), compiled.warnings(), compiled.security());
    }

    /** The compiled SQL and parameters of a definition for the caller, for debugging; nothing is run. */
    public Explanation explain(AppUser user, QueryDefinition definition) {
        if (EXPLAIN_ROLES.stream().noneMatch(user::hasRole)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Only developers and administrators can see compiled SQL");
        }
        Dataset dataset = readableDataset(user, definition);
        SourceHandle source = sources.forDataset(dataset);
        Compiled compiled = compileFor(user, dataset, definition);
        audit.record(user.username(), "QUERY_EXPLAINED", "DATASET", dataset.id(), AuditService.Outcome.SUCCESS,
                Map.of("dataset", dataset.name(), "definitionHash", hash(definition.withDatasetId(dataset.id()))));
        return new Explanation(dataset.id(), source.dialect().name(), compiled.sql(), compiled.params(),
                compiled.columns(), compiled.warnings(), compiled.security());
    }

    private Dataset readableDataset(AppUser user, QueryDefinition definition) {
        if (definition == null || definition.datasetId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the dataset to query (datasetId)");
        }
        return datasets.readable(user, definition.datasetId()).dataset();
    }

    private Compiled compileFor(AppUser user, Dataset dataset, QueryDefinition definition) {
        return QueryCompiler.compile(dataset, plans(user, dataset, new PlanCache(user)),
                definition.withDatasetId(dataset.id()), LocalDate.now(clock), sources.forDataset(dataset).dialect());
    }

    /** Values of one field for filter dropdowns, with the caller's security applied, optionally by prefix. */
    public DistinctValues distinctValues(AppUser user, long datasetId, String field, String prefix, int limit) {
        if (prefix != null && prefix.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Search text is too long");
        }
        Dataset dataset = datasets.readableForFilterValues(user, datasetId);
        List<QueryDefinition.Filter> filters = new ArrayList<>();
        filters.add(new QueryDefinition.Filter(field, QueryDefinition.Operator.IS_NOT_NULL, List.of()));
        if (prefix != null && !prefix.isEmpty()) {
            filters.add(new QueryDefinition.Filter(field, QueryDefinition.Operator.STARTS_WITH, List.of(prefix)));
        }
        QueryDefinition definition = new QueryDefinition(datasetId, List.of(new QueryDefinition.Dimension(field, null)),
                List.of(), filters, List.of(), Math.clamp(limit, 1, MAX_DISTINCT_VALUES));
        QueryResult result = execute(user, dataset, definition, Origin.AD_HOC, new PlanCache(user));
        List<Object> values = result.rows().stream().map(List::getFirst).toList();
        return new DistinctValues(field, values, result.truncated(), result.columns().getFirst().masked());
    }

    /**
     * Runs a definition against a dataset the caller has already been allowed to use (directly, or through a report
     * they may read). Row and column security still apply in full.
     */
    public QueryResult execute(AppUser user, Dataset dataset, QueryDefinition definition, Origin origin,
                               PlanCache cache) {
        return execute(user, dataset, definition, origin, cache, QueryCompiler.MAX_LIMIT);
    }

    /** As {@link #execute(AppUser, Dataset, QueryDefinition, Origin, PlanCache)}, allowing up to {@code maxLimit} rows. */
    public QueryResult execute(AppUser user, Dataset dataset, QueryDefinition definition, Origin origin,
                               PlanCache cache, int maxLimit) {
        QueryDefinition q = definition.withDatasetId(dataset.id());
        String hash = hash(q);
        Instant start = Instant.now();
        Compiled compiled;
        SourceHandle source;
        List<Subtotals.Plan> totalPlans;
        try {
            source = sources.forDataset(dataset);
            compiled = QueryCompiler.compile(dataset, plans(user, dataset, cache), q, LocalDate.now(clock),
                    source.dialect(), maxLimit);
            totalPlans = Subtotals.plan(q, compiled.columns());
        } catch (ApiException e) {
            boolean denied = e.status() == HttpStatus.FORBIDDEN;
            finish(user, dataset, origin, hash, denied ? Status.DENIED : Status.FAILED, null, start, e.getMessage());
            throw e;
        }
        List<List<Object>> rows;
        if (compiled.sql() == null) {
            rows = List.of();
        } else {
            try {
                rows = source.jdbc().sql(compiled.sql()).params(compiled.params())
                        .withMaxRows(compiled.limit() + 1).query((rs, i) -> row(rs)).list();
            } catch (DataAccessException e) {
                ApiException error = translate(e, dataset);
                finish(user, dataset, origin, hash, Status.FAILED, null, start, error.getMessage());
                throw error;
            }
        }
        boolean truncated = rows.size() > compiled.limit();
        if (truncated) {
            rows = rows.subList(0, compiled.limit());
        }
        long millis = finish(user, dataset, origin, hash, compiled.sql() == null ? Status.NO_ROWS : Status.SUCCESS,
                rows.size(), start, null);
        boolean showSql = user.hasRole(Role.PLATFORM_ADMIN) || user.hasRole(Role.DATA_ADMIN);
        QueryResult result = new QueryResult(dataset.id(), compiled.columns(), List.copyOf(rows), rows.size(),
                truncated, compiled.warnings(), compiled.security(), showSql ? compiled.sql() : null, millis,
                OffsetDateTime.now(clock));
        return q.totals() == null || q.totals().groupings().isEmpty() ? result
                : withTotals(user, dataset, q, totalPlans, result, compiled.sql() == null, origin, cache);
    }

    /**
     * Adds the totals the definition asks for: each grouping is the same query at a coarser level, run through
     * {@link #execute} (so it has the same filters, row and column security, history and audit). A grouping that
     * fails leaves a warning instead of failing the rows.
     */
    private QueryResult withTotals(AppUser user, Dataset dataset, QueryDefinition q, List<Subtotals.Plan> plans,
                                   QueryResult main, boolean noRows, Origin origin, PlanCache cache) {
        List<String> warnings = new ArrayList<>(main.warnings());
        List<QueryResult.TotalRows> totals = new ArrayList<>();
        for (Subtotals.Plan plan : plans) {
            if (noRows || plan.empty()) {
                totals.add(new QueryResult.TotalRows(plan.groupedBy(), List.of(), false));
            } else if (plan.usesRows()) {
                totals.add(new QueryResult.TotalRows(plan.groupedBy(), main.rows(), main.truncated()));
            } else {
                try {
                    QueryResult r = execute(user, dataset, plan.query(), origin, cache);
                    List<List<Object>> rows = r.rows().stream().map(row -> Subtotals.layout(row, plan.columnMap()))
                            .toList();
                    totals.add(new QueryResult.TotalRows(plan.groupedBy(), rows, r.truncated()));
                } catch (ApiException e) {
                    warnings.add("Totals by " + (plan.groupedBy().isEmpty() ? "everything"
                            : String.join(", ", plan.groupedBy())) + " could not be computed: " + e.getMessage());
                }
            }
        }
        String note = Subtotals.warning(q);
        if (note != null && !plans.isEmpty()) {
            warnings.add(note);
        }
        return main.withWarnings(List.copyOf(warnings)).withTotals(List.copyOf(totals));
    }

    /**
     * Runs a definition over a dataset that is not saved (id 0: an AI proposal), with the caller's row and column
     * security in full, read-only, at most {@code maxRows} rows. Not written to the query history (there is no
     * dataset to file it under); audited as {@code auditAction} with the proposal's name.
     */
    public QueryResult preview(AppUser user, Dataset unsaved, QueryDefinition definition, int maxRows,
                               String auditAction) {
        if (unsaved.id() > 0) {
            throw new IllegalArgumentException("preview is for unsaved datasets; run saved ones with execute");
        }
        Instant start = Instant.now();
        SourceHandle source = sources.forDataset(unsaved);
        Compiled compiled = QueryCompiler.compile(unsaved, plans(user, unsaved, new PlanCache(user)), definition,
                LocalDate.now(clock), source.dialect());
        int limit = Math.clamp(Math.min(maxRows, compiled.limit()), 1, compiled.limit());
        List<List<Object>> rows;
        if (compiled.sql() == null) {
            rows = List.of();
        } else {
            try {
                rows = source.jdbc().sql(compiled.sql()).params(compiled.params()).withMaxRows(limit + 1)
                        .query((rs, i) -> row(rs)).list();
            } catch (DataAccessException e) {
                throw translate(e, unsaved);
            }
        }
        boolean truncated = rows.size() > limit;
        if (truncated) {
            rows = rows.subList(0, limit);
        }
        long millis = Duration.between(start, Instant.now()).toMillis();
        audit.record(user.username(), auditAction, "DATASET_PROPOSAL", unsaved.name(),
                Map.of("rows", rows.size(), "tables", unsaved.tables().size(), "millis", millis));
        return new QueryResult(null, compiled.columns(), List.copyOf(rows), rows.size(), truncated,
                compiled.warnings(), compiled.security(), null, millis, OffsetDateTime.now(clock));
    }

    /**
     * Checks that a definition fits a dataset (fields, aggregations, operators, values) without anyone's security
     * plan, for saving reports. Whether a given user may run it is decided at run time.
     */
    public void validate(Dataset dataset, QueryDefinition definition) {
        resultColumns(dataset, definition);
    }

    /** The result columns a definition gives over a dataset, checked as in {@link #validate}. */
    public List<QueryCompiler.ResultColumn> resultColumns(Dataset dataset, QueryDefinition definition) {
        if (definition == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A report needs a query");
        }
        List<QueryCompiler.ResultColumn> columns = QueryCompiler.compile(dataset, QueryCompiler.openPlans(dataset),
                definition.withDatasetId(dataset.id()), LocalDate.now(clock)).columns();
        Subtotals.plan(definition, columns);
        return columns;
    }

    private Map<String, TableAccessPlan> plans(AppUser user, Dataset dataset, PlanCache cache) {
        if (cache.userId != user.id()) {
            throw new IllegalArgumentException("Access plans cannot be shared between users");
        }
        Map<String, TableAccessPlan> plans = new HashMap<>();
        for (DatasetTable table : dataset.tables()) {
            if (table.active()) {
                plans.put(table.alias(), cache.plans.computeIfAbsent(table.tableId(), id -> planner.plan(user, id)));
            }
        }
        return plans;
    }

    private long finish(AppUser user, Dataset dataset, Origin origin, String hash, Status status, Integer rows,
                        Instant start, String error) {
        long millis = Duration.between(start, Instant.now()).toMillis();
        history.record(new Execution(user, dataset.id(), origin.reportId(), origin.dashboardId(), hash, status, rows,
                millis, error));
        Map<String, Object> details = new HashMap<>();
        details.put("dataset", dataset.name());
        details.put("status", status.name());
        details.put("millis", millis);
        details.put("definitionHash", hash);
        if (rows != null) {
            details.put("rows", rows);
        }
        if (origin.reportId() != null) {
            details.put("reportId", origin.reportId());
        }
        if (origin.dashboardId() != null) {
            details.put("dashboardId", origin.dashboardId());
        }
        if (error != null) {
            details.put("error", error);
        }
        AuditService.Outcome outcome = switch (status) {
            case SUCCESS, NO_ROWS -> AuditService.Outcome.SUCCESS;
            case DENIED -> AuditService.Outcome.DENIED;
            case FAILED -> AuditService.Outcome.FAILURE;
        };
        audit.record(user.username(), "QUERY_EXECUTED", "DATASET", dataset.id(), outcome, details);
        return millis;
    }

    private static ApiException translate(DataAccessException e, Dataset dataset) {
        String state = e.getMostSpecificCause() instanceof SQLException sql ? sql.getSQLState() : null;
        log.warn("Query on dataset {} failed ({}): {}", dataset.id(), state, e.getMostSpecificCause().getMessage());
        if (state != null && (state.startsWith("22") || "42883".equals(state) || "42804".equals(state))) {
            return new ApiException(HttpStatus.BAD_REQUEST,
                    "A filter or row-policy value does not match the type of its field");
        }
        if ("57014".equals(state) || e instanceof org.springframework.dao.QueryTimeoutException) {
            return new ApiException(HttpStatus.GATEWAY_TIMEOUT, "The source database took too long to answer");
        }
        if ("42P01".equals(state) || "42703".equals(state) || "42S02".equals(state) || "42S22".equals(state)
                || "S0002".equals(state)) {
            return new ApiException(HttpStatus.CONFLICT, "The source no longer matches the dataset definition. "
                    + "Re-scan the catalog and update the dataset.");
        }
        if (e instanceof DataAccessResourceFailureException) {
            return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The source database is busy or unreachable; "
                    + "try again shortly");
        }
        return new ApiException(HttpStatus.BAD_GATEWAY, "The source database could not run the query");
    }

    private static List<Object> row(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        List<Object> row = new ArrayList<>(meta.getColumnCount());
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            row.add(DataPreviewService.value(rs, i, meta.getColumnType(i)));
        }
        return row;
    }

    private String hash(QueryDefinition definition) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(definition).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
