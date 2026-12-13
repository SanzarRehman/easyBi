package com.easybi.ai.dashboard;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.AiProperties;
import com.easybi.ai.PromptData;
import com.easybi.ai.RepairLoop;
import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.ai.RepairLoop.Outcome;
import com.easybi.ai.ask.AskService;
import com.easybi.ai.ask.CatalogRetriever.Candidate;
import com.easybi.ai.dashboard.DashboardAiApi.ChartSize;
import com.easybi.ai.dashboard.DashboardAiApi.Plan;
import com.easybi.ai.dashboard.DashboardAiApi.PlanRequest;
import com.easybi.ai.dashboard.DashboardAiApi.PlannedChart;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetApi.FieldAccess;
import com.easybi.dataset.DatasetApi.FieldView;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetService;
import com.easybi.glossary.GlossaryLookup;
import com.easybi.identity.AppUser;
import com.easybi.report.ReportApi.VisualType;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plans a dashboard from a request in plain words: one model call on the interactive channel (with Ask's repair
 * rounds) answers a title, a description and the charts, each a question for Ask with a visual and a size. The model
 * is grounded with what Ask would retrieve for the request, kept small: the matching datasets (name, description,
 * a few field labels the caller may see), catalog tables (name and one line, only for callers who may build
 * datasets) and approved glossary metrics. Nothing is built; the user reviews the plan first.
 */
@Service
public class DashboardPlanner {

    /** Version of the planner prompt and schema. */
    static final String VERSION = "dashboard-plan-3";
    static final int MAX_REQUEST = 2000;
    static final int MAX_QUESTION = 300;
    static final int MAX_FIELD_LABELS = 20;
    static final int MAX_METRICS = 15;
    static final int MAX_LINE = 160;

    static final Map<String, Object> SCHEMA = object(Map.of(
            "title", Map.of("type", "string"),
            "description", Map.of("type", "string"),
            "charts", Map.of("type", "array", "items", object(Map.of(
                    "question", Map.of("type", "string"),
                    "visual", Map.of("type", "string", "enum",
                            Arrays.stream(VisualType.values()).map(Enum::name).toList()),
                    "size", Map.of("type", "string", "enum",
                            Arrays.stream(ChartSize.values()).map(Enum::name).toList())),
                    List.of("question", "visual", "size")))),
            List.of("title", "description", "charts"));

    private final AiGateway ai;
    private final AskService ask;
    private final DatasetService datasets;
    private final GlossaryLookup glossary;
    private final WorkspaceAccess access;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DashboardAiProperties settings;
    private final int repairRounds;
    private final Clock clock = Clock.systemDefaultZone();

    public DashboardPlanner(AiGateway ai, AskService ask, DatasetService datasets, GlossaryLookup glossary,
                            WorkspaceAccess access, JdbcClient jdbc, JsonMapper json, DashboardAiProperties settings,
                            AiProperties properties) {
        this.ai = ai;
        this.ask = ask;
        this.datasets = datasets;
        this.glossary = glossary;
        this.access = access;
        this.jdbc = jdbc;
        this.json = json;
        this.settings = settings;
        this.repairRounds = properties.ask().repairRounds();
    }

    public Plan plan(AppUser user, PlanRequest request) {
        if (request == null || request.workspaceId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the workspace to build the dashboard in");
        }
        String text = request.request() == null ? "" : request.request().trim();
        if (text.isEmpty() || text.length() > MAX_REQUEST) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Describe the dashboard in at most " + MAX_REQUEST
                    + " characters");
        }
        MemberRole role = requireEditor(access, user, request.workspaceId());
        ai.admit(user, Feature.ASK);
        String message = "Dashboard request: " + text + "\n\n" + context(user, request.workspaceId(), text, role);
        RepairLoop.Request call = new RepairLoop.Request(user.username(), Feature.ASK,
                system(LocalDate.now(clock), settings.minCharts(), settings.maxCharts()), message, "dashboard_plan",
                SCHEMA, Map.of("step", "dashboardPlan", "promptVersion", VERSION, "workspaceId", request.workspaceId()), repairRounds,
                "The AI assistant could not plan the dashboard");
        Outcome<Plan> outcome = RepairLoop.run(ai, call,
                answer -> interpret(answer, settings.minCharts(), settings.maxCharts()));
        Plan p = outcome.value();
        return new Plan(p.title(), p.description(), p.charts(), p.warnings(), outcome.repairs());
    }

    /** Building needs what creating reports and dashboards needs: CONTRIBUTOR or more in the workspace. */
    static MemberRole requireEditor(WorkspaceAccess access, AppUser user, long workspaceId) {
        MemberRole role = access.require(user, workspaceId, MemberRole.VIEWER, "Workspace");
        if (!WorkspaceAccess.canEdit(role)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Building a dashboard needs edit rights in this workspace");
        }
        return role;
    }

    static String system(LocalDate today, int min, int max) {
        return """
                You plan a BI dashboard in EasyBI. The user describes the dashboard they want. Answer with a short \
                title, a one-sentence description, and between %d and %d charts. EasyBI's Ask assistant answers \
                each chart's question from the user's data, one at a time, so write each question as a short, \
                self-contained business question in plain words: name the measure, the grouping and any filter or \
                period the user asked for (for example "Total amount of closed work orders by state"). Repeat the \
                filters of the request in every question that needs them. Use the business terms of the datasets, \
                tables and metrics blocks where they fit; never invent data the blocks do not suggest. Do not ask \
                the same question twice.
                Visuals: KPI for one headline number (start with two to four KPIs), LINE or AREA for trends over \
                time, BAR or COLUMN to compare categories, STACKED_BAR to split categories by a second one, PIE or \
                DONUT only for shares of a few categories, TABLE for detailed lists, MATRIX for a cross-tab of \
                a measure by two groupings (rows and columns, with subtotals). Only when the request asks for \
                them: GAUGE for one number against a target or maximum, FUNNEL for stages of a process, TREEMAP \
                for the parts of a whole by one or two groupings, WATERFALL for how changes add up to a total, \
                HEATMAP for a measure by two groupings as a coloured grid, MAP for a measure by country (or by \
                latitude and longitude).
                Sizes: SMALL, MEDIUM or LARGE; LARGE for the main trend or a detailed table.
                Today is %s.
                """.formatted(min, max, today) + PromptData.RULES;
    }

    /** The data blocks: datasets, catalog tables (builders only) and approved metrics; small by design. */
    String context(AppUser user, long workspaceId, String text, MemberRole role) {
        StringBuilder context = new StringBuilder();
        List<Map<String, Object>> datasetData = new ArrayList<>();
        for (Dataset d : ask.matchingDatasets(user, workspaceId, text).stream()
                .limit(settings.maxContextDatasets()).toList()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", d.name());
            if (d.description() != null) {
                entry.put("description", line(d.description()));
            }
            List<String> labels = new ArrayList<>();
            for (FieldView f : datasets.fieldViews(user, d.tables(), d.fields())) {
                if (f.access() != FieldAccess.HIDDEN && f.columnExists() && labels.size() < MAX_FIELD_LABELS) {
                    labels.add(f.label());
                }
            }
            entry.put("fields", labels);
            datasetData.add(entry);
        }
        if (!datasetData.isEmpty()) {
            context.append(PromptData.block("datasets", datasetData, json)).append("\n\n");
        }
        List<Long> tableIds = new ArrayList<>();
        if (DatasetService.canBuild(user) && WorkspaceAccess.canEdit(role) && settings.maxContextTables() > 0) {
            List<Map<String, Object>> tables = new ArrayList<>();
            for (Candidate c : ask.retrieve(user, text, settings.maxContextTables())) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("name", c.schema() + "." + c.name());
                String description = c.aiDescription() != null && !"REJECTED".equals(c.aiStatus())
                        ? c.aiDescription() : c.comment();
                if (description != null && !description.isBlank()) {
                    entry.put("description", line(description));
                }
                tables.add(entry);
                tableIds.add(c.id());
            }
            if (!tables.isEmpty()) {
                context.append(PromptData.block("tables", tables, json)).append("\n\n");
            }
        }
        List<Map<String, Object>> metrics = metrics(text, tableIds);
        if (!metrics.isEmpty()) {
            context.append(PromptData.block("metrics", metrics, json)).append("\n\n");
        }
        return context.toString();
    }

    /** Approved METRIC terms named in the request or defined over a retrieved table. */
    private List<Map<String, Object>> metrics(String text, List<Long> tableIds) {
        Set<Long> termIds = new HashSet<>();
        glossary.forQuestion(text).terms().forEach(t -> termIds.add(t.id()));
        termIds.add(-1L);
        List<Long> tables = new ArrayList<>(tableIds);
        tables.add(-1L);
        return jdbc.sql("""
                        select t.name, t.definition from glossary_term t
                        join glossary_term_rule r on r.term_id = t.id
                        where t.status = 'APPROVED' and r.kind = 'METRIC'
                          and (t.id in (:terms) or r.table_id in (:tables))
                        order by lower(t.name) limit :max""")
                .param("terms", termIds).param("tables", tables).param("max", MAX_METRICS)
                .query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", rs.getString("name"));
                    m.put("definition", line(rs.getString("definition")));
                    return m;
                }).list();
    }

    /**
     * The model's plan, checked: a title, and between {@code min} and {@code max} distinct, non-empty questions
     * (more are cut with a warning). An unknown visual becomes BAR and an unknown size MEDIUM, with a warning.
     */
    static Plan interpret(JsonNode answer, int min, int max) {
        String title = text(answer.path("title"), 199);
        if (title.isEmpty()) {
            throw new Invalid("\"title\" must name the dashboard");
        }
        List<String> warnings = new ArrayList<>();
        List<PlannedChart> charts = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode c : answer.path("charts")) {
            String question = text(c.path("question"), MAX_QUESTION);
            if (question.isEmpty() || !seen.add(question.toLowerCase(Locale.ROOT))) {
                continue;
            }
            VisualType visual = enumOf(VisualType.class, c.path("visual"));
            if (visual == null) {
                visual = VisualType.BAR;
                warnings.add("Chart \"" + question + "\" had no known visual; a bar chart was chosen");
            }
            ChartSize size = enumOf(ChartSize.class, c.path("size"));
            charts.add(new PlannedChart(question, visual, size == null ? ChartSize.MEDIUM : size));
        }
        if (charts.size() < min) {
            throw new Invalid("Give between " + min + " and " + max + " charts with distinct, non-empty questions; "
                    + charts.size() + (charts.size() == 1 ? " was" : " were") + " usable");
        }
        if (charts.size() > max) {
            warnings.add("The plan had " + charts.size() + " charts; only the first " + max + " are kept");
            charts = charts.subList(0, max);
        }
        return new Plan(title, text(answer.path("description"), 1999), List.copyOf(charts), List.copyOf(warnings),
                0);
    }

    private static String text(JsonNode value, int max) {
        return value.isString() ? PromptData.cap(value.asString().replaceAll("\\s+", " ").trim(), max) : "";
    }

    private static String line(String text) {
        return PromptData.cap(text.replaceAll("\\s+", " ").trim(), MAX_LINE);
    }

    /** Everyday names models use for visuals ("KPI card", "doughnut"), after {@link #token} tidied them. */
    private static final Map<String, String> VISUAL_NAMES = Map.ofEntries(Map.entry("CARD", "KPI"),
            Map.entry("NUMBER", "KPI"), Map.entry("METRIC", "KPI"), Map.entry("STACKED", "STACKED_BAR"),
            Map.entry("STACKED_COLUMN", "STACKED_BAR"), Map.entry("DOUGHNUT", "DONUT"), Map.entry("GRID", "TABLE"),
            Map.entry("AREA_LINE", "AREA"), Map.entry("BAR_LINE", "COMBO"), Map.entry("PIVOT", "MATRIX"),
            Map.entry("PIVOT_TABLE", "MATRIX"), Map.entry("CROSSTAB", "MATRIX"), Map.entry("CROSS_TAB", "MATRIX"),
            Map.entry("DIAL", "GAUGE"), Map.entry("TREE_MAP", "TREEMAP"), Map.entry("HEAT_MAP", "HEATMAP"),
            Map.entry("CHOROPLETH", "MAP"), Map.entry("CHOROPLETH_MAP", "MAP"), Map.entry("FILLED_MAP", "MAP"),
            Map.entry("WORLD_MAP", "MAP"), Map.entry("GEO_MAP", "MAP"), Map.entry("BUBBLE_MAP", "MAP"),
            Map.entry("POINT_MAP", "MAP"));

    /**
     * The enum value a model wrote, forgiving how: a string or an object with "type" (as Ask's visuals are written),
     * any case, spaces or hyphens, and a trailing "chart", "card" or "visual" ("KPI card", "line chart").
     */
    static <E extends Enum<E>> E enumOf(Class<E> type, JsonNode value) {
        JsonNode text = value.isObject() ? value.path("type") : value;
        if (!text.isString()) {
            return null;
        }
        String token = token(text.asString());
        for (String candidate : List.of(token, token.replaceFirst("_(CHART|CARD|VISUAL|GRAPH)$", ""))) {
            String name = type == VisualType.class ? VISUAL_NAMES.getOrDefault(candidate, candidate) : candidate;
            for (E e : type.getEnumConstants()) {
                if (e.name().equals(name)) {
                    return e;
                }
            }
        }
        return null;
    }

    private static String token(String text) {
        return text.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_|_$", "");
    }

    private static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        return schema;
    }
}
