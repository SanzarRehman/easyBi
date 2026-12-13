package com.easybi.ai.ask;

import com.easybi.access.AccessPlanner;
import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.AiProperties;
import com.easybi.ai.PromptData;
import com.easybi.ai.RepairLoop;
import com.easybi.ai.RepairLoop.Invalid;
import com.easybi.ai.RepairLoop.Outcome;
import com.easybi.ai.ask.AskApi.AskRequest;
import com.easybi.ai.ask.AskApi.AskResponse;
import com.easybi.ai.ask.AskApi.Clarification;
import com.easybi.ai.ask.AskApi.PriorTurn;
import com.easybi.ai.ask.CatalogRetriever.Candidate;
import com.easybi.ai.ask.JoinPlanner.Plan;
import com.easybi.ai.ask.JoinPlanner.Requested;
import com.easybi.ai.embedding.EmbeddingService;
import com.easybi.ai.embedding.EmbeddingService.QuestionVector;
import com.easybi.ai.embedding.RetrievalProperties;
import com.easybi.ai.learn.AskExamples;
import com.easybi.common.ApiException;
import com.easybi.dataset.CatalogLookup;
import com.easybi.dataset.CatalogLookup.ColumnInfo;
import com.easybi.dataset.CatalogLookup.Direction;
import com.easybi.dataset.CatalogLookup.Relationship;
import com.easybi.dataset.CatalogLookup.TableInfo;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.DatasetSummary;
import com.easybi.dataset.DatasetApi.FieldAccess;
import com.easybi.dataset.DatasetApi.FieldRequest;
import com.easybi.dataset.DatasetApi.FieldView;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.dataset.DatasetResolver;
import com.easybi.dataset.DatasetResolver.Resolved;
import com.easybi.dataset.DatasetService;
import com.easybi.glossary.GlossaryLookup;
import com.easybi.knowledge.KnowledgeLookup;
import com.easybi.knowledge.KnowledgeModel.TableKnowledge;
import com.easybi.glossary.GlossaryLookup.AskHints;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryCompiler;
import com.easybi.query.QueryCompiler.Compiled;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService;
import com.easybi.query.QueryService.Origin;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.report.ReportApi.VisualType;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * "Ask": a question in plain words becomes an unsaved report draft (query definition and visual).
 *
 * <ol>
 *   <li>With a dataset given, or with datasets in the workspace that the caller may read and that match the
 *       question's words, the model picks one and fills in a query over its fields. Only fields the caller may use
 *       are offered: hidden ones never reach the model, masked ones are marked count-only.</li>
 *   <li>Otherwise, if the caller may build datasets in the workspace, the model gets a short, ranked list of
 *       catalog tables (with the caller's hidden columns removed) and proposes a dataset as well.</li>
 * </ol>
 * Every answer is checked by the dataset resolver and the query compiler as the caller (row and column security
 * included); errors go back to the model for correction a limited number of times. The model never writes SQL.
 */
@Service
public class AskService {

    public static final int MAX_QUESTION = 1000;
    static final int MAX_FIELDS_PER_DATASET = 150;
    static final int MAX_DATASETS_SCANNED = 100;
    private static final Pattern OPTION_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,39}");

    private final AiGateway ai;
    private final AiProperties.Ask settings;
    private final DatasetService datasets;
    private final DatasetResolver resolver;
    private final CatalogLookup catalog;
    private final CatalogRetriever retriever;
    private final AccessPlanner planner;
    private final WorkspaceAccess access;
    private final QueryService queries;
    private final JsonMapper json;
    private final GlossaryLookup glossary;
    private final TableSelection selection;
    private final JoinPlanner joins;
    private final EmbeddingService embeddings;
    private final AskAgent agent;
    private final AgentProperties agentSettings;
    private final Clock clock = Clock.systemDefaultZone();

    private final KnowledgeLookup knowledge;
    private final AskExamples examples;

    public AskService(AiGateway ai, AiProperties properties, DatasetService datasets, DatasetResolver resolver,
                      CatalogLookup catalog, CatalogRetriever retriever, AccessPlanner planner,
                      WorkspaceAccess access, QueryService queries, JsonMapper json, GlossaryLookup glossary,
                      TableSelection selection, JoinPlanner joins, EmbeddingService embeddings, AskAgent agent,
                      AgentProperties agentSettings, KnowledgeLookup knowledge, AskExamples examples) {
        this.knowledge = knowledge;
        this.examples = examples;
        this.ai = ai;
        this.settings = properties.ask();
        this.datasets = datasets;
        this.resolver = resolver;
        this.catalog = catalog;
        this.retriever = retriever;
        this.planner = planner;
        this.access = access;
        this.queries = queries;
        this.json = json;
        this.glossary = glossary;
        this.selection = selection;
        this.joins = joins;
        this.embeddings = embeddings;
        this.agent = agent;
        this.agentSettings = agentSettings;
    }

    /** Version of the prompts and answer schemas Ask uses; eval runs record it. */
    public static final String PROMPT_VERSION = AskPrompts.VERSION;

    /** What the model's answer turned into. {@code dataset} is null when it said no dataset fits. */
    record Draft(Dataset dataset, DatasetRequest proposal, QueryDefinition query, VisualSpec visual, String title,
                 String explanation, List<String> assumptions, List<String> warnings, Clarification clarification) {
        Draft(Dataset dataset, DatasetRequest proposal, QueryDefinition query, VisualSpec visual, String title,
              String explanation, List<String> assumptions, List<String> warnings) {
            this(dataset, proposal, query, visual, title, explanation, assumptions, warnings, null);
        }
    }

    static final int MAX_HISTORY = 5;

    public AskResponse ask(AppUser user, AskRequest request) {
        return ask(user, request, List.of());
    }

    /**
     * Ask with the earlier turns of a conversation as context (oldest first; at most the last {@value #MAX_HISTORY}
     * are used). The datasets those turns used come first among the candidates, if the caller may still read them.
     */
    public AskResponse ask(AppUser user, AskRequest request, List<PriorTurn> history) {
        return ask(user, request, history, List.of());
    }

    /**
     * As above, with the join paths the user chose when Ask asked back earlier (from stored clarifications only,
     * latest last): where tables join in several equally short verified ways, the chosen one is used.
     */
    public AskResponse ask(AppUser user, AskRequest request, List<PriorTurn> history, List<JoinChoice> choices) {
        ai.admit(user, Feature.ASK);
        return answer(user, request, history, choices == null ? List.of() : choices, agentSettings, true, List.of());
    }

    /**
     * Ask for a background job (the eval harness): the same as {@link #ask(AppUser, AskRequest)}, as the same
     * caller with the same security, but outside the interactive per-user rate limit (the job paces itself).
     */
    public AskResponse askInBackground(AppUser user, AskRequest request) {
        return askInBackground(user, request, null);
    }

    /** As above; {@code useAgent} overrides whether the agent proposes datasets (null: as configured). */
    public AskResponse askInBackground(AppUser user, AskRequest request, Boolean useAgent) {
        return askInBackground(user, request, useAgent, false);
    }

    /**
     * As above; {@code useExamples} shows the model verified examples like an interactive question does. The eval
     * harness leaves them out unless asked, since an example made from a gold question would answer itself.
     */
    public AskResponse askInBackground(AppUser user, AskRequest request, Boolean useAgent, boolean useExamples) {
        return askInBackground(user, request, useAgent, useExamples, List.of());
    }

    /**
     * As above, for a question that belongs with others (a chart of a dashboard build): the {@code shared} datasets
     * are offered first, and the model is told to use them when they can answer and, when it proposes a dataset, to
     * start from their base table, so the proposal can be merged into them.
     */
    public AskResponse askInBackground(AppUser user, AskRequest request, Boolean useAgent, boolean useExamples,
                                       List<Long> shared) {
        ai.requireEnabled(Feature.ASK);
        return answer(user, request, List.of(), List.of(),
                useAgent == null ? agentSettings : agentSettings.withEnabled(useAgent), useExamples,
                shared == null ? List.of() : shared);
    }

    /** Whether the agent proposes datasets (as configured): what an eval run records as its prompt version. */
    public String promptVersion(Boolean useAgent) {
        boolean on = useAgent == null ? agentSettings.enabled() : useAgent;
        return on ? AgentPrompts.VERSION : PROMPT_VERSION;
    }

    /** The agent's limits as configured, with the override: recorded with an eval run. */
    public Map<String, Object> agentSettings(Boolean useAgent) {
        return (useAgent == null ? agentSettings : agentSettings.withEnabled(useAgent)).describe();
    }

    /**
     * The catalog tables retrieval would offer for a question, best first (glossary pins, keyword and embedding
     * similarity, fused): what the eval harness measures recall on.
     */
    public List<Candidate> retrieve(AppUser user, String question, int max) {
        AskHints hints = glossary.forQuestion(question);
        List<Long> nearest = embeddings.embedQuestion(user.username(), question)
                .map(q -> embeddings.nearestTables(q, embeddings.retrieval().vectorPool())).orElse(List.of());
        return retriever.shortlist(QuestionWords.of(question), max, hints.tableIds(), nearest);
    }

    /**
     * The datasets of the workspace the caller may read that Ask would offer for {@code text}, best first (word,
     * glossary and embedding ranking): what the dashboard planner names as context.
     */
    public List<Dataset> matchingDatasets(AppUser user, long workspaceId, String text) {
        AskHints hints = glossary.forQuestion(text);
        return rankDatasets(user, workspaceId, QuestionWords.of(text), hints.datasetIds(),
                embeddings.embedQuestion(user.username(), text));
    }

    private AskResponse answer(AppUser user, AskRequest request, List<PriorTurn> history,
                               List<JoinChoice> choices, AgentProperties agentLimits, boolean useExamples,
                               List<Long> shared) {
        if (request == null || request.workspaceId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the workspace to ask in (workspaceId)");
        }
        String question = request.question() == null ? "" : request.question().trim();
        if (question.isEmpty() || question.length() > MAX_QUESTION) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Ask a question of at most " + MAX_QUESTION
                    + " characters");
        }
        long workspaceId = request.workspaceId();
        MemberRole role = access.require(user, workspaceId, MemberRole.VIEWER, "Workspace");
        boolean run = Boolean.TRUE.equals(request.run());
        Plans plans = new Plans(user);
        List<String> words = QuestionWords.of(question);
        List<PriorTurn> turns = history == null ? List.of()
                : history.subList(Math.max(0, history.size() - MAX_HISTORY), history.size());
        // Approved glossary terms in the question: their definitions go to the model, their mapped objects first.
        AskHints hints = glossary.forQuestion(question);
        Supplier<Optional<QuestionVector>> questionVector = once(() -> embeddings.embedQuestion(user.username(),
                question));
        List<Map<String, Object>> verified = useExamples && examples != null
                ? examples.forQuestion(user, workspaceId, question, questionVector) : List.of();
        List<Dataset> sharedDatasets = readableIn(user, workspaceId, shared);
        String context = context(turns) + AskPrompts.glossary(hints.promptData(), json)
                + AskPrompts.examples(verified, json) + choices(choices) + AskPrompts.shared(sharedDatasets);

        if (request.datasetId() != null) {
            Dataset dataset = datasets.readable(user, request.datasetId()).dataset();
            if (dataset.workspaceId() != workspaceId) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "That dataset is not in this workspace");
            }
            Outcome<Draft> outcome = askDatasets(user, question, context, List.of(dataset), plans);
            if (outcome.value().dataset() == null) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "This dataset cannot answer the question. "
                        + PromptData.cap(outcome.value().explanation(), 500));
            }
            return respond(user, outcome, run);
        }

        Optional<QuestionVector> vector = questionVector.get();
        List<Dataset> candidates = withFirst(sharedDatasets, withEarlierDatasets(user, workspaceId, turns,
                rankDatasets(user, workspaceId, words, hints.datasetIds(), vector)));
        if (!candidates.isEmpty()) {
            Outcome<Draft> outcome = askDatasets(user, question, context, candidates, plans);
            if (outcome.value().dataset() != null) {
                return respond(user, outcome, run);
            }
        }
        if (!DatasetService.canBuild(user) || !WorkspaceAccess.canEdit(role)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, candidates.isEmpty()
                    ? "There is no dataset in this workspace you can ask about yet; ask a dataset author to create one"
                    : "None of the datasets you can use in this workspace can answer this question");
        }
        if (agentLimits.enabled()) {
            return explore(user, workspaceId, question, context, plans, choices, agentLimits, run,
                    new MetricCheck.Gate(MetricCheck.metrics(hints.terms())));
        }
        List<Long> nearest = vector.map(q -> embeddings.nearestTables(q, embeddings.retrieval().vectorPool()))
                .orElse(List.of());
        return respond(user, propose(user, workspaceId, question, context, words, hints, nearest, plans, choices),
                run);
    }

    /** The supplier's value, computed on first use (the question is embedded at most once). */
    static <T> Supplier<T> once(Supplier<T> supplier) {
        return new Supplier<>() {
            private T value;
            private boolean done;

            @Override
            public T get() {
                if (!done) {
                    value = supplier.get();
                    done = true;
                }
                return value;
            }
        };
    }

    /** The agent explores the catalog with tools and proposes a dataset; its answer is checked like any other. */
    private AskResponse explore(AppUser user, long workspaceId, String question, String context, Plans plans,
                                List<JoinChoice> choices, AgentProperties limits, boolean run,
                                MetricCheck.Gate metrics) {
        LocalDate today = LocalDate.now(clock);
        AgentSession session = new AgentSession(user, workspaceId, limits, today, catalog, planner);
        session.interpreter(answer -> pathDraft(user, workspaceId, answer, session.infos(), plans, choices, today,
                metrics));
        AskAgent.Result result = agent.run(session, context, question);
        return respond(user, new Outcome<>(result.draft(), result.repairs()), run, result.trace());
    }

    /** The join paths the user chose, as a data block for the model (so it names the same tables), or "". */
    private String choices(List<JoinChoice> choices) {
        if (choices.isEmpty()) {
            return "";
        }
        List<String> paths = choices.stream().map(c -> PromptData.cap(c.description(), 1000)).distinct().toList();
        return "The user chose how some tables are joined, in the chosen_joins block; when the question needs those "
                + "tables, name the tables of the chosen path.\n" + PromptData.block("chosen_joins", paths, json)
                + "\n\n";
    }

    /** The conversation so far as a data block, or "" without history. */
    private String context(List<PriorTurn> turns) {
        if (turns.isEmpty()) {
            return "";
        }
        List<Map<String, Object>> data = new ArrayList<>();
        for (PriorTurn t : turns) {
            Map<String, Object> turn = new LinkedHashMap<>();
            turn.put("question", PromptData.cap(t.question(), MAX_QUESTION));
            if (t.datasetId() != null) {
                turn.put("datasetId", t.datasetId());
            }
            if (t.query() != null) {
                turn.put("query", t.query());
            }
            data.add(turn);
        }
        return "Earlier questions in this conversation and the queries EasyBi made for them, oldest first, are in "
                + "the conversation block. The new question may be a follow-up: when it refines an earlier one "
                + "(\"now by month\", \"only for X\"), start from the latest query, keep its dataset when it "
                + "still fits, and change only what the new question asks.\n"
                + PromptData.block("conversation", data, json) + "\n\n";
    }

    /** Datasets of earlier turns the caller may still read in this workspace, latest first, then the ranked ones. */
    List<Dataset> withEarlierDatasets(AppUser user, long workspaceId, List<PriorTurn> turns, List<Dataset> ranked) {
        Map<Long, Dataset> merged = new LinkedHashMap<>();
        for (int i = turns.size() - 1; i >= 0; i--) {
            Long id = turns.get(i).datasetId();
            if (id == null || merged.containsKey(id)) {
                continue;
            }
            try {
                Dataset d = datasets.readable(user, id).dataset();
                if (d.workspaceId() == workspaceId) {
                    merged.put(id, d);
                }
            } catch (ApiException e) {
                // no longer readable: not offered
            }
        }
        int limit = Math.max(settings.maxCandidateDatasets(), merged.size());
        for (Dataset d : ranked) {
            if (merged.size() >= limit) {
                break;
            }
            merged.putIfAbsent(d.id(), d);
        }
        return List.copyOf(merged.values());
    }

    /** The datasets of {@code ids} the caller may read in the workspace, in that order. */
    private List<Dataset> readableIn(AppUser user, long workspaceId, List<Long> ids) {
        List<Dataset> result = new ArrayList<>();
        for (Long id : ids) {
            if (id == null || result.stream().anyMatch(d -> d.id() == id)) {
                continue;
            }
            try {
                Dataset d = datasets.readable(user, id).dataset();
                if (d.workspaceId() == workspaceId) {
                    result.add(d);
                }
            } catch (ApiException e) {
                // no longer readable: not offered
            }
        }
        return result;
    }

    /** {@code first}, then the other candidates (one more than the usual limit at most per shared dataset). */
    static List<Dataset> withFirst(List<Dataset> first, List<Dataset> candidates) {
        if (first.isEmpty()) {
            return candidates;
        }
        Map<Long, Dataset> merged = new LinkedHashMap<>();
        first.forEach(d -> merged.put(d.id(), d));
        candidates.forEach(d -> merged.putIfAbsent(d.id(), d));
        return List.copyOf(merged.values());
    }

    // ---- existing datasets --------------------------------------------------------------------------------

    /** Readable datasets of the workspace, best word matches first; all of them when there are only a few. */
    List<Dataset> rankDatasets(AppUser user, long workspaceId, List<String> words) {
        return rankDatasets(user, workspaceId, words, Set.of(), Optional.empty());
    }

    /**
     * As above; datasets in {@code boosted} (mapped to approved glossary terms of the question) rank higher. With an
     * embedded question, the word ranking and the embedding-similarity ranking are fused (RRF), and a dataset whose
     * meaning is close enough ({@code easybi.ai.retrieval.min-dataset-similarity}) is offered even without a word in
     * common.
     */
    List<Dataset> rankDatasets(AppUser user, long workspaceId, List<String> words, Set<Long> boosted,
                               Optional<QuestionVector> vector) {
        List<DatasetSummary> summaries = datasets.list(user, workspaceId, null);
        int max = settings.maxCandidateDatasets();
        List<Dataset> loaded = summaries.stream().limit(MAX_DATASETS_SCANNED).map(s -> datasets.load(s.id()))
                .toList();
        if (loaded.size() <= max) {
            return loaded;
        }
        Map<Long, Integer> scores = new HashMap<>();
        for (Dataset d : loaded) {
            scores.put(d.id(), score(d, words) + (boosted.contains(d.id()) ? GLOSSARY_BOOST : 0));
        }
        Map<Long, Double> similar = vector.map(q -> embeddings.datasetSimilarities(q,
                loaded.stream().map(Dataset::id).toList())).orElse(Map.of());
        return fuseDatasets(loaded, scores, similar, embeddings.retrieval(), max);
    }

    /**
     * Datasets with a word score above 0 or a similarity of at least the minimum, by fused rank (word ranking and,
     * when present, similarity ranking), at most {@code max}.
     */
    static List<Dataset> fuseDatasets(List<Dataset> loaded, Map<Long, Integer> scores, Map<Long, Double> similar,
                                      RetrievalProperties retrieval, int max) {
        List<Long> byWords = loaded.stream().filter(d -> scores.get(d.id()) > 0)
                .sorted(Comparator.comparing((Dataset d) -> -scores.get(d.id()))).map(Dataset::id).toList();
        List<Long> byMeaning = similar.entrySet().stream()
                .filter(e -> e.getValue() >= retrieval.minDatasetSimilarity())
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed()).map(Map.Entry::getKey).toList();
        Map<Long, Double> fused = CatalogRetriever.fuse(List.of(byWords, byMeaning),
                new double[] {retrieval.keywordWeight(), retrieval.vectorWeight()}, retrieval.rrfK());
        Map<Long, Dataset> byId = new HashMap<>();
        loaded.forEach(d -> byId.put(d.id(), d));
        return fused.keySet().stream().map(byId::get).limit(max).toList();
    }

    /** Score added to a dataset mapped to a glossary term of the question. */
    static final int GLOSSARY_BOOST = 5;

    static int score(Dataset d, List<String> words) {
        int score = 0;
        for (String w : words) {
            if (QuestionWords.matches(d.name(), w)) {
                score += 3;
            }
            if (QuestionWords.matches(d.description(), w)) {
                score += 1;
            }
            if (d.fields().stream().anyMatch(f -> QuestionWords.matches(f.name(), w)
                    || QuestionWords.matches(f.label(), w))) {
                score += 2;
            }
        }
        return score;
    }

    private Outcome<Draft> askDatasets(AppUser user, String question, String context, List<Dataset> candidates,
                                       Plans plans) {
        Map<Long, Dataset> byId = new LinkedHashMap<>();
        List<Map<String, Object>> data = new ArrayList<>();
        for (Dataset d : candidates) {
            byId.put(d.id(), d);
            data.add(datasetData(user, d));
        }
        String message = context + "Question: " + question + "\n\n" + PromptData.block("datasets", data, json);
        LocalDate today = LocalDate.now(clock);
        RepairLoop.Request request = new RepairLoop.Request(user.username(), Feature.ASK,
                AskPrompts.datasetSystem(today), message, "report_draft", AskPrompts.DATASET_ANSWER_SCHEMA,
                Map.of("datasets", byId.keySet().stream().toList()), settings.repairRounds(),
                "The AI assistant could not turn the question into a valid query");
        return RepairLoop.run(ai, request, answer -> {
            long id = answer.path("datasetId").asLong(0);
            if (id == 0) {
                return new Draft(null, null, null, null, null, text(answer, "explanation", 2000), List.of(),
                        List.of());
            }
            Dataset dataset = byId.get(id);
            if (dataset == null) {
                throw new Invalid("datasetId must be one of " + byId.keySet() + ", or 0 when none fits");
            }
            QueryDefinition query = parseQuery(answer.path("query")).withDatasetId(dataset.id());
            Compiled compiled = QueryCompiler.compile(dataset, plans.of(dataset), query, today);
            return draft(answer, dataset, null, query, compiled);
        });
    }

    /** The fields the caller may use, as the model sees them. Hidden fields are left out entirely. */
    private Map<String, Object> datasetData(AppUser user, Dataset d) {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (FieldView f : datasets.fieldViews(user, d.tables(), d.fields())) {
            if (f.access() == FieldAccess.HIDDEN || !f.columnExists() || fields.size() >= MAX_FIELDS_PER_DATASET) {
                continue;
            }
            Map<String, Object> field = new LinkedHashMap<>();
            field.put("name", f.name());
            field.put("label", f.label());
            field.put("role", f.role().name());
            field.put("type", f.dataType().name());
            if (f.role() == FieldRole.MEASURE) {
                field.put("defaultAggregation", f.aggregation().name());
            }
            if (f.access() == FieldAccess.MASKED) {
                field.put("masked", true);
            }
            if (f.description() != null) {
                field.put("description", PromptData.cap(f.description(), 200));
            }
            fields.add(field);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", d.id());
        data.put("name", d.name());
        if (d.description() != null) {
            data.put("description", PromptData.cap(d.description(), 500));
        }
        data.put("fields", fields);
        return data;
    }

    // ---- proposing a dataset from the catalog ---------------------------------------------------------------

    /**
     * Proposes a dataset from the catalog. When search finds more tables than can be described in full, the model
     * first picks from a compact list (step one); the chosen tables are then described in full and the model names
     * the tables and fields it needs, while the joins come from verified relationships (step two). An unreadable
     * pick falls back to the best-ranked tables and their foreign keys.
     */
    private Outcome<Draft> propose(AppUser user, long workspaceId, String question, String context,
                                   List<String> words, AskHints hints, List<Long> nearest, Plans plans,
                                   List<JoinChoice> choices) {
        List<Candidate> pool = retriever.shortlist(words,
                Math.max(settings.selectionTables(), settings.maxCandidateTables()), hints.tableIds(), nearest);
        if (pool.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "No dataset or catalog table matches the "
                    + "question; try other words, or build a dataset by hand");
        }
        List<Candidate> chosen = pool;
        Set<Long> metricTables = new HashSet<>();
        MetricCheck.metrics(hints.terms()).forEach(m -> metricTables.add(m.tableId()));
        if (pool.size() > settings.maxCandidateTables()) {
            chosen = selection.choose(user.username(), context, question, pool, settings.maxChosenTables());
            if (chosen.isEmpty()) {
                return proposeWithForeignKeys(user, workspaceId, question, context, words, hints, plans,
                        withTables(pool.subList(0, settings.maxCandidateTables()), pool, metricTables),
                        "The AI assistant's choice of tables could not be read, so the best matches by search "
                                + "were used");
            }
            chosen = withTables(chosen, pool, metricTables);
        }
        return proposeWithPaths(user, workspaceId, question, context, words, hints, plans, chosen, choices);
    }

    /** {@code chosen} plus the tables of {@code pool} in {@code tables} it lacks (a metric's table is always offered). */
    static List<Candidate> withTables(List<Candidate> chosen, List<Candidate> pool, Set<Long> tables) {
        List<Candidate> out = new ArrayList<>(chosen);
        for (Candidate c : pool) {
            if (tables.contains(c.id()) && out.stream().noneMatch(o -> o.id() == c.id())) {
                out.add(c);
            }
        }
        return out;
    }

    /** Step two: the model names tables and fields; the join tree follows verified relationships. */
    private Outcome<Draft> proposeWithPaths(AppUser user, long workspaceId, String question, String context,
                                            List<String> words, AskHints hints, Plans plans,
                                            List<Candidate> chosen, List<JoinChoice> choices) {
        Map<Long, TableInfo> infos = new LinkedHashMap<>();
        List<Map<String, Object>> data = new ArrayList<>();
        for (Candidate c : chosen) {
            infos.put(c.id(), catalog.table(c.id()).orElseThrow());
        }
        for (Candidate c : chosen) {
            data.add(tableData(c, infos.get(c.id()), plans.table(c.id()), Set.of(), words, hints.columnsOf(c.id())));
        }
        String message = context + "Question: " + question + "\n\n"
                + PromptData.block("candidate_tables", data, json);
        LocalDate today = LocalDate.now(clock);
        RepairLoop.Request request = new RepairLoop.Request(user.username(), Feature.ASK,
                AskPrompts.pathProposalSystem(today), message, "report_draft_with_tables",
                AskPrompts.PATH_PROPOSAL_SCHEMA, Map.of("candidateTables", infos.keySet().stream().toList(),
                "joins", "verifiedPaths"), settings.repairRounds(),
                "The AI assistant could not propose a valid dataset and query");
        MetricCheck.Gate metrics = new MetricCheck.Gate(MetricCheck.metrics(hints.terms()));
        return RepairLoop.run(ai, request,
                answer -> pathDraft(user, workspaceId, answer, infos, plans, choices, today, metrics));
    }

    /**
     * A path proposal (tables by id, fields, query) as a validated draft: the tables must be in {@code infos}, the
     * joins come from verified relationships (or the user is asked which path), and the query is compiled against
     * the proposed dataset with the caller's security. Used by the single-pass proposal and by the agent.
     */
    private Draft pathDraft(AppUser user, long workspaceId, JsonNode answer, Map<Long, TableInfo> infos, Plans plans,
                    List<JoinChoice> choices, LocalDate today, MetricCheck.Gate metrics) {
        JsonNode node = answer.path("dataset");
        if (!node.isObject()) {
            throw new Invalid("\"dataset\" must be an object with name, tables and fields");
        }
        List<Requested> requested = new ArrayList<>();
        Set<String> aliases = new HashSet<>();
        for (JsonNode t : node.path("tables")) {
            long tableId = t.path("tableId").asLong(0);
            if (!infos.containsKey(tableId)) {
                throw new Invalid("tableId " + tableId + " is not one of the candidate tables " + infos.keySet());
            }
            String alias = blankToNull(t.path("alias").asString(null));
            alias = alias == null ? JoinPlanner.bridgeAlias(infos.get(tableId).name(), aliases, List.of())
                    : alias;
            if (!aliases.add(alias)) {
                throw new Invalid("Each table needs its own alias; '" + alias + "' is used twice");
            }
            requested.add(new Requested(alias, tableId));
        }
        if (requested.isEmpty()) {
            throw new Invalid("The dataset needs at least one table");
        }
        Set<String> used = new HashSet<>();
        node.path("fields").forEach(f -> used.add(f.path("tableAlias").asString("")));
        Plan plan = joins.plan(requested, used, id -> tableName(infos, id), choices);
        if (plan.clarification() != null) {
            return new Draft(null, null, null, null, null, plan.clarification().question(), List.of(),
                    plan.warnings(), plan.clarification());
        }
        Map<String, Long> byAlias = new HashMap<>();
        plan.tables().forEach(t -> byAlias.put(t.alias(), t.tableId()));
        DatasetRequest requestedDataset = withFields(node, workspaceId, plan.tables(), byAlias, plans, answer);
        Resolved resolved = resolver.resolve(requestedDataset);
        return proposed(user, workspaceId, answer, requestedDataset, resolved, plans, today, plan.warnings(),
                metrics);
    }

    private String tableName(Map<Long, TableInfo> infos, long id) {
        TableInfo info = infos.containsKey(id) ? infos.get(id) : catalog.table(id).orElse(null);
        return info == null ? "table " + id : info.schema() + "." + info.name();
    }

    /** The draft of a proposed dataset once the resolver accepted it: the query compiled against it. */
    private Draft proposed(AppUser user, long workspaceId, JsonNode answer, DatasetRequest requested,
                           Resolved resolved, Plans plans, LocalDate today, List<String> notes,
                           MetricCheck.Gate metrics) {
        DatasetRequest proposal = withResolvedNames(requested, resolved);
        Dataset dataset = new Dataset(0, workspaceId, proposal.name(), proposal.description(), Status.DRAFT, 0,
                resolved.tables(), resolved.fields(), user.username(), OffsetDateTime.now(clock),
                user.username(), OffsetDateTime.now(clock), null, null);
        QueryDefinition query = parseQuery(answer.path("query"));
        Compiled compiled = QueryCompiler.compile(dataset, plans.of(dataset), query, today);
        List<String> warnings = new ArrayList<>(notes);
        warnings.addAll(resolved.warnings());
        warnings.add("This draft uses a proposed dataset; save the dataset to run and save the report");
        Draft draft = draft(answer, null, proposal, query, compiled);
        warnings.addAll(metrics.check(proposal, query));
        warnings.addAll(draft.warnings());
        return new Draft(null, proposal, query, draft.visual(), draft.title(), draft.explanation(),
                draft.assumptions(), warnings);
    }

    /** The single-step proposal over the best-ranked tables, joined along their foreign keys. */
    private Outcome<Draft> proposeWithForeignKeys(AppUser user, long workspaceId, String question, String context,
                                                  List<String> words, AskHints hints, Plans plans,
                                                  List<Candidate> shortlist, String note) {
        Map<Long, TableInfo> infos = new LinkedHashMap<>();
        List<Map<String, Object>> data = new ArrayList<>();
        for (Candidate c : shortlist) {
            TableInfo info = catalog.table(c.id()).orElseThrow();
            infos.put(c.id(), info);
        }
        for (Candidate c : shortlist) {
            data.add(tableData(c, infos.get(c.id()), plans.table(c.id()), infos.keySet(), words,
                    hints.columnsOf(c.id())));
        }
        String message = context + "Question: " + question + "\n\n"
                + PromptData.block("candidate_tables", data, json);
        LocalDate today = LocalDate.now(clock);
        RepairLoop.Request request = new RepairLoop.Request(user.username(), Feature.ASK,
                AskPrompts.proposalSystem(today), message, "report_draft_with_dataset", AskPrompts.PROPOSAL_SCHEMA,
                Map.of("candidateTables", infos.keySet().stream().toList()), settings.repairRounds(),
                "The AI assistant could not propose a valid dataset and query");
        MetricCheck.Gate metrics = new MetricCheck.Gate(MetricCheck.metrics(hints.terms()));
        return RepairLoop.run(ai, request, answer -> {
            DatasetRequest requested = proposal(answer.path("dataset"), workspaceId, infos, plans, answer);
            Resolved resolved = resolver.resolve(requested);
            checkJoins(resolved);
            return proposed(user, workspaceId, answer, requested, resolved, plans, today, List.of(note), metrics);
        });
    }

    private Map<String, Object> tableData(Candidate c, TableInfo info, TableAccessPlan plan, Set<Long> shortlisted,
                                          List<String> words, Set<String> glossaryColumns) {
        Set<String> hidden = new HashSet<>(plan.hiddenColumns());
        Set<String> masked = new HashSet<>();
        plan.columns().stream().filter(PlannedColumn::masked).forEach(col -> masked.add(col.name()));
        TableKnowledge known = knowledge == null ? null : knowledge.table(info.id());
        boolean rowLimited = !plan.rowFilters().isEmpty();
        List<ColumnInfo> visible = info.columns().stream().filter(col -> !hidden.contains(col.name())).toList();
        List<ColumnInfo> chosen = visible.stream()
                .sorted(Comparator.comparingInt((ColumnInfo col) -> priority(col, info, words, glossaryColumns)))
                .limit(settings.maxColumnsPerTable()).toList();
        Set<String> chosenNames = new HashSet<>();
        chosen.forEach(col -> chosenNames.add(col.name()));
        List<Map<String, Object>> columns = new ArrayList<>();
        for (ColumnInfo col : visible) {
            if (!chosenNames.contains(col.name())) {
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
            if (glossaryColumns.contains(col.name())) {
                column.put("glossaryTerm", true);
            }
            KnowledgeData.column(column, known == null ? null : known.column(col.name()),
                    masked.contains(col.name()), rowLimited);
            columns.add(column);
        }
        List<Map<String, Object>> foreignKeys = new ArrayList<>();
        for (Relationship r : catalog.relationships(info.id())) {
            if (r.direction() == Direction.OUTGOING && shortlisted.contains(r.otherTableId())) {
                foreignKeys.add(Map.of("columns", r.joinColumns().stream().map(JoinColumn::parentColumn).toList(),
                        "referencesTableId", r.otherTableId(),
                        "referencesColumns", r.joinColumns().stream().map(JoinColumn::childColumn).toList()));
            }
        }
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("tableId", info.id());
        table.put("schema", info.schema());
        table.put("table", info.name());
        table.put("objectType", info.objectType());
        if (c.comment() != null) {
            table.put("comment", PromptData.cap(c.comment(), 500));
        }
        boolean aiUsable = known == null ? !"REJECTED".equals(c.aiStatus()) : known.aiUsable(c.aiStatus());
        if (c.aiDescription() != null && aiUsable) {
            table.put("aiDescription", PromptData.cap(c.aiDescription(), 500));
        }
        if (info.rowEstimate() != null) {
            table.put("rowEstimate", info.rowEstimate());
        }
        KnowledgeData.table(table, known);
        if (visible.size() > columns.size()) {
            table.put("columnsNotShown", visible.size() - columns.size());
        }
        table.put("columns", columns);
        if (!foreignKeys.isEmpty()) {
            table.put("foreignKeys", foreignKeys);
        }
        return table;
    }

    /** Columns mapped to a glossary term of the question and columns named like a question word first, then keys. */
    private static int priority(ColumnInfo column, TableInfo info, List<String> words, Set<String> glossaryColumns) {
        if (glossaryColumns.contains(column.name()) || words.stream().anyMatch(w -> QuestionWords.matches(column.name(), w))) {
            return 0;
        }
        return info.keyColumns().contains(column.name()) ? 1 : 2;
    }

    private DatasetRequest proposal(JsonNode node, long workspaceId, Map<Long, TableInfo> infos, Plans plans,
                                    JsonNode answer) {
        if (!node.isObject()) {
            throw new Invalid("\"dataset\" must be an object with name, tables and fields");
        }
        Map<String, Long> aliases = new HashMap<>();
        List<TableRequest> tables = new ArrayList<>();
        for (JsonNode t : node.path("tables")) {
            long tableId = t.path("tableId").asLong(0);
            if (!infos.containsKey(tableId)) {
                throw new Invalid("tableId " + tableId + " is not one of the candidate tables " + infos.keySet());
            }
            String alias = blankToNull(t.path("alias").asString(null));
            String parent = blankToNull(t.path("parentAlias").asString(null));
            List<JoinColumn> joinColumns = new ArrayList<>();
            for (JsonNode jc : t.path("joinColumns")) {
                joinColumns.add(new JoinColumn(jc.path("parentColumn").asString(null),
                        jc.path("childColumn").asString(null)));
            }
            JoinType joinType = null;
            Cardinality cardinality = null;
            if (parent != null && !joinColumns.isEmpty() && aliases.containsKey(parent)
                    && !linked(aliases.get(parent), tableId)) {
                joinType = JoinType.LEFT;
                cardinality = Cardinality.MANY_TO_ONE;
            }
            tables.add(new TableRequest(alias, tableId, parent, joinType, cardinality,
                    joinColumns.isEmpty() ? null : joinColumns));
            if (alias != null) {
                aliases.put(alias, tableId);
            }
        }
        if (tables.isEmpty()) {
            throw new Invalid("The dataset needs at least one table");
        }
        return withFields(node, workspaceId, tables, aliases, plans, answer);
    }

    /** The dataset request with the given tables and the answer's fields, name and description. */
    private DatasetRequest withFields(JsonNode node, long workspaceId, List<TableRequest> tables,
                                      Map<String, Long> aliases, Plans plans, JsonNode answer) {
        List<FieldRequest> fields = new ArrayList<>();
        for (JsonNode f : node.path("fields")) {
            String alias = f.path("tableAlias").asString(null);
            String column = f.path("column").asString(null);
            Long tableId = aliases.get(alias);
            if (tableId != null && column != null && plans.table(tableId).hiddenColumns().contains(column)) {
                throw new Invalid("Column '" + DatasetResolver.shorten(column) + "' is not available; use only the "
                        + "columns listed");
            }
            fields.add(new FieldRequest(blankToNull(f.path("name").asString(null)), alias, column,
                    blankToNull(f.path("label").asString(null)), null, enumOrNull(FieldRole.class, f.path("role")),
                    enumOrNull(Aggregation.class, f.path("aggregation")), null));
        }
        if (fields.isEmpty()) {
            throw new Invalid("The dataset needs the fields the query uses");
        }
        String name = blankToNull(node.path("name").asString(null));
        if (name == null) {
            name = "AI: " + PromptData.cap(text(answer, "title", 100), 100);
        }
        return new DatasetRequest(workspaceId, PromptData.cap(name, 110),
                blankToNull(PromptData.cap(node.path("description").asString(null), 1900)), tables, fields);
    }

    /**
     * The proposal with every table alias and field name spelled out as the resolver chose them, so the query's
     * field names match and the proposal can be sent unchanged to {@code POST /api/datasets}.
     */
    static DatasetRequest withResolvedNames(DatasetRequest proposal, Resolved resolved) {
        List<TableRequest> tables = new ArrayList<>();
        for (int i = 0; i < proposal.tables().size(); i++) {
            TableRequest t = proposal.tables().get(i);
            tables.add(new TableRequest(resolved.tables().get(i).alias(), t.tableId(), t.parentAlias(), t.joinType(),
                    t.cardinality(), t.joinColumns()));
        }
        List<FieldRequest> fields = new ArrayList<>();
        for (int i = 0; i < proposal.fields().size(); i++) {
            FieldRequest f = proposal.fields().get(i);
            fields.add(new FieldRequest(resolved.fields().get(i).name(), f.tableAlias(), f.column(), f.label(),
                    f.description(), f.role(), f.aggregation(), f.format()));
        }
        return new DatasetRequest(proposal.workspaceId(), proposal.name(), proposal.description(), List.copyOf(tables),
                List.copyOf(fields));
    }

    /** True when a foreign key links the two tables (either way). */
    private boolean linked(long parentTableId, long childTableId) {
        return catalog.relationships(parentTableId).stream().anyMatch(r -> r.otherTableId() == childTableId);
    }

    /** Hand-declared joins are allowed only between tables that no foreign key links. */
    private void checkJoins(Resolved resolved) {
        Map<String, DatasetTable> byAlias = new HashMap<>();
        resolved.tables().forEach(t -> byAlias.put(t.alias(), t));
        for (DatasetTable t : resolved.tables()) {
            if (t.relationship() == com.easybi.dataset.DatasetModel.Relationship.MANUAL && linked(byAlias.get(t.parentAlias()).tableId(), t.tableId())) {
                throw new Invalid("Table '" + t.alias() + "' must join along its foreign key with '"
                        + t.parentAlias() + "'; leave out joinColumns or use the key's columns");
            }
        }
    }

    // ---- shared -----------------------------------------------------------------------------------------------

    private Draft draft(JsonNode answer, Dataset dataset, DatasetRequest proposal, QueryDefinition query,
                        Compiled compiled) {
        List<String> warnings = new ArrayList<>(compiled.warnings());
        String title = text(answer, "title", 200);
        VisualSpec visual = visual(answer.path("visual"), title, query, compiled, warnings);
        List<String> assumptions = new ArrayList<>();
        for (JsonNode a : answer.path("assumptions")) {
            if (a.isString() && !a.asString().isBlank() && assumptions.size() < 10) {
                assumptions.add(PromptData.cap(a.asString().trim(), 300));
            }
        }
        return new Draft(dataset, proposal, query, visual, title, text(answer, "explanation", 2000),
                List.copyOf(assumptions), warnings);
    }

    /** The query part of the answer, tidied (empty optional values dropped) and read as a definition. */
    QueryDefinition parseQuery(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new Invalid("\"query\" must be a JSON object");
        }
        ObjectNode query = (ObjectNode) node.deepCopy();
        query.remove("datasetId");
        // Models often send one sort (or filter, ...) as an object where a list belongs: read it as a list of one.
        for (String list : List.of("dimensions", "measures", "filters", "sort", "calculatedFields", "having")) {
            if (query.path(list) instanceof ObjectNode one) {
                query.putArray(list).add(one);
            }
        }
        for (JsonNode d : query.path("dimensions")) {
            if (d instanceof ObjectNode o && blankOrNone(o.path("timeGrain"))) {
                o.remove("timeGrain");
            }
        }
        for (JsonNode m : query.path("measures")) {
            if (m instanceof ObjectNode o) {
                if (blankOrNone(o.path("field"))) {
                    o.remove("field");
                }
                // NONE is what an aggregate formula needs, and what no aggregation means for any field.
                if (blankOrNone(o.path("aggregation"))) {
                    o.remove("aggregation");
                }
                JsonNode modifier = o.path("modifier");
                if (modifier.isNull() || modifier.isObject() && blankOrNone(modifier.path("type"))
                        || modifier.isString() && blankOrNone(modifier)) {
                    o.remove("modifier");
                }
            }
        }
        for (JsonNode h : query.path("having")) {
            if (h instanceof ObjectNode o && blankOrNone(o.path("aggregation"))) {
                o.remove("aggregation");
            }
        }
        for (String optional : List.of("calculatedFields", "having", "topN", "sort")) {
            if (query.path(optional).isNull()) {
                query.remove(optional);
            }
        }
        if (query.path("topN") instanceof ObjectNode top && blankOrNone(top.path("aggregation"))) {
            top.remove("aggregation");
        }
        if (query.path("limit").isNull() || query.path("limit").isNumber() && query.path("limit").asInt() <= 0) {
            query.remove("limit");
        }
        try {
            return json.treeToValue(query, QueryDefinition.class);
        } catch (JacksonException e) {
            throw new Invalid("The query does not match EasyBi's query format: "
                    + PromptData.cap(e.getOriginalMessage(), 300));
        }
    }

    private static boolean blankOrNone(JsonNode value) {
        return value.isNull() || value.isString() && (value.asString().isBlank()
                || "NONE".equalsIgnoreCase(value.asString()));
    }

    /** The visual type when valid (else one that suits the query) and simple scalar options only. */
    static VisualSpec visual(JsonNode node, String title, QueryDefinition query, Compiled compiled,
                             List<String> warnings) {
        VisualType type = null;
        String requested = node.path("type").isString() ? node.path("type").asString().trim()
                .toUpperCase(Locale.ROOT) : null;
        if (requested != null) {
            try {
                type = VisualType.valueOf(requested);
            } catch (IllegalArgumentException e) {
                warnings.add("The suggested chart type was not recognised; a default was chosen");
            }
        }
        if (type == null) {
            type = defaultVisual(query, compiled);
        }
        Map<String, Object> options = new LinkedHashMap<>();
        JsonNode given = node.path("options");
        if (given.isObject()) {
            for (var entry : given.properties()) {
                JsonNode v = entry.getValue();
                if (options.size() >= 20 || !OPTION_KEY.matcher(entry.getKey()).matches()) {
                    continue;
                }
                if (v.isString()) {
                    options.put(entry.getKey(), PromptData.cap(v.asString(), 200));
                } else if (v.isBoolean()) {
                    options.put(entry.getKey(), v.asBoolean());
                } else if (v.isNumber()) {
                    options.put(entry.getKey(), v.numberValue());
                }
            }
        }
        if (!options.containsKey("title") && title != null && !title.isEmpty()) {
            options.put("title", title);
        }
        return new VisualSpec(type, options);
    }

    static VisualType defaultVisual(QueryDefinition query, Compiled compiled) {
        if (query.dimensions().isEmpty() && query.measures().size() == 1) {
            return VisualType.KPI;
        }
        if (query.measures().isEmpty()) {
            return VisualType.TABLE;
        }
        boolean time = query.dimensions().stream().anyMatch(d -> d.timeGrain() != null)
                || compiled.columns().stream().anyMatch(c -> c.dataType().temporal()
                && c.role() == FieldRole.DIMENSION);
        return time ? VisualType.LINE : VisualType.BAR;
    }

    private AskResponse respond(AppUser user, Outcome<Draft> outcome, boolean run) {
        return respond(user, outcome, run, null);
    }

    private AskResponse respond(AppUser user, Outcome<Draft> outcome, boolean run, AskApi.AgentTrace trace) {
        Draft d = outcome.value();
        List<String> warnings = new ArrayList<>(d.warnings());
        QueryResult result = null;
        if (run && d.dataset() != null) {
            result = queries.execute(user, d.dataset(), d.query(), Origin.AD_HOC, new PlanCache(user));
        } else if (run && d.clarification() == null) {
            warnings.add("The query was not run because its dataset is only proposed");
        }
        return new AskResponse(d.dataset() == null ? null : d.dataset().id(),
                d.dataset() == null ? null : d.dataset().name(), d.proposal(), d.query(), d.visual(), d.title(),
                d.explanation(), d.assumptions(), List.copyOf(warnings), result, outcome.repairs(),
                d.clarification(), trace);
    }

    private static String text(JsonNode answer, String field, int max) {
        JsonNode v = answer.path(field);
        return v.isString() ? PromptData.cap(v.asString().trim(), max) : "";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static <E extends Enum<E>> E enumOrNull(Class<E> type, JsonNode value) {
        if (!value.isString()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.asString().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The caller's access plans, made once per table within one request. */
    private final class Plans {
        private final AppUser user;
        private final Map<Long, TableAccessPlan> plans = new HashMap<>();

        Plans(AppUser user) {
            this.user = user;
        }

        TableAccessPlan table(long tableId) {
            return plans.computeIfAbsent(tableId, id -> planner.plan(user, id));
        }

        Map<String, TableAccessPlan> of(Dataset dataset) {
            Map<String, TableAccessPlan> byAlias = new HashMap<>();
            for (DatasetTable t : dataset.tables()) {
                if (t.active()) {
                    byAlias.put(t.alias(), table(t.tableId()));
                }
            }
            return byAlias;
        }
    }
}
