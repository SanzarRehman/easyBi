package com.easybi.ai.ask;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.ai.PromptData;
import com.easybi.ai.RepairFeedback;
import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.ai.ask.AskService.Draft;
import com.easybi.ai.ask.CatalogRetriever.Candidate;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.embedding.EmbeddingService;
import com.easybi.common.ApiException;
import com.easybi.dataset.CatalogLookup;
import com.easybi.dataset.CatalogLookup.ColumnInfo;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.FieldRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.dataset.DatasetResolver;
import com.easybi.dataset.DatasetResolver.Resolved;
import com.easybi.glossary.GlossaryLookup;
import com.easybi.knowledge.JoinPreferenceService;
import com.easybi.knowledge.KnowledgeLookup;
import com.easybi.knowledge.KnowledgeModel.TableKnowledge;
import com.easybi.graph.query.GraphApi.Hop;
import com.easybi.graph.query.GraphApi.JoinPath;
import com.easybi.graph.query.GraphApi.JoinPathResult;
import com.easybi.graph.query.JoinPathService;
import com.easybi.graph.relationship.RelationshipModel.Endpoint;
import com.easybi.graph.relationship.RelationshipModel.Relationship;
import com.easybi.graph.relationship.RelationshipModel.State;
import com.easybi.graph.relationship.RelationshipRepository;
import com.easybi.graph.relationship.RelationshipRepository.Filter;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.Sort;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * The agent's read-only tools. Each runs as the asking user: hidden columns are never shown, masked ones are marked
 * and their values never listed, and queries go through the compiler with the caller's row and column security.
 * Results are compact (they are sent to the model on every later step) and say in a few words what happened, for
 * the trace the user sees.
 */
@Component
class AgentTools {

    /** One tool call's result: {@code data} goes to the model, {@code input} and {@code outcome} to the trace. */
    record ToolResult(String tool, String input, Object data, String outcome, boolean ok) {
    }

    static final Set<String> TOOLS = Set.of("search_tables", "describe_tables", "join_path", "column_values",
            "check", "preview");
    static final int MAX_DESCRIBED = 4;
    static final int MAX_LINKS = 30;
    static final int MAX_VALUES = 20;

    private final CatalogRetriever retriever;
    private final GlossaryLookup glossary;
    private final EmbeddingService embeddings;
    private final CatalogLookup catalog;
    private final JoinPathService paths;
    private final RelationshipRepository relationships;
    private final DatasetResolver resolver;
    private final QueryService queries;
    private final KnowledgeLookup knowledge;
    private final JoinPreferenceService preferences;

    AgentTools(CatalogRetriever retriever, GlossaryLookup glossary, EmbeddingService embeddings,
               CatalogLookup catalog, JoinPathService paths, RelationshipRepository relationships,
               DatasetResolver resolver, QueryService queries, KnowledgeLookup knowledge,
               JoinPreferenceService preferences) {
        this.knowledge = knowledge;
        this.preferences = preferences;
        this.retriever = retriever;
        this.glossary = glossary;
        this.embeddings = embeddings;
        this.catalog = catalog;
        this.paths = paths;
        this.relationships = relationships;
        this.resolver = resolver;
        this.queries = queries;
    }

    /** Runs one tool call. Mistakes in the call come back as an unsuccessful result for the model to correct. */
    ToolResult call(AgentSession s, String tool, JsonNode args) {
        try {
            return switch (tool) {
                case "search_tables" -> search(s, args);
                case "describe_tables" -> describe(s, args);
                case "join_path" -> joinPath(s, args);
                case "column_values" -> columnValues(s, args);
                case "check" -> check(s, args, false);
                case "preview" -> check(s, args, true);
                default -> failed(tool, "", "Unknown tool '" + PromptData.cap(tool, 40) + "'; use one of " + TOOLS);
            };
        } catch (Invalid e) {
            return failed(tool, input(args), e.getMessage());
        } catch (AiException e) {
            throw e;
        } catch (ApiException e) {
            // Query and validation errors, and a source that failed or timed out, are the model's to work around.
            return failed(tool, input(args), RepairFeedback.describe(e, args));
        }
    }

    // ---- search and describe --------------------------------------------------------------------------------

    /** The search results for some words, as the first message and search_tables show them. */
    List<Map<String, Object>> searchData(AgentSession s, String text) {
        List<Long> nearest = embeddings.embedQuestion(s.user().username(), text)
                .map(q -> embeddings.nearestTables(q, embeddings.retrieval().vectorPool())).orElse(List.of());
        List<Candidate> found = retriever.shortlist(QuestionWords.of(text), s.limits().searchResults(),
                glossary.forQuestion(text).tableIds(), nearest);
        List<Map<String, Object>> data = new ArrayList<>();
        Map<Long, TableKnowledge> known = knowledge.tables(found.stream().map(Candidate::id).toList());
        for (Candidate c : found) {
            s.saw(c.id());
            Map<String, Object> table = new LinkedHashMap<>();
            table.put("tableId", c.id());
            table.put("table", c.schema() + "." + c.name());
            TableKnowledge k = known.get(c.id());
            putDescription(table, c, 200, k);
            if (c.rowEstimate() != null) {
                table.put("rows", c.rowEstimate());
            }
            if (k != null && k.kind() != null) {
                table.put("kind", k.kind().name());
            }
            if (k != null && Boolean.TRUE.equals(k.emptyWhenProfiled())) {
                table.put("emptyWhenProfiled", true);
            }
            data.add(table);
        }
        return data;
    }

    private ToolResult search(AgentSession s, JsonNode args) {
        String text = PromptData.cap(args.path("text").asString("").trim(), 200);
        if (text.isEmpty()) {
            throw new Invalid("search_tables needs \"text\": the words to search for");
        }
        List<Map<String, Object>> found = searchData(s, text);
        return new ToolResult("search_tables", text, found, found.isEmpty() ? "no tables found"
                : found.size() + " tables, best " + names(found, 3), true);
    }

    private ToolResult describe(AgentSession s, JsonNode args) {
        List<Long> ids = new ArrayList<>();
        args.path("tableIds").forEach(id -> {
            if (id.canConvertToLong() && ids.size() < MAX_DESCRIBED && !ids.contains(id.asLong())) {
                ids.add(id.asLong());
            }
        });
        if (ids.isEmpty()) {
            throw new Invalid("describe_tables needs \"tableIds\": up to " + MAX_DESCRIBED + " table ids");
        }
        Map<Long, Candidate> described = new LinkedHashMap<>();
        retriever.byIds(ids).forEach(c -> described.put(c.id(), c));
        Map<Long, TableKnowledge> known = knowledge.tables(ids);
        List<Object> data = new ArrayList<>();
        List<String> outcome = new ArrayList<>();
        for (long id : ids) {
            TableInfo info = catalog.table(id).orElse(null);
            if (info == null || !described.containsKey(id)) {
                data.add(Map.of("tableId", id, "error", "There is no table with this id"));
                continue;
            }
            TableAccessPlan plan;
            try {
                plan = s.plan(id);
            } catch (ApiException e) {
                data.add(Map.of("tableId", id, "error", "You may not use this table: "
                        + PromptData.cap(e.getMessage(), 200)));
                continue;
            }
            s.saw(id);
            data.add(tableData(s, info, described.get(id), plan, known.get(id)));
            outcome.add(info.name());
        }
        return new ToolResult("describe_tables", ids.toString(), data,
                outcome.isEmpty() ? "nothing described" : "described " + String.join(", ", outcome), true);
    }

    private Map<String, Object> tableData(AgentSession s, TableInfo info, Candidate c, TableAccessPlan plan,
                                          TableKnowledge k) {
        boolean rowLimited = !plan.rowFilters().isEmpty();
        Set<String> hidden = new HashSet<>(plan.hiddenColumns());
        Set<String> masked = new HashSet<>();
        plan.columns().stream().filter(PlannedColumn::masked).forEach(col -> masked.add(col.name()));
        List<Map<String, Object>> columns = new ArrayList<>();
        int visible = 0;
        for (ColumnInfo col : info.columns()) {
            if (hidden.contains(col.name())) {
                continue;
            }
            visible++;
            if (columns.size() >= s.limits().maxColumnsPerTable()) {
                continue;
            }
            Map<String, Object> column = new LinkedHashMap<>();
            column.put("name", col.name());
            column.put("type", col.dataType());
            if (info.keyColumns().contains(col.name())) {
                column.put("key", true);
            }
            if (masked.contains(col.name())) {
                column.put("masked", true);
            }
            KnowledgeData.column(column, k == null ? null : k.column(col.name()), masked.contains(col.name()),
                    rowLimited);
            columns.add(column);
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("tableId", info.id());
        table.put("table", info.schema() + "." + info.name());
        putDescription(table, c, 500, k);
        if (info.rowEstimate() != null) {
            table.put("rows", info.rowEstimate());
        }
        KnowledgeData.table(table, k);
        table.put("columns", columns);
        if (visible > columns.size()) {
            table.put("columnsNotShown", visible - columns.size());
        }
        List<Map<String, Object>> links = links(s, info.id());
        if (!links.isEmpty()) {
            table.put("links", links);
        }
        return table;
    }

    /** Verified relationships of a table, each as the table on the other side and the columns joined. */
    private List<Map<String, Object>> links(AgentSession s, long tableId) {
        List<Map<String, Object>> links = new ArrayList<>();
        for (Relationship r : relationships.list(new Filter(State.VERIFIED, null, tableId, null, null, null, false),
                0, MAX_LINKS)) {
            boolean outgoing = r.source().tableId() == tableId;
            Endpoint self = outgoing ? r.source() : r.target();
            Endpoint other = outgoing ? r.target() : r.source();
            s.saw(other.tableId());
            Map<String, Object> link = new LinkedHashMap<>();
            link.put("tableId", other.tableId());
            link.put("table", other.schema() + "." + other.table());
            link.put("on", String.join("+", self.columns()) + " = " + other.table() + "."
                    + String.join("+", other.columns()));
            links.add(link);
        }
        return links;
    }

    /** The database comment, else the AI description when the schema's AI use allows it in its review state. */
    private static void putDescription(Map<String, Object> table, Candidate c, int max, TableKnowledge k) {
        if (c == null) {
            return;
        }
        boolean usable = k == null ? !"REJECTED".equals(c.aiStatus()) : k.aiUsable(c.aiStatus());
        String description = c.comment() != null ? c.comment()
                : c.aiDescription() != null && usable ? c.aiDescription() : null;
        if (description != null) {
            table.put("description", PromptData.cap(description, max));
        }
    }

    // ---- join paths ---------------------------------------------------------------------------------------

    private ToolResult joinPath(AgentSession s, JsonNode args) {
        long from = args.path("fromTableId").asLong(0);
        long to = args.path("toTableId").asLong(0);
        if (from == 0 || to == 0) {
            throw new Invalid("join_path needs \"fromTableId\" and \"toTableId\"");
        }
        String input = name(from) + " → " + name(to);
        JoinPathResult result = paths.find(from, to, false, true);
        if (!result.found()) {
            return new ToolResult("join_path", input, Map.of("found", false, "message", "No verified relationship "
                    + "path links these tables; EasyBi cannot join them"), "no verified path", true);
        }
        List<JoinPath> all = new ArrayList<>();
        all.add(result.path());
        all.addAll(result.alternatives());
        List<Map<String, Object>> found = new ArrayList<>();
        for (JoinPath p : all.subList(0, Math.min(all.size(), 5))) {
            List<Long> through = new ArrayList<>();
            p.hops().forEach(h -> {
                s.saw(h.fromTableId());
                s.saw(h.toTableId());
                through.add(h.toTableId());
            });
            found.add(Map.of("steps", JoinPlanner.describe(p), "tableIds", through));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("found", true);
        data.put("paths", found);
        if (result.ambiguous()) {
            JoinPath preferred = preferences == null ? null : preferences.preferredAmong(result);
            int index = preferred == null ? -1 : all.indexOf(preferred);
            if (index >= 0 && index < found.size()) {
                Map<String, Object> marked = new LinkedHashMap<>(found.get(index));
                marked.put("preferred", true);
                found.set(index, marked);
                data.put("note", "Several paths are equally short; data stewards prefer the one marked preferred, "
                        + "which EasyBi uses unless you name the tables of another in the dataset");
            } else {
                data.put("note", "Several paths are equally short; name the tables of the one you mean in the "
                        + "dataset");
            }
        }
        Hop first = result.path().hops().getFirst();
        return new ToolResult("join_path", input, data, result.path().hops().size() + " step(s) via "
                + first.toTable() + (result.ambiguous() ? " (several paths)" : ""), true);
    }

    private String name(long tableId) {
        return catalog.table(tableId).map(TableInfo::name).orElse("table " + tableId);
    }

    // ---- values, checks and previews ----------------------------------------------------------------------

    private ToolResult columnValues(AgentSession s, JsonNode args) {
        long tableId = args.path("tableId").asLong(0);
        String column = args.path("column").asString("").trim();
        String contains = PromptData.cap(args.path("contains").asString("").trim(), 100);
        TableInfo info = catalog.table(tableId).orElseThrow(() -> new Invalid("column_values needs the \"tableId\" "
                + "of a table from the tool results"));
        String input = info.name() + "." + column + (contains.isEmpty() ? "" : " contains '" + contains + "'");
        TableAccessPlan plan = s.plan(tableId);
        if (info.column(column).isEmpty() || plan.hiddenColumns().contains(column)) {
            throw new Invalid("Table " + info.name() + " has no column '" + PromptData.cap(column, 60) + "' you "
                    + "can use");
        }
        if (plan.columns().stream().anyMatch(c -> c.masked() && c.name().equals(column))) {
            return failed("column_values", input, "This column is masked: its values cannot be listed, only counted");
        }
        if (!s.takeSourceQuery()) {
            return failed("column_values", input, "No previews or value lookups are left for this question");
        }
        s.saw(tableId);
        DatasetRequest request = new DatasetRequest(s.workspaceId(), "Values of " + info.name() + "." + column, null,
                List.of(new TableRequest("t", tableId, null, null, null, null)),
                List.of(new FieldRequest("value", "t", column, "value", null, FieldRole.DIMENSION, Aggregation.NONE,
                        null)));
        List<QueryDefinition.Filter> filters = new ArrayList<>();
        filters.add(new QueryDefinition.Filter("value", Operator.IS_NOT_NULL, List.of()));
        if (!contains.isEmpty()) {
            filters.add(new QueryDefinition.Filter("value", Operator.CONTAINS, List.of(contains)));
        }
        QueryDefinition query = new QueryDefinition(null, List.of(new Dimension("value", null)),
                List.of(new Measure(null, Aggregation.COUNT)), filters,
                List.of(new Sort("row_count", QueryDefinition.Direction.DESC)), MAX_VALUES);
        QueryResult result = queries.preview(s.user(), unsaved(s, request), query, MAX_VALUES, "AI_AGENT_QUERY");
        List<Map<String, Object>> values = new ArrayList<>();
        for (List<Object> row : result.rows()) {
            values.add(Map.of("value", cell(row.get(0), s), "rows", row.get(1) == null ? 0 : row.get(1)));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("values", values);
        if (result.truncated()) {
            data.put("more", true);
        }
        return new ToolResult("column_values", input, data, values.size() + " values"
                + (values.isEmpty() ? "" : ", e.g. " + values.getFirst().get("value")), true);
    }

    /** Validates a proposed dataset and query; with {@code run}, also runs them for a few rows. */
    private ToolResult check(AgentSession s, JsonNode args, boolean run) {
        String tool = run ? "preview" : "check";
        Draft draft = s.interpret(args);
        if (draft.clarification() != null) {
            return failed(tool, "", "These tables join in more than one way: " + draft.clarification().options()
                    + ". Name the tables of the path you mean, or give the final answer to let the user choose.");
        }
        String input = PromptData.cap(draft.title(), 80);
        Map<String, Object> data = new LinkedHashMap<>();
        if (!run) {
            data.put("valid", true);
            data.put("warnings", draft.warnings());
            return new ToolResult(tool, input, data, "valid", true);
        }
        if (!s.takeSourceQuery()) {
            return failed(tool, input, "No previews or value lookups are left for this question; it is valid");
        }
        QueryResult result = queries.preview(s.user(), unsaved(s, draft.proposal()), draft.query(),
                s.limits().previewRows(), "AI_AGENT_QUERY");
        data.put("columns", result.columns().stream().map(ResultColumn::name).toList());
        List<List<Object>> rows = new ArrayList<>();
        for (List<Object> row : result.rows()) {
            rows.add(row.stream().map(v -> cell(v, s)).toList());
        }
        data.put("rows", rows);
        data.put("rowCount", result.rowCount());
        if (result.truncated()) {
            data.put("moreRows", true);
        }
        if (!result.warnings().isEmpty()) {
            data.put("warnings", result.warnings());
        }
        return new ToolResult(tool, input, data, result.rowCount() + (result.truncated() ? "+" : "") + " rows", true);
    }

    /** The proposal as an unsaved dataset (id 0), resolved exactly as Ask resolves it. */
    private Dataset unsaved(AgentSession s, DatasetRequest request) {
        Resolved r = resolver.resolve(request);
        OffsetDateTime now = OffsetDateTime.now();
        return new Dataset(0, s.workspaceId(), request.name(), request.description(), Status.DRAFT, 0, r.tables(),
                r.fields(), s.user().username(), now, s.user().username(), now, null, null, r.calculatedFields());
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private static Object cell(Object value, AgentSession s) {
        if (value == null || value instanceof Number || value instanceof Boolean) {
            return value;
        }
        return PromptData.cap(value.toString(), s.limits().maxCellLength());
    }

    private static ToolResult failed(String tool, String input, String message) {
        return new ToolResult(tool, input, Map.of("error", PromptData.cap(message, 1500)),
                PromptData.cap(message, 160), false);
    }

    private static String input(JsonNode args) {
        return args == null ? "" : PromptData.cap(args.toString(), 120);
    }

    private static String names(List<Map<String, Object>> tables, int max) {
        return String.join(", ", tables.stream().limit(max).map(t -> String.valueOf(t.get("table"))).toList());
    }
}
