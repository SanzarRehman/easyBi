package com.easybi.ai.dashboard;

import com.easybi.report.ReportApi.VisualType;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of "build a dashboard from one request" (plan, review, build). */
public final class DashboardAiApi {

    private DashboardAiApi() {
    }

    /** How much room a chart should get: LARGE charts and tables span the full width. */
    public enum ChartSize { SMALL, MEDIUM, LARGE }

    /** A dashboard described in plain words, to plan in a workspace. */
    public record PlanRequest(Long workspaceId, String request) {
    }

    /** One chart of a plan: a question for Ask, the suggested visual and how much room it gets. */
    public record PlannedChart(String question, VisualType visual, ChartSize size) {
    }

    /** The plan for the user to review: nothing is built yet. */
    public record Plan(String title, String description, List<PlannedChart> charts, List<String> warnings,
                       int repairRounds) {
    }

    /** Builds the reviewed plan; {@code request} is the original description (kept with the build). */
    public record BuildRequest(Long workspaceId, String name, String description, String request,
                               List<PlannedChart> charts) {
    }

    /**
     * One chart of a build. {@code status}: QUEUED, RUNNING, DONE, FAILED (with {@code reason}), SKIPPED (the
     * build's budget or a provider error stopped it) or CANCELLED. {@code datasetOutcome}: EXISTING, CREATED or
     * REUSED (see {@code POST /api/ai/ask/save}). {@code tileVisual} is the visual the saved report uses.
     */
    public record ChartView(int ordinal, String question, VisualType visual, ChartSize size, String status,
                            String reason, String title, Long reportId, String reportName, Long datasetId,
                            String datasetName, String datasetOutcome, VisualType tileVisual, Long tokens,
                            Long millis) {
    }

    /**
     * A build and its charts. {@code status}: RUNNING, SUCCEEDED (every chart is on the dashboard), PARTIAL (the
     * dashboard has the charts that worked), FAILED (no chart worked, no dashboard) or CANCELLED.
     * {@code stopReason}: TOKEN_BUDGET, TIME_LIMIT, PROVIDER_ERROR or CANCELLED when the build stopped early.
     */
    public record BuildView(long id, long workspaceId, String status, String name, String description,
                            Long dashboardId, int total, int processed, long tokensUsed, long tokenBudget,
                            int maxSeconds, String stopReason, String triggeredBy, OffsetDateTime startedAt,
                            OffsetDateTime finishedAt, String lastError, List<ChartView> charts) {
    }
}
