package com.easybi.ai.eval;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.ask.AskApi.AskRequest;
import com.easybi.ai.ask.AskApi.AgentTrace;
import com.easybi.ai.ask.AskApi.AskResponse;
import com.easybi.ai.ask.AskService;
import com.easybi.ai.ask.CatalogRetriever.Candidate;
import com.easybi.ai.embedding.EmbeddingService;
import com.easybi.ai.eval.EvalApi.ResultView;
import com.easybi.ai.eval.EvalApi.RunRequest;
import com.easybi.ai.eval.EvalApi.RunView;
import com.easybi.ai.eval.EvalScorer.Component;
import com.easybi.ai.eval.EvalScorer.Score;
import com.easybi.ai.eval.GoldSet.Question;
import com.easybi.ai.provider.AiException;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.identity.AppUser;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs a gold set through Ask and scores every answer ({@link EvalScorer}). Each question is asked as the user who
 * started the run, in the run's workspace, with the same retrieval, prompts, repair rounds and security as the
 * interactive Ask (only the per-user rate limit is replaced by the run's own pacing). Per question it records the
 * table recall@k of retrieval, the score of the structured definition, whether the query ran and whether the
 * result passed the gold set's checks. A run records the model, the prompt version and the retrieval settings, so
 * runs can be compared. One run at a time; it can be cancelled between questions.
 */
@Service
public class EvalRunService {

    private static final Logger log = LoggerFactory.getLogger(EvalRunService.class);
    static final int DEFAULT_K = 10;
    static final int MAX_K = 80;
    private static final Set<String> FATAL = Set.of("NOT_CONFIGURED", "PROVIDER_AUTH", "PROVIDER_REJECTED");

    private final JdbcClient jdbc;
    private final GoldSetLoader goldSets;
    private final AskService ask;
    private final EvalDrafts drafts;
    private final AiGateway ai;
    private final EmbeddingService embeddings;
    private final WorkspaceAccess workspaces;
    private final AuditService audit;
    private final EvalProperties properties;
    private final JsonMapper json;
    private final Executor executor;

    public EvalRunService(JdbcClient jdbc, GoldSetLoader goldSets, AskService ask, EvalDrafts drafts, AiGateway ai,
                          EmbeddingService embeddings, WorkspaceAccess workspaces, AuditService audit,
                          EvalProperties properties, JsonMapper json,
                          @Qualifier("applicationTaskExecutor") Executor executor) {
        this.jdbc = jdbc;
        this.goldSets = goldSets;
        this.ask = ask;
        this.drafts = drafts;
        this.ai = ai;
        this.embeddings = embeddings;
        this.workspaces = workspaces;
        this.audit = audit;
        this.properties = properties;
        this.json = json;
        this.executor = executor;
    }

    /** The settings of a run, after defaults. */
    record Options(List<String> questionIds, Integer limit, int k, boolean execute, boolean strictSchema,
                   Boolean agent, boolean examples) {
        Options(List<String> questionIds, Integer limit, int k, boolean execute, boolean strictSchema) {
            this(questionIds, limit, k, execute, strictSchema, null, false);
        }

        Map<String, Object> describe() {
            Map<String, Object> map = new LinkedHashMap<>();
            if (!questionIds.isEmpty()) {
                map.put("questionIds", questionIds);
            }
            if (limit != null) {
                map.put("limit", limit);
            }
            map.put("k", k);
            map.put("execute", execute);
            map.put("strictSchema", strictSchema);
            if (agent != null) {
                map.put("agent", agent);
            }
            if (examples) {
                map.put("examples", true);
            }
            return map;
        }
    }

    /** Starts a run in the background. */
    public RunView start(AppUser user, RunRequest request) {
        Prepared p = prepare(user, request);
        executor.execute(() -> run(p));
        return get(p.runId(), false);
    }

    /** Runs to the end and returns the run (for the command line). */
    public RunView runNow(AppUser user, RunRequest request) {
        Prepared p = prepare(user, request);
        run(p);
        return get(p.runId(), true);
    }

    record Prepared(long runId, AppUser user, long workspaceId, GoldSet goldSet, List<Question> questions,
                    Options options) {
    }

    private Prepared prepare(AppUser user, RunRequest request) {
        ai.requireEnabled(Feature.ASK);
        if (request == null || request.goldSetId() == null || request.workspaceId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Name the gold set (goldSetId) and the workspace "
                    + "(workspaceId) to ask in");
        }
        GoldSet set = goldSets.get(request.goldSetId());
        workspaces.require(user, request.workspaceId(), MemberRole.VIEWER, "Workspace");
        Options options = new Options(request.questionIds() == null ? List.of() : List.copyOf(request.questionIds()),
                request.limit() == null || request.limit() < 1 ? null : request.limit(),
                request.k() == null || request.k() < 1 ? DEFAULT_K : Math.min(request.k(), MAX_K),
                request.execute() == null || request.execute(), Boolean.TRUE.equals(request.strictSchema()),
                request.agent(), Boolean.TRUE.equals(request.examples()));
        List<Question> questions = select(set, options);
        if (questions.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "None of the requested questions is in the gold set");
        }
        long id;
        try {
            id = jdbc.sql("""
                            insert into ai_eval_run (gold_set_id, gold_set_version, status, workspace_id, triggered_by,
                                                     triggered_by_user_id, provider, model, embedding_model,
                                                     prompt_version, options, retrieval_config, total)
                            values (:goldSet, :version, 'RUNNING', :workspace, :by, :userId, :provider, :model,
                                    :embeddingModel, :prompt, cast(:options as jsonb), cast(:retrieval as jsonb),
                                    :total)
                            returning id""")
                    .param("goldSet", set.id()).param("version", set.version())
                    .param("workspace", request.workspaceId()).param("by", user.username())
                    .param("userId", user.id()).param("provider", ai.settings(Feature.ASK).provider().name())
                    .param("model", ai.settings(Feature.ASK).model()).param("embeddingModel", embeddings.model())
                    .param("prompt", ask.promptVersion(options.agent()))
                    .param("options", json.writeValueAsString(withAgent(options)))
                    .param("retrieval", json.writeValueAsString(retrievalConfig()))
                    .param("total", questions.size())
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "An eval run is already running");
        }
        audit.record(user.username(), "AI_EVAL_RUN_STARTED", "AI_EVAL_RUN", id, Map.of("goldSet", set.id(),
                "questions", questions.size(), "model", String.valueOf(ai.settings(Feature.ASK).model())));
        return new Prepared(id, user, request.workspaceId(), set, questions, options);
    }

    /** The run's options with the agent's limits as they apply to this run. */
    private Map<String, Object> withAgent(Options options) {
        Map<String, Object> described = options.describe();
        described.put("agentSettings", ask.agentSettings(options.agent()));
        return described;
    }

    private Map<String, Object> retrievalConfig() {
        Map<String, Object> config = new LinkedHashMap<>(embeddings.retrieval().describe());
        config.put("mode", embeddings.searchable() ? "HYBRID" : "KEYWORD_ONLY");
        config.put("embeddingModel", embeddings.model());
        return config;
    }

    static List<Question> select(GoldSet set, Options options) {
        Set<String> wanted = new HashSet<>(options.questionIds());
        List<Question> chosen = set.questions().stream()
                .filter(q -> wanted.isEmpty() || wanted.contains(q.id())).toList();
        return options.limit() == null ? chosen : chosen.stream().limit(options.limit()).toList();
    }

    void run(Prepared p) {
        String status = "SUCCEEDED";
        String error = null;
        List<ResultView> results = new ArrayList<>();
        try {
            for (int i = 0; i < p.questions().size(); i++) {
                if (cancelRequested(p.runId())) {
                    status = "CANCELLED";
                    break;
                }
                if (i > 0 && properties.questionDelayMillis() > 0) {
                    Thread.sleep(properties.questionDelayMillis());
                }
                ResultView result;
                try {
                    result = evaluate(p, i + 1, p.questions().get(i));
                } catch (AiException e) {
                    if (FATAL.contains(e.reason())) {
                        status = "FAILED";
                        error = "Stopped: " + e.getMessage();
                        break;
                    }
                    throw e;
                }
                results.add(result);
                save(p.runId(), result);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            status = "FAILED";
            error = "Interrupted";
        } catch (RuntimeException e) {
            log.error("Eval run {} failed", p.runId(), e);
            status = "FAILED";
            error = "Unexpected error: " + e.getClass().getSimpleName();
        }
        Map<String, Object> metrics = metrics(results, p.questions());
        jdbc.sql("""
                        update ai_eval_run set status = ?, finished_at = now(), metrics = cast(? as jsonb),
                               last_error = ? where id = ?""")
                .params(status, json.writeValueAsString(metrics), error, p.runId()).update();
        audit.record(p.user().username(), "AI_EVAL_RUN_FINISHED", "AI_EVAL_RUN", p.runId(),
                "FAILED".equals(status) ? AuditService.Outcome.FAILURE : AuditService.Outcome.SUCCESS,
                Map.of("status", status, "questions", results.size(),
                        // null when no question was answered (Map.of refuses nulls)
                        "meanDefinitionScore", Objects.requireNonNullElse(metrics.get("meanDefinitionScore"), 0)));
    }

    /** Asks one question and scores the answer. Provider configuration failures propagate (they end the run). */
    ResultView evaluate(Prepared p, int ordinal, Question q) {
        long start = System.currentTimeMillis();
        Options o = p.options();
        List<String> retrieved = new ArrayList<>();
        Double recall = null;
        try {
            for (Candidate c : ask.retrieve(p.user(), q.question(), o.k())) {
                retrieved.add(c.schema() + "." + c.name());
            }
            recall = EvalScorer.recall(q.expected().tables(), retrieved, o.strictSchema());
        } catch (ApiException e) {
            log.warn("Retrieval failed for eval question {}: {}", q.id(), e.getMessage());
        }
        AskResponse answer;
        try {
            answer = ask.askInBackground(p.user(), new AskRequest(p.workspaceId(), q.question(), null, false),
                    o.agent(), o.examples());
        } catch (AiException e) {
            if (FATAL.contains(e.reason())) {
                throw e;
            }
            return result(ordinal, q, "ERROR", retrieved, recall, null, null, null, false, null, null, null, start,
                    e.getMessage());
        } catch (ApiException e) {
            String outcome = e.status() == HttpStatus.UNPROCESSABLE_ENTITY ? "NO_ANSWER" : "ERROR";
            return result(ordinal, q, outcome, retrieved, recall, null, null, null, false, null, null, null, start,
                    e.getMessage());
        }
        Map<String, Object> draft = new LinkedHashMap<>();
        draft.put("datasetId", answer.datasetId());
        draft.put("proposedDataset", answer.proposedDataset());
        draft.put("query", answer.query());
        draft.put("title", answer.title());
        if (answer.agent() != null) {
            draft.put("agent", answer.agent());
        }
        if (answer.clarification() != null) {
            draft.put("clarification", answer.clarification());
            return withDraft(result(ordinal, q, "CLARIFICATION", retrieved, recall, null, 0.0, Map.of(), false, null, null,
                    answer.repairRounds(), start, null), draft);
        }
        Dataset dataset;
        Score score;
        try {
            dataset = answer.datasetId() != null ? drafts.existing(p.user(), answer.datasetId())
                    : drafts.proposed(p.user(), p.workspaceId(), answer.proposedDataset());
            score = EvalScorer.score(q.expected(), answer.query(), EvalDrafts.shape(dataset), o.strictSchema());
        } catch (ApiException e) {
            return withDraft(result(ordinal, q, "ERROR", retrieved, recall, null, null, null, false, null, null,
                    answer.repairRounds(), start, e.getMessage()), draft);
        }
        Boolean ok = null;
        Boolean matches = null;
        String error = null;
        if (o.execute()) {
            try {
                List<List<Object>> rows = drafts.run(p.user(), dataset, answer.query());
                ok = true;
                matches = EvalScorer.resultMatches(q.result(), rows);
            } catch (ApiException e) {
                ok = false;
                error = "The query did not run: " + e.getMessage();
            }
        }
        return withDraft(result(ordinal, q, "ANSWERED", retrieved, recall, score.tableRecall(),
                score.definitionScore(), components(score), score.exactMatch(), ok, matches, answer.repairRounds(),
                start, error), draft);
    }

    private static Map<String, Object> components(Score score) {
        Map<String, Object> out = new LinkedHashMap<>();
        score.components().forEach((name, c) -> out.put(name, Map.of("expected", c.expected(), "drafted",
                c.drafted(), "matched", c.matched(), "f1", round(c.f1()))));
        return out;
    }

    private static ResultView withDraft(ResultView v, Object draft) {
        return new ResultView(v.ordinal(), v.questionId(), v.question(), v.difficulty(), v.categories(),
                v.outcome(), v.retrievedTables(), v.recallAtK(), v.tableRecall(), v.definitionScore(),
                v.exactMatch(), v.executed(), v.executionOk(), v.resultMatch(), v.repairRounds(), v.millis(),
                v.components(), draft, v.error());
    }

    private static ResultView result(int ordinal, Question q, String outcome, List<String> retrieved, Double recall,
                                  Double tableRecall, Double definition, Map<String, Object> components,
                                  boolean exact, Boolean executionOk, Boolean resultMatch, Integer repairs,
                                  long start, String error) {
        return new ResultView(ordinal, q.id(), q.question(), q.difficulty().name(), q.categories(),
                outcome, List.copyOf(retrieved), round(recall), round(tableRecall), round(definition), exact,
                executionOk != null, executionOk, resultMatch, repairs, System.currentTimeMillis() - start,
                components == null ? Map.of() : components, null, truncate(error));
    }

    private static Double round(Double value) {
        return value == null ? null : Math.round(value * 10_000) / 10_000.0;
    }

    // ---- metrics -----------------------------------------------------------------------------------------------

    /** Aggregate metrics over the results, overall and per difficulty and category. */
    static Map<String, Object> metrics(List<ResultView> results, List<Question> questions) {
        Map<String, Object> metrics = summary(results);
        Map<String, Question> byId = new LinkedHashMap<>();
        questions.forEach(q -> byId.put(q.id(), q));
        metrics.put("byDifficulty", grouped(results, r -> List.of(r.difficulty())));
        metrics.put("byCategory", grouped(results, ResultView::categories));
        metrics.put("resultChecks", results.stream().filter(r -> byId.containsKey(r.questionId())
                && byId.get(r.questionId()).result() != null && r.executed()).count());
        return metrics;
    }

    /** The agent trace of an answered question, while the run is in memory (null otherwise). */
    private static AgentTrace trace(ResultView r) {
        return r.draft() instanceof Map<?, ?> draft && draft.get("agent") instanceof AgentTrace t ? t : null;
    }

    private static Map<String, Object> grouped(List<ResultView> results, Function<ResultView, List<String>> keys) {
        Map<String, List<ResultView>> groups = new java.util.TreeMap<>();
        for (ResultView r : results) {
            for (String key : keys.apply(r)) {
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        groups.forEach((k, v) -> out.put(k, summary(v)));
        return out;
    }

    static Map<String, Object> summary(List<ResultView> results) {
        Map<String, Object> m = new LinkedHashMap<>();
        int n = results.size();
        m.put("questions", n);
        m.put("answered", count(results, r -> "ANSWERED".equals(r.outcome())));
        m.put("clarifications", count(results, r -> "CLARIFICATION".equals(r.outcome())));
        m.put("noAnswer", count(results, r -> "NO_ANSWER".equals(r.outcome())));
        m.put("errors", count(results, r -> "ERROR".equals(r.outcome())));
        m.put("meanRecallAtK", mean(results.stream().map(ResultView::recallAtK).filter(java.util.Objects::nonNull)
                .toList()));
        // Unanswered questions count as 0: the metrics measure the whole gold set, not only the answered part.
        m.put("meanTableRecall", meanOverAll(results, ResultView::tableRecall));
        m.put("meanDefinitionScore", meanOverAll(results, ResultView::definitionScore));
        m.put("exactMatchRate", n == 0 ? 0.0 : round((double) count(results, ResultView::exactMatch) / n));
        long executed = count(results, ResultView::executed);
        m.put("executed", executed);
        m.put("executionSuccessRate", executed == 0 ? null
                : round((double) count(results, r -> Boolean.TRUE.equals(r.executionOk())) / executed));
        List<AgentTrace> traces = results.stream().map(EvalRunService::trace).filter(java.util.Objects::nonNull)
                .toList();
        if (!traces.isEmpty()) {
            m.put("agentAnswers", traces.size());
            m.put("meanModelCalls", mean(traces.stream().map(t -> (double) t.modelCalls()).toList()));
            m.put("meanToolCalls", mean(traces.stream().map(t -> (double) t.steps().stream()
                    .filter(step -> !"FINAL".equals(step.tool())).count()).toList()));
            List<Double> tokens = traces.stream().filter(t -> t.promptTokens() != null)
                    .map(t -> (double) t.promptTokens() + (t.completionTokens() == null ? 0 : t.completionTokens()))
                    .toList();
            if (!tokens.isEmpty()) {
                m.put("meanTokens", Math.round(tokens.stream().mapToDouble(Double::doubleValue).average()
                        .orElse(0)));
            }
        }
        long checked = count(results, r -> r.resultMatch() != null);
        m.put("resultMatchRate", checked == 0 ? null
                : round((double) count(results, r -> Boolean.TRUE.equals(r.resultMatch())) / checked));
        return m;
    }

    private static long count(List<ResultView> results, java.util.function.Predicate<ResultView> test) {
        return results.stream().filter(test).count();
    }

    private static Double mean(List<Double> values) {
        return values.isEmpty() ? null : round(values.stream().mapToDouble(Double::doubleValue).average().orElse(0));
    }

    private static Double meanOverAll(List<ResultView> results, Function<ResultView, Double> value) {
        if (results.isEmpty()) {
            return null;
        }
        return round(results.stream().mapToDouble(r -> value.apply(r) == null ? 0 : value.apply(r)).average()
                .orElse(0));
    }

    // ---- storage -----------------------------------------------------------------------------------------------

    private void save(long runId, ResultView r) {
        jdbc.sql("""
                        insert into ai_eval_result (run_id, ordinal, question_id, question, difficulty, categories,
                                                    outcome, retrieved_tables, recall_at_k, table_recall,
                                                    definition_score, exact_match, executed, execution_ok,
                                                    result_match, repair_rounds, millis, components, draft, error)
                        values (:run, :ordinal, :qid, :question, :difficulty, cast(:categories as jsonb), :outcome,
                                cast(:retrieved as jsonb), :recall, :tableRecall, :definition, :exact, :executed,
                                :ok, :match, :repairs, :millis, cast(:components as jsonb), cast(:draft as jsonb),
                                :error)""")
                .param("run", runId).param("ordinal", r.ordinal()).param("qid", r.questionId())
                .param("question", r.question()).param("difficulty", r.difficulty())
                .param("categories", json.writeValueAsString(r.categories())).param("outcome", r.outcome())
                .param("retrieved", json.writeValueAsString(r.retrievedTables())).param("recall", r.recallAtK())
                .param("tableRecall", r.tableRecall()).param("definition", r.definitionScore())
                .param("exact", r.exactMatch()).param("executed", r.executed()).param("ok", r.executionOk())
                .param("match", r.resultMatch()).param("repairs", r.repairRounds()).param("millis", r.millis())
                .param("components", json.writeValueAsString(r.components()))
                .param("draft", r.draft() == null ? null : json.writeValueAsString(r.draft()))
                .param("error", r.error())
                .update();
        jdbc.sql("update ai_eval_run set processed = processed + 1 where id = ?").param(runId).update();
    }

    private boolean cancelRequested(long runId) {
        return jdbc.sql("select cancel_requested from ai_eval_run where id = ?").param(runId).query(Boolean.class)
                .single();
    }

    public RunView cancel(AppUser user, long runId) {
        RunView run = get(runId, false);
        if (!"RUNNING".equals(run.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "This run is not running");
        }
        jdbc.sql("update ai_eval_run set cancel_requested = true where id = ?").param(runId).update();
        audit.record(user.username(), "AI_EVAL_RUN_CANCELLED", "AI_EVAL_RUN", runId, Map.of());
        return get(runId, false);
    }

    public List<RunView> list(String goldSetId, int limit) {
        return jdbc.sql(SELECT + " where (cast(:goldSet as varchar) is null or gold_set_id = :goldSet) "
                        + "order by id desc limit :limit")
                .param("goldSet", goldSetId).param("limit", Math.clamp(limit, 1, 200))
                .query((rs, i) -> map(rs, null)).list();
    }

    public RunView get(long runId, boolean withResults) {
        List<ResultView> results = withResults ? results(runId) : null;
        return jdbc.sql(SELECT + " where id = :id").param("id", runId).query((rs, i) -> map(rs, results)).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Eval run not found"));
    }

    private List<ResultView> results(long runId) {
        return jdbc.sql("""
                        select ordinal, question_id, question, difficulty, categories::text, outcome,
                               retrieved_tables::text, recall_at_k, table_recall, definition_score, exact_match,
                               executed, execution_ok, result_match, repair_rounds, millis, components::text,
                               draft::text, error
                        from ai_eval_result where run_id = ? order by ordinal""")
                .param(runId)
                .query((rs, i) -> new ResultView(rs.getInt("ordinal"), rs.getString("question_id"),
                        rs.getString("question"), rs.getString("difficulty"), strings(rs.getString("categories")),
                        rs.getString("outcome"), strings(rs.getString("retrieved_tables")),
                        decimal(rs, "recall_at_k"), decimal(rs, "table_recall"), decimal(rs, "definition_score"),
                        rs.getBoolean("exact_match"), rs.getBoolean("executed"),
                        rs.getObject("execution_ok", Boolean.class), rs.getObject("result_match", Boolean.class),
                        rs.getObject("repair_rounds", Integer.class), rs.getObject("millis", Long.class),
                        object(rs.getString("components")),
                        rs.getString("draft") == null ? null : json.readTree(rs.getString("draft")),
                        rs.getString("error")))
                .list();
    }

    private static final String SELECT = """
            select id, gold_set_id, gold_set_version, status, workspace_id, triggered_by, provider, model,
                   embedding_model, prompt_version, options::text as options, retrieval_config::text as retrieval,
                   total, processed, metrics::text as metrics, started_at, finished_at, last_error
            from ai_eval_run""";

    private RunView map(ResultSet rs, List<ResultView> results) throws SQLException {
        return new RunView(rs.getLong("id"), rs.getString("gold_set_id"), rs.getInt("gold_set_version"),
                rs.getString("status"), rs.getObject("workspace_id", Long.class), rs.getString("triggered_by"),
                rs.getString("provider"), rs.getString("model"), rs.getString("embedding_model"),
                rs.getString("prompt_version"), object(rs.getString("options")), object(rs.getString("retrieval")),
                rs.getInt("total"), rs.getInt("processed"),
                rs.getString("metrics") == null ? null : object(rs.getString("metrics")),
                rs.getObject("started_at", OffsetDateTime.class), rs.getObject("finished_at", OffsetDateTime.class),
                rs.getString("last_error"), results);
    }

    private Map<String, Object> object(String text) {
        return json.readValue(text, new TypeReference<LinkedHashMap<String, Object>>() { });
    }

    private List<String> strings(String text) {
        return json.readValue(text, new TypeReference<List<String>>() { });
    }

    private static Double decimal(ResultSet rs, String column) throws SQLException {
        java.math.BigDecimal value = rs.getBigDecimal(column);
        return value == null ? null : value.doubleValue();
    }

    /** A restart stops a running eval; it is marked failed. */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedRuns() {
        int count = jdbc.sql("""
                        update ai_eval_run set status = 'FAILED', finished_at = now(),
                               last_error = 'Interrupted by restart' where status = 'RUNNING'""").update();
        if (count > 0) {
            log.warn("Marked {} interrupted eval run(s) as failed", count);
        }
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
