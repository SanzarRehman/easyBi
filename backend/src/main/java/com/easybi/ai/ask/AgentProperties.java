package com.easybi.ai.ask;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The Ask agent ({@code easybi.ai.agent.*}): when no existing dataset answers a question, the model explores the
 * catalog with read-only tools in a loop (search, describe, join paths, column values, checks and small previews)
 * before it proposes a dataset and query. Every limit is there to bound the cost of one question.
 *
 * @param enabled             use the agent (false: the single-pass proposal of earlier versions)
 * @param maxSteps            model calls per question at most; the last one must answer
 * @param maxActionsPerStep   tool calls the model may make in one step (they run together: fewer round trips)
 * @param maxPreviews         query previews (runs against the source) per question
 * @param previewRows         rows a preview returns to the model at most
 * @param maxCellLength       characters of a text value sent to the model at most
 * @param searchResults       tables a search returns at most (and the first message lists)
 * @param maxColumnsPerTable  columns of a described table sent at most
 * @param maxResultChars      characters of one step's tool results sent at most (longer ones are cut)
 * @param tokenBudget         total tokens (prompt and answer) one question may use; 0 for no limit. When spent,
 *                            the model is asked to answer at once
 * @param maxSeconds          wall-clock time one question may take; when spent, the model must answer at once
 */
@ConfigurationProperties("easybi.ai.agent")
public record AgentProperties(Boolean enabled, Integer maxSteps, Integer maxActionsPerStep, Integer maxPreviews,
                              Integer previewRows, Integer maxCellLength, Integer searchResults,
                              Integer maxColumnsPerTable, Integer maxResultChars, Integer tokenBudget,
                              Integer maxSeconds) {

    public AgentProperties {
        enabled = enabled == null || enabled;
        maxSteps = clamp(maxSteps, 8, 2, 20);
        maxActionsPerStep = clamp(maxActionsPerStep, 4, 1, 8);
        maxPreviews = clamp(maxPreviews, 3, 0, 10);
        previewRows = clamp(previewRows, 20, 1, 100);
        maxCellLength = clamp(maxCellLength, 80, 10, 1000);
        searchResults = clamp(searchResults, 8, 3, 20);
        maxColumnsPerTable = clamp(maxColumnsPerTable, 60, 10, 300);
        maxResultChars = clamp(maxResultChars, 12_000, 2_000, 100_000);
        tokenBudget = tokenBudget == null || tokenBudget < 0 ? 150_000 : tokenBudget;
        maxSeconds = clamp(maxSeconds, 180, 20, 280);
    }

    public static AgentProperties defaults() {
        return new AgentProperties(null, null, null, null, null, null, null, null, null, null, null);
    }

    /** The same settings with the agent switched on or off (an eval run comparing both). */
    public AgentProperties withEnabled(boolean on) {
        return new AgentProperties(on, maxSteps, maxActionsPerStep, maxPreviews, previewRows, maxCellLength,
                searchResults, maxColumnsPerTable, maxResultChars, tokenBudget, maxSeconds);
    }

    /** The settings as recorded with an eval run. */
    public Map<String, Object> describe() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("enabled", enabled);
        map.put("maxSteps", maxSteps);
        map.put("maxActionsPerStep", maxActionsPerStep);
        map.put("maxPreviews", maxPreviews);
        map.put("previewRows", previewRows);
        map.put("searchResults", searchResults);
        map.put("tokenBudget", tokenBudget);
        map.put("maxSeconds", maxSeconds);
        return map;
    }

    private static int clamp(Integer value, int fallback, int min, int max) {
        return value == null ? fallback : Math.clamp(value, min, max);
    }
}
