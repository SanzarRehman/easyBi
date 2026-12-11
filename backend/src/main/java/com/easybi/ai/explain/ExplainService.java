package com.easybi.ai.explain;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.AiProperties;
import com.easybi.ai.PromptData;
import com.easybi.ai.RepairLoop;
import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.ai.RepairLoop.Outcome;
import com.easybi.ai.explain.ExplainApi.ExplainRequest;
import com.easybi.ai.explain.ExplainApi.ExplainResponse;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryCompiler.AppliedRowFilter;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.report.ReportService;
import com.easybi.report.ReportService.Visible;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * "Explain": runs a report or query as the caller (row and column security applied, as always) and asks the model
 * to summarise the aggregated result. The model sees column labels, at most {@code maxRows} rows with capped cells
 * (masked values stay masked, hidden fields are never in a result), and which security was applied but never the
 * allowed values. With {@code easybi.ai.explain.send-result-data=false} it sees only column metadata and counts.
 */
@Service
public class ExplainService {

    private static final Logger log = LoggerFactory.getLogger(ExplainService.class);

    static final int MAX_QUESTION = 1000;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "summary", Map.of("type", "string"),
                    "highlights", Map.of("type", "array", "items", Map.of("type", "string")),
                    "caveats", Map.of("type", "array", "items", Map.of("type", "string"))),
            "required", List.of("summary", "highlights", "caveats"));

    private static final String SYSTEM = """
            You are a data analyst explaining a chart's result to a business user of EasyBi, a BI tool.
            Write a short summary (two to four sentences) of what the result shows, up to five highlights \
            (notable values, trends, outliers, comparisons, each one sentence with the numbers) and caveats \
            (limits of the data: missing values, few rows, truncated or partial data, restricted access). Use only \
            the numbers in the result; do not invent data, causes or context. Values shown as bullets (•) are \
            masked for this user: never guess them. If the user asked a question, answer it from the result.
            Answer with only this JSON object:
            {"summary": "...", "highlights": ["..."], "caveats": ["..."]}
            """;

    private final AiGateway ai;
    private final AiProperties.Explain settings;
    private final ReportService reports;
    private final QueryService queries;
    private final JsonMapper json;
    private final int repairRounds;

    public ExplainService(AiGateway ai, AiProperties properties, ReportService reports, QueryService queries,
                          JsonMapper json) {
        this.ai = ai;
        this.settings = properties.explain();
        this.reports = reports;
        this.queries = queries;
        this.json = json;
        this.repairRounds = properties.ask().repairRounds();
    }

    public ExplainResponse explain(AppUser user, ExplainRequest request) {
        ai.admit(user, Feature.EXPLAIN);
        if (request == null || (request.reportId() == null) == (request.query() == null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Give either a reportId or a query to explain");
        }
        String question = request.question() == null ? null : request.question().trim();
        if (question != null && question.length() > MAX_QUESTION) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The question is too long (max " + MAX_QUESTION
                    + " characters)");
        }
        String title = null;
        QueryResult result;
        if (request.reportId() != null) {
            Visible visible = reports.visible(user, request.reportId(), null);
            title = visible.version().name();
            result = reports.run(user, visible, List.of(), null, true, new PlanCache(user));
        } else {
            result = queries.run(user, request.query());
        }
        Prompt prompt = prompt(title, question, result);
        Outcome<Parsed> outcome = RepairLoop.run(ai, new RepairLoop.Request(user.username(), Feature.EXPLAIN,
                SYSTEM + "\n" + PromptData.RULES, prompt.text(), "result_explanation", SCHEMA,
                Map.of("datasetId", result.datasetId(), "reportId", request.reportId() == null ? "" : request.reportId(),
                        "rowsSent", prompt.rowsSent(), "dataSent", settings.sendResultData()),
                repairRounds, "The AI assistant could not explain this result"), ExplainService::parse);
        List<String> caveats = new ArrayList<>(outcome.value().caveats());
        caveats.addAll(ourCaveats(result, prompt.rowsSent()));
        return new ExplainResponse(outcome.value().summary(), outcome.value().highlights(), List.copyOf(caveats),
                result.rowCount(), prompt.rowsSent(), settings.sendResultData());
    }

    private static final String BRIEFING_SYSTEM = """
            You write a short daily briefing for a business user of EasyBi, a BI tool, from the list of today's \
            updates about the metrics they follow. Write one or two sentences that sum up what matters most. Use \
            only the facts in the updates; do not invent numbers, causes or context.
            Answer with only this JSON object:
            {"summary": "..."}
            """;

    static final Map<String, Object> BRIEFING_SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of("summary", Map.of("type", "string")),
            "required", List.of("summary"));

    /**
     * A one or two sentence narrative about a result the user already ran (the feed's metric changes), as the user.
     * For background jobs: no per-minute allowance is taken. Empty when the assistant is off or fails; callers
     * then use their own deterministic text.
     */
    public Optional<String> narrate(AppUser user, Long reportId, String title, QueryResult result, String focus) {
        if (!ai.enabled(Feature.EXPLAIN)) {
            return Optional.empty();
        }
        try {
            Prompt prompt = prompt(title, PromptData.cap(focus, MAX_QUESTION), result);
            Outcome<Parsed> outcome = RepairLoop.run(ai, new RepairLoop.Request(user.username(), Feature.EXPLAIN,
                    SYSTEM + "\n" + PromptData.RULES, prompt.text(), "result_explanation", SCHEMA,
                    Map.of("datasetId", result.datasetId(), "reportId", reportId == null ? "" : reportId,
                            "purpose", "FEED_NARRATIVE", "rowsSent", prompt.rowsSent()),
                    0, "The AI assistant could not explain this result"), ExplainService::parse);
            return Optional.of(firstSentences(outcome.value().summary(), 2));
        } catch (RuntimeException e) {
            log.info("No AI narrative for report {}: {}", reportId, e.getMessage());
            return Optional.empty();
        }
    }

    /** A one or two sentence summary of the day's feed updates (their titles), as the user; empty when off. */
    public Optional<String> briefing(AppUser user, List<String> updates) {
        if (!ai.enabled(Feature.EXPLAIN) || updates.isEmpty()) {
            return Optional.empty();
        }
        try {
            List<String> capped = updates.stream().limit(30).map(u -> PromptData.cap(u, 300)).toList();
            Outcome<Parsed> outcome = RepairLoop.run(ai, new RepairLoop.Request(user.username(), Feature.EXPLAIN,
                    BRIEFING_SYSTEM + "\n" + PromptData.RULES, "Today's updates:\n"
                    + PromptData.block("updates", capped, json), "daily_briefing", BRIEFING_SCHEMA,
                    Map.of("purpose", "DAILY_BRIEFING", "updates", capped.size()), 0,
                    "The AI assistant could not write the briefing"), ExplainService::parse);
            return Optional.of(firstSentences(outcome.value().summary(), 2));
        } catch (RuntimeException e) {
            log.info("No AI briefing for user {}: {}", user.id(), e.getMessage());
            return Optional.empty();
        }
    }

    /** The first {@code n} sentences, at most 600 characters. */
    static String firstSentences(String text, int n) {
        String[] sentences = text.trim().split("(?<=[.!?])\\s+");
        String joined = String.join(" ", java.util.Arrays.asList(sentences).subList(0, Math.min(n, sentences.length)));
        return PromptData.cap(joined, 600);
    }

    record Prompt(String text, int rowsSent) {
    }

    record Parsed(String summary, List<String> highlights, List<String> caveats) {
    }

    Prompt prompt(String title, String question, QueryResult result) {
        Map<String, Object> data = new LinkedHashMap<>();
        if (title != null) {
            data.put("reportTitle", PromptData.cap(title, 200));
        }
        List<Map<String, Object>> columns = new ArrayList<>();
        for (ResultColumn c : result.columns()) {
            Map<String, Object> column = new LinkedHashMap<>();
            column.put("name", c.name());
            column.put("label", c.label());
            column.put("role", c.role().name());
            column.put("type", c.dataType().name());
            if (c.aggregation() != null) {
                column.put("aggregation", c.aggregation().name());
            }
            if (c.timeGrain() != null) {
                column.put("timeGrain", c.timeGrain().name());
            }
            if (c.masked()) {
                column.put("masked", true);
            }
            columns.add(column);
        }
        data.put("columns", columns);
        data.put("rowCount", result.rowCount());
        data.put("moreRowsExisted", result.truncated());
        int rowsSent = 0;
        if (settings.sendResultData()) {
            List<List<Object>> rows = new ArrayList<>();
            for (List<Object> row : result.rows()) {
                if (rows.size() >= settings.maxRows()) {
                    break;
                }
                List<Object> cells = new ArrayList<>(row.size());
                for (Object cell : row) {
                    cells.add(cell instanceof String s ? PromptData.cap(s, settings.maxCellLength()) : cell);
                }
                rows.add(cells);
            }
            rowsSent = rows.size();
            data.put("rows", rows);
        } else {
            data.put("rows", "not shared: only column metadata and the row count are available");
        }
        Map<String, Object> security = new LinkedHashMap<>();
        List<Map<String, Object>> rowFilters = new ArrayList<>();
        for (AppliedRowFilter f : result.appliedSecurity().rowFilters()) {
            rowFilters.add(Map.of("table", f.table(), "column", f.column(), "attribute", f.attribute(),
                    "allowedValueCount", f.allowedValueCount()));
        }
        security.put("rowFilters", rowFilters);
        security.put("maskedFields", result.appliedSecurity().maskedFields());
        security.put("noRowsVisible", result.appliedSecurity().noRows());
        data.put("appliedSecurity", security);
        if (!result.warnings().isEmpty()) {
            data.put("warnings", result.warnings());
        }
        String ask = question == null || question.isEmpty() ? "Explain this result."
                : "Explain this result and answer the user's question: " + question;
        return new Prompt(ask + "\n\n" + PromptData.block("result", data, json), rowsSent);
    }

    static Parsed parse(JsonNode answer) {
        JsonNode summary = answer.path("summary");
        if (!summary.isString() || summary.asString().isBlank()) {
            throw new Invalid("\"summary\" must be a non-empty text");
        }
        return new Parsed(PromptData.cap(summary.asString().trim(), 2000), list(answer.path("highlights")),
                list(answer.path("caveats")));
    }

    private static List<String> list(JsonNode node) {
        List<String> items = new ArrayList<>();
        for (JsonNode item : node) {
            if (item.isString() && !item.asString().isBlank() && items.size() < 10) {
                items.add(PromptData.cap(item.asString().trim(), 500));
            }
        }
        return List.copyOf(items);
    }

    /** Facts about the data the model may not mention, added by EasyBi itself. */
    List<String> ourCaveats(QueryResult result, int rowsSent) {
        List<String> caveats = new ArrayList<>();
        if (result.appliedSecurity().noRows()) {
            caveats.add("Your access rules leave no rows in this result");
        } else if (!result.appliedSecurity().rowFilters().isEmpty()) {
            caveats.add("Row-level security limited the data to what you may see");
        }
        if (!result.appliedSecurity().maskedFields().isEmpty()) {
            caveats.add("Some fields are masked for you: " + String.join(", ",
                    result.appliedSecurity().maskedFields()));
        }
        if (result.truncated()) {
            caveats.add("The result was cut at " + result.rowCount() + " rows; the explanation covers those rows only");
        }
        if (!settings.sendResultData()) {
            caveats.add("Result values were not shared with the AI assistant; the explanation is based on the "
                    + "column structure only");
        } else if (rowsSent < result.rowCount()) {
            caveats.add("The AI assistant saw the first " + rowsSent + " of " + result.rowCount() + " rows");
        }
        return caveats;
    }
}
