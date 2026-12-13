package com.easybi.ai.dashboard;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.AiGateway.Meter;
import com.easybi.ai.ask.AskApi.AskRequest;
import com.easybi.ai.ask.AskApi.AskResponse;
import com.easybi.ai.ask.AskApi.SaveRequest;
import com.easybi.ai.ask.AskApi.SaveResponse;
import com.easybi.ai.ask.AskSaveService;
import com.easybi.ai.ask.AskService;
import com.easybi.ai.dashboard.DashboardAiApi.BuildRequest;
import com.easybi.ai.dashboard.DashboardAiApi.BuildView;
import com.easybi.ai.dashboard.DashboardAiApi.ChartSize;
import com.easybi.ai.dashboard.DashboardAiApi.ChartView;
import com.easybi.ai.dashboard.DashboardAiApi.PlannedChart;
import com.easybi.ai.dashboard.DashboardLayout.Placed;
import com.easybi.ai.provider.AiException;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardApi.DashboardRequest;
import com.easybi.dashboard.DashboardApi;
import com.easybi.dashboard.DashboardApi.Layout;
import com.easybi.dashboard.DashboardApi.Tile;
import com.easybi.dashboard.DashboardService;
import com.easybi.identity.AppUser;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportApi.VisualType;
import com.easybi.workspace.WorkspaceAccess;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Builds a reviewed dashboard plan in the background. Each chart is one Ask question, asked as the user who started
 * the build with the same retrieval, agent, security and repair rounds as the interactive Ask, and admitted through
 * the same per-user AI rate limit (a chart waits up to {@code rate-limit-wait-seconds} for it). Each answer is saved
 * with {@link AskSaveService} in the build's reuse scope ({@code build:<id>}). The charts share one dataset where
 * they can: the datasets earlier charts use are offered to Ask first (with their base table, for proposals), and a
 * proposal is merged into the build's dataset when it fits ({@code DatasetMerge}), so cross-filters reach every tile. Charts that fail, have no answer
 * or need a clarification are recorded with the reason; the dashboard is created with the charts that worked
 * ({@link DashboardLayout}). The token and time budget is checked before each chart. One build per user at a time;
 * it can be cancelled between charts, and a failed chart can be retried (it is added to the dashboard).
 */
@Service
public class DashboardBuildService {

    private static final Logger log = LoggerFactory.getLogger(DashboardBuildService.class);
    private static final Set<String> FATAL = Set.of("NOT_CONFIGURED", "PROVIDER_AUTH", "PROVIDER_REJECTED");
    static final long RATE_LIMIT_POLL_MILLIS = 2000;
    static final int MAX_NAME = 200;

    private final JdbcClient jdbc;
    private final AskService ask;
    private final AskSaveService saves;
    private final DashboardService dashboards;
    private final AiGateway ai;
    private final WorkspaceAccess access;
    private final AuditService audit;
    private final DashboardAiProperties settings;
    private final Executor executor;

    public DashboardBuildService(JdbcClient jdbc, AskService ask, AskSaveService saves, DashboardService dashboards,
                                 AiGateway ai, WorkspaceAccess access, AuditService audit,
                                 DashboardAiProperties settings,
                                 @Qualifier("applicationTaskExecutor") Executor executor) {
        this.jdbc = jdbc;
        this.ask = ask;
        this.saves = saves;
        this.dashboards = dashboards;
        this.ai = ai;
        this.access = access;
        this.audit = audit;
        this.settings = settings;
        this.executor = executor;
    }

    /** What a running build needs; {@code only} limits it to one chart (a retry). */
    record Job(long id, AppUser user, long workspaceId, String name, String description, String request,
               Integer only) {
    }

    /** Starts a build in the background. */
    public BuildView start(AppUser user, BuildRequest request) {
        Job job = prepare(user, request);
        executor.execute(() -> run(job));
        return get(user, job.id());
    }

    Job prepare(AppUser user, BuildRequest request) {
        ai.requireEnabled(Feature.ASK);
        if (request == null || request.workspaceId() == null) {
            throw bad("Choose the workspace to build the dashboard in");
        }
        DashboardPlanner.requireEditor(access, user, request.workspaceId());
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw bad("A dashboard needs a name of at most " + MAX_NAME + " characters");
        }
        String description = blankToNull(request.description());
        if (description != null && description.length() > 2000) {
            throw bad("The description is too long (max 2000 characters)");
        }
        List<PlannedChart> charts = request.charts() == null ? List.of() : request.charts();
        if (charts.isEmpty() || charts.size() > settings.maxCharts()) {
            throw bad("A dashboard plan needs between 1 and " + settings.maxCharts() + " charts");
        }
        for (PlannedChart c : charts) {
            if (c == null || c.question() == null || c.question().isBlank()
                    || c.question().trim().length() > AskService.MAX_QUESTION) {
                throw bad("Every chart needs a question of at most " + AskService.MAX_QUESTION + " characters");
            }
        }
        String text = blankToNull(request.request());
        long id;
        try {
            id = jdbc.sql("""
                            insert into ai_dashboard_build (workspace_id, user_id, triggered_by, status, name,
                                                            description, request, total, token_budget, max_seconds)
                            values (?, ?, ?, 'RUNNING', ?, ?, ?, ?, ?, ?) returning id""")
                    .params(request.workspaceId(), user.id(), user.username(), name, description,
                            text == null ? null : cap(text, 2000), charts.size(), settings.tokenBudget(),
                            settings.maxSeconds())
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "You are already building a dashboard; wait for it to "
                    + "finish or cancel it");
        }
        for (int i = 0; i < charts.size(); i++) {
            PlannedChart c = charts.get(i);
            jdbc.sql("""
                            insert into ai_dashboard_build_chart (build_id, ordinal, question, visual, size, status)
                            values (?, ?, ?, ?, ?, 'QUEUED')""")
                    .params(id, i + 1, c.question().trim(), (c.visual() == null ? VisualType.BAR : c.visual()).name(),
                            (c.size() == null ? ChartSize.MEDIUM : c.size()).name())
                    .update();
        }
        audit.record(user.username(), "AI_DASHBOARD_BUILD_STARTED", "AI_DASHBOARD_BUILD", id,
                Map.of("workspaceId", request.workspaceId(), "charts", charts.size(), "name", name));
        return new Job(id, user, request.workspaceId(), name, description, text, null);
    }

    /** Builds the charts in order, then creates (or, for a retry, extends) the dashboard. */
    void run(Job job) {
        Instant start = Instant.now();
        String stopReason = null;
        String error = null;
        try (Meter meter = AiGateway.meter()) {
            List<ChartView> charts = charts(job.id());
            for (ChartView chart : charts) {
                if (!"QUEUED".equals(chart.status()) || job.only() != null && chart.ordinal() != job.only()) {
                    continue;
                }
                if (cancelRequested(job.id())) {
                    stopReason = "CANCELLED";
                    finishQueued(job.id(), "CANCELLED", "Cancelled before it was built");
                    break;
                }
                if (settings.tokenBudget() > 0 && meter.tokens() >= settings.tokenBudget()) {
                    stopReason = "TOKEN_BUDGET";
                    finishQueued(job.id(), "SKIPPED", "Skipped: the build used its token budget ("
                            + settings.tokenBudget() + " tokens)");
                    break;
                }
                if (Duration.between(start, Instant.now()).toSeconds() >= settings.maxSeconds()) {
                    stopReason = "TIME_LIMIT";
                    finishQueued(job.id(), "SKIPPED", "Skipped: the build reached its time limit ("
                            + settings.maxSeconds() + " seconds)");
                    break;
                }
                try {
                    build(job, chart, meter);
                } catch (AiException e) {
                    stopReason = "PROVIDER_ERROR";
                    error = "Stopped: " + e.getMessage();
                    finishQueued(job.id(), "SKIPPED", error);
                    break;
                }
            }
            finish(job, stopReason, error);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(job, "Interrupted");
        } catch (RuntimeException e) {
            log.error("Dashboard build {} failed", job.id(), e);
            fail(job, "Unexpected error: " + e.getClass().getSimpleName());
        }
    }

    /** One chart: wait for the rate limit, ask, save. Provider configuration errors propagate (they end the build). */
    private void build(Job job, ChartView chart, Meter meter) throws InterruptedException {
        long started = System.currentTimeMillis();
        long tokensBefore = meter.tokens();
        jdbc.sql("update ai_dashboard_build_chart set status = 'RUNNING', reason = null where build_id = ? "
                + "and ordinal = ?").params(job.id(), chart.ordinal()).update();
        Result result;
        if (!admitted(job)) {
            result = Result.failed("The AI rate limit was reached; retry this chart in a minute");
        } else {
            result = ask(job, chart);
        }
        jdbc.sql("""
                        update ai_dashboard_build_chart set status = ?, reason = ?, title = ?, report_id = ?,
                               report_name = ?, dataset_id = ?, dataset_name = ?, dataset_outcome = ?,
                               tile_visual = ?, tokens = ?, millis = ?
                        where build_id = ? and ordinal = ?""")
                .params(result.status(), cap(result.reason(), 1000), cap(result.title(), 200), result.reportId(),
                        result.reportName(), result.datasetId(), result.datasetName(), result.datasetOutcome(),
                        result.visual() == null ? null : result.visual().name(), meter.tokens() - tokensBefore,
                        System.currentTimeMillis() - started, job.id(), chart.ordinal())
                .update();
        jdbc.sql("update ai_dashboard_build set processed = processed + 1, tokens_used = tokens_used + ?, "
                + "model_calls = ? where id = ?").params(meter.tokens() - tokensBefore, meter.calls(), job.id())
                .update();
    }

    /** Waits for the user's AI rate limit, polling, as long as the settings allow and the build is not cancelled. */
    private boolean admitted(Job job) throws InterruptedException {
        long deadline = System.currentTimeMillis() + settings.rateLimitWaitSeconds() * 1000L;
        while (!ai.tryAdmit(job.user(), Feature.ASK)) {
            if (System.currentTimeMillis() >= deadline || cancelRequested(job.id())) {
                return false;
            }
            Thread.sleep(RATE_LIMIT_POLL_MILLIS);
        }
        return true;
    }

    /** What happened to one chart. */
    record Result(String status, String reason, String title, Long reportId, String reportName, Long datasetId,
                  String datasetName, String datasetOutcome, VisualType visual) {
        static Result failed(String reason) {
            return new Result("FAILED", reason, null, null, null, null, null, null, null);
        }
    }

    private Result ask(Job job, ChartView chart) {
        AskResponse answer;
        try {
            answer = ask.askInBackground(job.user(), new AskRequest(job.workspaceId(), chart.question(), null, false),
                    null, true, sharedDatasets(job.id()));
        } catch (AiException e) {
            if (FATAL.contains(e.reason())) {
                throw e;
            }
            return Result.failed(e.getMessage());
        } catch (ApiException e) {
            return Result.failed(e.status() == HttpStatus.UNPROCESSABLE_ENTITY ? "No answer: " + e.getMessage()
                    : e.getMessage());
        }
        if (answer.clarification() != null) {
            return Result.failed("Needs a choice: " + answer.clarification().question() + " Ask it in Ask AI to "
                    + "choose, or reword the question to name the link you mean.");
        }
        if (answer.query() == null || answer.datasetId() == null && answer.proposedDataset() == null) {
            return Result.failed("No answer: " + (answer.explanation() == null ? "" : answer.explanation()));
        }
        VisualType visual = ChartVisuals.choose(chart.visual(),
                answer.visual() == null ? null : answer.visual().type(), answer.query());
        String title = blankToNull(answer.title()) == null ? chart.question() : answer.title().trim();
        title = cap(title, MAX_NAME - 10);
        try {
            SaveResponse saved = saves.save(job.user(), new SaveRequest(job.workspaceId(), answer.datasetId(),
                            answer.proposedDataset(), datasetName(job), null, title, null, ChartVisuals.spec(visual),
                            answer.query(), cap("Built by AI for the dashboard \"" + job.name() + "\"", 480)),
                    "build:" + job.id(), true, true);
            return new Result("DONE", null, title, saved.reportId(), saved.reportName(), saved.datasetId(),
                    saved.datasetName(), saved.dataset().name(), visual);
        } catch (ApiException e) {
            return Result.failed("The answer could not be saved: " + e.getMessage());
        }
    }

    /** The datasets the build's charts already use, in chart order: offered first to the next chart. */
    List<Long> sharedDatasets(long buildId) {
        return jdbc.sql("""
                        select dataset_id from ai_dashboard_build_chart
                        where build_id = ? and status = 'DONE' and dataset_id is not null
                        group by dataset_id order by min(ordinal)""")
                .param(buildId).query(Long.class).list();
    }

    /** A dataset the build creates is named after the dashboard, since its charts share it. */
    static String datasetName(Job job) {
        return cap(job.name(), MAX_NAME - 20) + " data";
    }

    /** Creates the dashboard from the charts that worked (or adds a retried chart to it) and records the outcome. */
    private void finish(Job job, String stopReason, String error) {
        List<ChartView> charts = charts(job.id());
        List<Placed> done = charts.stream().filter(c -> "DONE".equals(c.status()) && c.reportId() != null)
                .map(c -> new Placed(c.ordinal(), c.reportId(), c.tileVisual(), c.size())).toList();
        Long dashboardId = dashboardOf(job.id());
        String lastError = error;
        if (!done.isEmpty()) {
            try {
                if (dashboardId == null) {
                    dashboardId = create(job, done);
                } else if (job.only() != null) {
                    List<Placed> added = done.stream().filter(p -> p.ordinal() == job.only()).toList();
                    if (!added.isEmpty()) {
                        dashboardId = extend(job, dashboardId, added);
                    }
                }
            } catch (ApiException e) {
                lastError = "The dashboard could not be saved: " + e.getMessage();
                dashboardId = null;
            }
        }
        boolean all = charts.stream().allMatch(c -> "DONE".equals(c.status()));
        String status;
        if (dashboardId == null) {
            status = "CANCELLED".equals(stopReason) ? "CANCELLED" : "FAILED";
            if (lastError == null && !"CANCELLED".equals(stopReason)) {
                lastError = "No chart could be built";
            }
        } else if ("CANCELLED".equals(stopReason)) {
            status = "CANCELLED";
        } else {
            status = all ? "SUCCEEDED" : "PARTIAL";
        }
        jdbc.sql("""
                        update ai_dashboard_build set status = ?, dashboard_id = ?, stop_reason = ?, last_error = ?,
                               finished_at = now() where id = ?""")
                .params(status, dashboardId, stopReason, cap(lastError, 1000), job.id()).update();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("status", status);
        details.put("charts", charts.size());
        details.put("built", done.size());
        if (dashboardId != null) {
            details.put("dashboardId", dashboardId);
        }
        if (stopReason != null) {
            details.put("stopReason", stopReason);
        }
        if (job.only() != null) {
            details.put("retriedChart", job.only());
        }
        details.put("tokens", tokensUsed(job.id()));
        audit.record(job.user().username(), "AI_DASHBOARD_BUILD_FINISHED", "AI_DASHBOARD_BUILD", job.id(),
                "FAILED".equals(status) ? AuditService.Outcome.FAILURE : AuditService.Outcome.SUCCESS, details);
    }

    private long create(Job job, List<Placed> done) {
        String name = saves.freeName("bi_dashboard", job.workspaceId(), job.name());
        String note = job.request() == null ? "Built by AI" : cap("Built by AI from: " + job.request(), 480);
        return dashboards.create(job.user(), new DashboardRequest(job.workspaceId(), name, job.description(),
                Layout.ofTiles(DashboardLayout.layout(done)), List.of(), note));
    }

    /** Adds a retried chart below the dashboard's latest version (a new version). */
    private long extend(Job job, long dashboardId, List<Placed> added) {
        DashboardService.Visible current;
        try {
            current = dashboards.visible(job.user(), dashboardId, VersionChoice.LATEST);
        } catch (ApiException e) {
            return create(job, done(job.id()));
        }
        // A retried chart goes on the first page (a built dashboard has one; later pages are the author's own).
        Layout layout = current.version().layout();
        String pageId = layout.page(null).map(DashboardApi.Page::id).orElse(Layout.FIRST_PAGE_ID);
        List<Tile> tiles = new ArrayList<>(layout.page(pageId).map(DashboardApi.Page::tiles).orElse(List.of()));
        List<Tile> all = new ArrayList<>(layout.tiles());
        boolean shown = all.stream().anyMatch(t -> added.stream().anyMatch(p -> t.reportId() != null
                && t.reportId() == p.reportId()));
        if (!shown) {
            for (Placed p : added) {
                Tile tile = DashboardLayout.append(tiles, all, p);
                tiles.add(tile);
                all.add(tile);
            }
        }
        dashboards.save(job.user(), dashboardId, new DashboardRequest(job.workspaceId(), current.version().name(),
                current.version().description(), layout.pages().isEmpty() ? Layout.ofTiles(tiles)
                : layout.withPageTiles(pageId, tiles), current.version().filters(),
                "Added a chart built by AI"));
        return dashboardId;
    }

    private List<Placed> done(long buildId) {
        return charts(buildId).stream().filter(c -> "DONE".equals(c.status()) && c.reportId() != null)
                .map(c -> new Placed(c.ordinal(), c.reportId(), c.tileVisual(), c.size())).toList();
    }

    private void fail(Job job, String error) {
        finishQueued(job.id(), "FAILED", error);
        jdbc.sql("update ai_dashboard_build set status = 'FAILED', last_error = ?, finished_at = now() where id = ?")
                .params(error, job.id()).update();
        audit.record(job.user().username(), "AI_DASHBOARD_BUILD_FINISHED", "AI_DASHBOARD_BUILD", job.id(),
                AuditService.Outcome.FAILURE, Map.of("status", "FAILED", "error", error));
    }

    /** Marks the charts still queued or running with the status and reason. */
    private void finishQueued(long buildId, String status, String reason) {
        jdbc.sql("""
                        update ai_dashboard_build_chart set status = ?, reason = ?
                        where build_id = ? and status in ('QUEUED', 'RUNNING')""")
                .params(status, cap(reason, 1000), buildId).update();
    }

    // ---- cancel and retry -------------------------------------------------------------------------------------

    public BuildView cancel(AppUser user, long buildId) {
        BuildView build = get(user, buildId);
        if (!"RUNNING".equals(build.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "This build is not running");
        }
        jdbc.sql("update ai_dashboard_build set cancel_requested = true where id = ?").param(buildId).update();
        audit.record(user.username(), "AI_DASHBOARD_BUILD_CANCELLED", "AI_DASHBOARD_BUILD", buildId, Map.of());
        return get(user, buildId);
    }

    /** Builds one chart that failed, was skipped or cancelled again, and adds it to the dashboard. */
    public BuildView retry(AppUser user, long buildId, int ordinal) {
        Job job = prepareRetry(user, buildId, ordinal);
        executor.execute(() -> run(job));
        return get(user, buildId);
    }

    Job prepareRetry(AppUser user, long buildId, int ordinal) {
        ai.requireEnabled(Feature.ASK);
        BuildView build = get(user, buildId);
        DashboardPlanner.requireEditor(access, user, build.workspaceId());
        if ("RUNNING".equals(build.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "This build is still running");
        }
        ChartView chart = build.charts().stream().filter(c -> c.ordinal() == ordinal).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Chart not found"));
        if ("DONE".equals(chart.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "This chart is already on the dashboard");
        }
        try {
            jdbc.sql("""
                            update ai_dashboard_build set status = 'RUNNING', cancel_requested = false,
                                   stop_reason = null, last_error = null, finished_at = null where id = ?""")
                    .param(buildId).update();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "You are already building a dashboard; wait for it to "
                    + "finish or cancel it");
        }
        jdbc.sql("""
                        update ai_dashboard_build_chart set status = 'QUEUED', reason = null
                        where build_id = ? and ordinal = ?""").params(buildId, ordinal).update();
        jdbc.sql("update ai_dashboard_build set processed = processed - 1 where id = ? and processed > 0")
                .param(buildId).update();
        audit.record(user.username(), "AI_DASHBOARD_BUILD_RETRY", "AI_DASHBOARD_BUILD", buildId,
                Map.of("chart", ordinal));
        String request = jdbc.sql("select request from ai_dashboard_build where id = ?").param(buildId)
                .query(String.class).optional().orElse(null);
        return new Job(buildId, user, build.workspaceId(), build.name(), build.description(), request, ordinal);
    }

    // ---- reading ----------------------------------------------------------------------------------------------

    /** A build of the caller's (others get 404). */
    public BuildView get(AppUser user, long buildId) {
        return jdbc.sql(SELECT + " where id = ? and user_id = ?").params(buildId, user.id())
                .query((rs, i) -> map(rs, charts(buildId))).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Dashboard build not found"));
    }

    /**
     * The caller's builds, running ones first, then the newest; at most {@code limit} (1..50). Summaries only:
     * {@code charts} is empty (open a build for its charts). Lets the app find a build again after leaving its page.
     */
    public List<BuildView> list(AppUser user, int limit) {
        int n = Math.clamp(limit, 1, 50);
        return jdbc.sql(SELECT + " where user_id = ? order by (status = 'RUNNING') desc, started_at desc, id desc limit ?")
                .params(user.id(), n)
                .query((rs, i) -> map(rs, List.of())).list();
    }

    private List<ChartView> charts(long buildId) {
        return jdbc.sql("""
                        select ordinal, question, visual, size, status, reason, title, report_id, report_name,
                               dataset_id, dataset_name, dataset_outcome, tile_visual, tokens, millis
                        from ai_dashboard_build_chart where build_id = ? order by ordinal""")
                .param(buildId)
                .query((rs, i) -> new ChartView(rs.getInt("ordinal"), rs.getString("question"),
                        VisualType.valueOf(rs.getString("visual")), ChartSize.valueOf(rs.getString("size")),
                        rs.getString("status"), rs.getString("reason"), rs.getString("title"),
                        rs.getObject("report_id", Long.class), rs.getString("report_name"),
                        rs.getObject("dataset_id", Long.class), rs.getString("dataset_name"),
                        rs.getString("dataset_outcome"),
                        rs.getString("tile_visual") == null ? null : VisualType.valueOf(rs.getString("tile_visual")),
                        rs.getObject("tokens", Long.class), rs.getObject("millis", Long.class)))
                .list();
    }

    private Long dashboardOf(long buildId) {
        List<Long> ids = jdbc.sql("select dashboard_id from ai_dashboard_build where id = ?").param(buildId)
                .query((rs, i) -> rs.getObject(1, Long.class)).list();
        return ids.isEmpty() ? null : ids.getFirst();
    }

    private long tokensUsed(long buildId) {
        return jdbc.sql("select tokens_used from ai_dashboard_build where id = ?").param(buildId)
                .query(Long.class).single();
    }

    private boolean cancelRequested(long buildId) {
        return jdbc.sql("select cancel_requested from ai_dashboard_build where id = ?").param(buildId)
                .query(Boolean.class).single();
    }

    private static final String SELECT = """
            select id, workspace_id, status, name, description, dashboard_id, total, processed, tokens_used,
                   token_budget, max_seconds, stop_reason, triggered_by, started_at, finished_at, last_error
            from ai_dashboard_build""";

    private static BuildView map(ResultSet rs, List<ChartView> charts) throws SQLException {
        return new BuildView(rs.getLong("id"), rs.getLong("workspace_id"), rs.getString("status"),
                rs.getString("name"), rs.getString("description"), rs.getObject("dashboard_id", Long.class),
                rs.getInt("total"), rs.getInt("processed"), rs.getLong("tokens_used"), rs.getLong("token_budget"),
                rs.getInt("max_seconds"), rs.getString("stop_reason"), rs.getString("triggered_by"),
                rs.getObject("started_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class),
                rs.getString("last_error"), charts);
    }

    /** A restart stops running builds; they are marked failed. */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedBuilds() {
        jdbc.sql("""
                        update ai_dashboard_build_chart set status = 'FAILED', reason = 'Interrupted by restart'
                        where status in ('QUEUED', 'RUNNING')
                          and build_id in (select id from ai_dashboard_build where status = 'RUNNING')""").update();
        int count = jdbc.sql("""
                        update ai_dashboard_build set status = 'FAILED', finished_at = now(),
                               last_error = 'Interrupted by restart' where status = 'RUNNING'""").update();
        if (count > 0) {
            log.warn("Marked {} interrupted dashboard build(s) as failed", count);
        }
    }

    private static String cap(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
