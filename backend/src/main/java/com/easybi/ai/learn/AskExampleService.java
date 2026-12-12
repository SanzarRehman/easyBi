package com.easybi.ai.learn;

import com.easybi.access.AccessPlanner;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.ai.ask.QuestionWords;
import com.easybi.ai.embedding.EmbeddingService;
import com.easybi.ai.embedding.EmbeddingService.QuestionVector;
import com.easybi.ai.learn.LearnApi.ExampleAnswer;
import com.easybi.ai.learn.LearnApi.ExampleRequest;
import com.easybi.ai.learn.LearnApi.ExampleSource;
import com.easybi.ai.learn.LearnApi.ExampleStatus;
import com.easybi.ai.learn.LearnApi.ExampleUpdate;
import com.easybi.ai.learn.LearnApi.ExampleView;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.common.PageResult;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.dataset.DatasetResolver;
import com.easybi.dataset.DatasetResolver.Resolved;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryCompiler;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryService;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Verified examples: a question and the answer a steward confirmed (from a rated answer) or wrote. Each answer is
 * checked when it is saved, as the steward and with their security: the dataset must be readable and the query must
 * compile, or the proposed dataset must resolve and the query compile against it. What it reads is recorded
 * ({@link ExampleFootprint}) so that Ask shows it only to callers who may read all of it.
 */
@Service
public class AskExampleService {

    static final int MAX_QUESTION = 1000;
    static final int MAX_NOTE = 1000;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DatasetService datasets;
    private final DatasetResolver resolver;
    private final QueryService queries;
    private final AccessPlanner planner;
    private final WorkspaceAccess access;
    private final EmbeddingService embeddings;
    private final AuditService audit;

    public AskExampleService(JdbcClient jdbc, JsonMapper json, DatasetService datasets, DatasetResolver resolver,
                             QueryService queries, AccessPlanner planner, WorkspaceAccess access,
                             EmbeddingService embeddings, AuditService audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.datasets = datasets;
        this.resolver = resolver;
        this.queries = queries;
        this.planner = planner;
        this.access = access;
        this.embeddings = embeddings;
        this.audit = audit;
    }

    /** An answer that was checked, with what it reads. */
    record Checked(ExampleAnswer answer, Long datasetId, ExampleFootprint footprint) {
    }

    @Transactional
    public ExampleView create(AppUser user, ExampleRequest request) {
        if (request == null || request.workspaceId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the workspace of the example (workspaceId)");
        }
        ExampleAnswer answer = new ExampleAnswer(request.datasetId(), null, request.proposedDataset(),
                request.query(), trim(request.title(), 200), null);
        long id = create(user, request.workspaceId(), request.question(), answer, request.note(),
                ExampleSource.MANUAL);
        return get(id);
    }

    /** Checks and stores an example; the question is embedded when embeddings are set up (never an error). */
    public long create(AppUser user, long workspaceId, String question, ExampleAnswer answer, String note,
                ExampleSource source) {
        return create(user, workspaceId, question, answer, note, source, true);
    }

    /**
     * {@code embed=false} stores it without a vector (a dry run, which must not call the model): it is then matched
     * on words only until its question is saved again.
     */
    public long create(AppUser user, long workspaceId, String question, ExampleAnswer answer, String note,
                       ExampleSource source, boolean embed) {
        String q = question(question);
        Checked checked = check(user, workspaceId, answer);
        Optional<QuestionVector> vector = embed ? embeddings.embedQuestion(user.username(), q) : Optional.empty();
        long id = jdbc.sql("""
                        insert into ask_example (workspace_id, question, words, answer, dataset_id, table_ids, columns,
                                                 has_filter_values, note, source, embedding_model, embedding,
                                                 created_by, updated_by)
                        values (:ws, :q, :words, cast(:answer as jsonb), :dataset, :tables, cast(:columns as jsonb),
                                :values, :note, :source, :model, :embedding, :user, :user)
                        returning id""")
                .param("ws", workspaceId).param("q", q).param("words", words(q))
                .param("answer", json.writeValueAsString(checked.answer())).param("dataset", checked.datasetId())
                .param("tables", checked.footprint().tableIds().toArray(Long[]::new))
                .param("columns", json.writeValueAsString(checked.footprint().columns()))
                .param("values", checked.footprint().filterValues()).param("note", trim(note, MAX_NOTE))
                .param("source", source.name()).param("model", vector.map(QuestionVector::model).orElse(null))
                .param("embedding", vector.map(QuestionVector::vector).orElse(null)).param("user", user.username())
                .query(Long.class).single();
        audit.record(user.username(), "ASK_EXAMPLE_CREATED", "ASK_EXAMPLE", id,
                Map.of("source", source.name(), "workspaceId", workspaceId));
        return id;
    }

    /**
     * The answer, checked as {@code user}: an existing dataset of the workspace they may read and a query that
     * compiles on it, or a proposed dataset that resolves and a query that compiles on it with their security.
     */
    Checked check(AppUser user, long workspaceId, ExampleAnswer answer) {
        access.require(user, workspaceId, MemberRole.VIEWER, "Workspace");
        if (answer == null || answer.query() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "An example needs the query of its answer");
        }
        if (answer.datasetId() != null) {
            Dataset dataset = datasets.readable(user, answer.datasetId()).dataset();
            if (dataset.workspaceId() != workspaceId) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "That dataset is not in this workspace");
            }
            QueryDefinition query = answer.query().withDatasetId(dataset.id());
            queries.check(user, query);
            return new Checked(new ExampleAnswer(dataset.id(), dataset.name(), null, query, answer.title(),
                    answer.explanation()), dataset.id(), ExampleFootprint.of(dataset, query));
        }
        DatasetRequest proposal = answer.proposedDataset();
        if (proposal == null || proposal.tables() == null || proposal.tables().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "An example needs a dataset (datasetId) or a proposed "
                    + "dataset (proposedDataset)");
        }
        DatasetRequest scoped = new DatasetRequest(workspaceId,
                proposal.name() == null || proposal.name().isBlank() ? "Example" : proposal.name(),
                proposal.description(), proposal.tables(), proposal.fields(), proposal.calculatedFields());
        Resolved resolved = resolver.resolve(scoped);
        OffsetDateTime now = OffsetDateTime.now();
        Dataset dataset = new Dataset(0, workspaceId, scoped.name(), scoped.description(), Status.DRAFT, 0,
                resolved.tables(), resolved.fields(), user.username(), now, user.username(), now, null, null,
                resolved.calculatedFields());
        Map<String, TableAccessPlan> plans = new HashMap<>();
        for (DatasetTable t : dataset.tables()) {
            if (t.active()) {
                plans.put(t.alias(), planner.plan(user, t.tableId()));
            }
        }
        QueryDefinition query = answer.query().withDatasetId(null);
        QueryCompiler.compile(dataset, plans, query, LocalDate.now());
        return new Checked(new ExampleAnswer(null, null, scoped, query, answer.title(), answer.explanation()), null,
                ExampleFootprint.whole(dataset, query));
    }

    public PageResult<ExampleView> list(Long workspaceId, ExampleStatus status, String q, int page, int size) {
        int s = Math.max(1, Math.min(size, PageResult.MAX_SIZE));
        int p = Math.max(0, page);
        String like = q == null || q.isBlank() ? null : "%" + q.trim().toLowerCase() + "%";
        String where = " " + """
                 where (cast(:ws as bigint) is null or e.workspace_id = :ws)
                   and (cast(:status as varchar) is null or e.status = :status)
                   and (cast(:like as varchar) is null or lower(e.question) like :like)""";
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("ws", workspaceId);
        params.put("status", status == null ? null : status.name());
        params.put("like", like);
        long total = jdbc.sql("select count(*) from ask_example e" + where).params(params).query(Long.class).single();
        List<ExampleView> items = jdbc.sql(SELECT + where + " order by e.updated_at desc, e.id desc limit :limit offset :offset")
                .params(params).param("limit", s).param("offset", (long) p * s).query(this::view).list();
        return new PageResult<>(items, p, s, total);
    }

    public ExampleView get(long id) {
        return jdbc.sql(SELECT + " where e.id = :id").param("id", id).query(this::view).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Example not found"));
    }

    /** A new question is embedded again; a new query is checked again (as the editor). */
    @Transactional
    public ExampleView update(AppUser user, long id, ExampleUpdate update) {
        ExampleView current = get(id);
        if (update == null) {
            return current;
        }
        if (update.query() != null) {
            if (current.stale()) {
                throw new ApiException(HttpStatus.CONFLICT, "The dataset of this example was deleted; retire it or "
                        + "write a new one");
            }
            ExampleAnswer a = current.answer();
            Checked checked = check(user, current.workspaceId(), new ExampleAnswer(a.datasetId(), a.datasetName(),
                    a.proposedDataset(), update.query(), a.title(), a.explanation()));
            jdbc.sql("""
                            update ask_example set answer = cast(:answer as jsonb), table_ids = :tables,
                                   columns = cast(:columns as jsonb), has_filter_values = :values where id = :id""")
                    .param("answer", json.writeValueAsString(checked.answer()))
                    .param("tables", checked.footprint().tableIds().toArray(Long[]::new))
                    .param("columns", json.writeValueAsString(checked.footprint().columns()))
                    .param("values", checked.footprint().filterValues()).param("id", id).update();
        }
        if (update.question() != null) {
            String q = question(update.question());
            Optional<QuestionVector> vector = embeddings.embedQuestion(user.username(), q);
            jdbc.sql("""
                            update ask_example set question = :q, words = :words, embedding_model = :model,
                                   embedding = :embedding where id = :id""")
                    .param("q", q).param("words", words(q)).param("model", vector.map(QuestionVector::model).orElse(null))
                    .param("embedding", vector.map(QuestionVector::vector).orElse(null)).param("id", id).update();
        }
        if (update.note() != null) {
            jdbc.sql("update ask_example set note = ? where id = ?").params(trim(update.note(), MAX_NOTE), id).update();
        }
        if (update.status() != null) {
            jdbc.sql("update ask_example set status = ? where id = ?").params(update.status().name(), id).update();
        }
        jdbc.sql("update ask_example set updated_by = ?, updated_at = now() where id = ?").params(user.username(), id)
                .update();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("question", update.question() != null);
        details.put("query", update.query() != null);
        details.put("note", update.note() != null);
        details.put("status", update.status() == null ? "UNCHANGED" : update.status().name());
        audit.record(user.username(), "ASK_EXAMPLE_UPDATED", "ASK_EXAMPLE", id, details);
        return get(id);
    }

    @Transactional
    public void delete(AppUser user, long id) {
        get(id);
        jdbc.sql("delete from ask_example where id = ?").param(id).update();
        audit.record(user.username(), "ASK_EXAMPLE_DELETED", "ASK_EXAMPLE", id, Map.of());
    }

    static String words(String question) {
        return String.join(" ", QuestionWords.of(question));
    }

    private static String question(String question) {
        String q = question == null ? "" : question.trim();
        if (q.isEmpty() || q.length() > MAX_QUESTION) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Write the question, in at most " + MAX_QUESTION
                    + " characters");
        }
        return q;
    }

    static String trim(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String t = value.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private static final String SELECT = """
            select e.*, e.answer::text as answer_text, w.name as workspace_name,
                   (select f.id from ask_feedback f where f.example_id = e.id order by f.id limit 1) as feedback_id,
                   array(select s.name || '.' || t.name from unnest(e.table_ids) with ordinality u(tid, n)
                         join bi_table t on t.id = u.tid join bi_schema s on s.id = t.schema_id order by u.n) as table_names
            from ask_example e join workspace w on w.id = e.workspace_id""";

    private ExampleView view(ResultSet rs, int i) throws SQLException {
        ExampleAnswer answer = json.readValue(rs.getString("answer_text"), ExampleAnswer.class);
        Array names = rs.getArray("table_names");
        return new ExampleView(rs.getLong("id"), rs.getLong("workspace_id"), rs.getString("workspace_name"),
                rs.getString("question"), answer, names == null ? List.of() : List.of((String[]) names.getArray()),
                rs.getBoolean("has_filter_values"), rs.getString("note"),
                ExampleSource.valueOf(rs.getString("source")), ExampleStatus.valueOf(rs.getString("status")),
                answer.datasetId() != null && rs.getObject("dataset_id") == null,
                rs.getString("embedding_model") != null, rs.getInt("used_count"),
                rs.getObject("last_used_at", OffsetDateTime.class), (Long) rs.getObject("feedback_id"),
                rs.getString("created_by"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getString("updated_by"), rs.getObject("updated_at", OffsetDateTime.class));
    }
}
