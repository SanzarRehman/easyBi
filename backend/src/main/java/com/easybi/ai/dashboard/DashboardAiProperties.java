package com.easybi.ai.dashboard;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Dashboards built by the AI from one request ({@code easybi.ai.dashboard.*}). The limits bound what one build may
 * cost; each chart is one Ask question, with Ask's own limits ({@code easybi.ai.agent.*}) on top.
 *
 * @param minCharts            charts a plan should have at least (the planner is asked for this many)
 * @param maxCharts            charts a plan and a build may have at most
 * @param tokenBudget          tokens (prompt and answer, over every model call) one build may use; 0 for no limit.
 *                             Checked before each chart: once spent, the remaining charts are skipped
 * @param maxSeconds           wall-clock time one build may take; checked before each chart like the budget
 * @param rateLimitWaitSeconds how long a chart waits for the user's AI rate limit
 *                             ({@code easybi.ai.rate-limit-per-minute}) before it fails
 * @param maxContextTables     catalog tables named to the planner at most (names and one-line descriptions only)
 * @param maxContextDatasets   datasets named to the planner at most (with a few field labels)
 */
@ConfigurationProperties("easybi.ai.dashboard")
public record DashboardAiProperties(Integer minCharts, Integer maxCharts, Long tokenBudget, Integer maxSeconds,
                                    Integer rateLimitWaitSeconds, Integer maxContextTables,
                                    Integer maxContextDatasets) {

    public DashboardAiProperties {
        maxCharts = clamp(maxCharts, 8, 1, 12);
        minCharts = Math.min(clamp(minCharts, 4, 1, 12), maxCharts);
        tokenBudget = tokenBudget == null || tokenBudget < 0 ? 400_000L : tokenBudget;
        maxSeconds = clamp(maxSeconds, 900, 30, 3600);
        rateLimitWaitSeconds = clamp(rateLimitWaitSeconds, 90, 0, 600);
        maxContextTables = clamp(maxContextTables, 12, 0, 40);
        maxContextDatasets = clamp(maxContextDatasets, 6, 0, 20);
    }

    public static DashboardAiProperties defaults() {
        return new DashboardAiProperties(null, null, null, null, null, null, null);
    }

    private static int clamp(Integer value, int fallback, int min, int max) {
        return value == null ? fallback : Math.clamp(value, min, max);
    }
}
