package com.easybi.ai.learn;

import com.easybi.access.AccessPlanner;
import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.ai.PromptData;
import com.easybi.ai.ask.QuestionWords;
import com.easybi.ai.embedding.EmbeddingService.QuestionVector;
import com.easybi.ai.learn.ExampleFootprint.ColumnRef;
import com.easybi.ai.learn.LearnApi.ExampleAnswer;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetApi.DatasetRequest;
import com.easybi.dataset.DatasetApi.TableRequest;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.knowledge.KnowledgeProperties;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The verified examples Ask shows the model for a question: the closest active ones (embedding similarity of the
 * questions when both are embedded with the same model, else the share of keywords in common), and only those the
 * caller may read in full. An example on a dataset needs that dataset to be readable in the workspace asked in; an
 * example on a proposed dataset needs every table to be readable. Either way no column it uses may be hidden or
 * masked for the caller, and one with literal values is not shown to a caller with a row policy on its tables
 * (the values could name rows they cannot see).
 */
@Component
public class AskExamples {

    /** Examples considered per question, most used first. */
    static final int POOL = 500;
    static final int MAX_PROMPT_CHARS = 4_000;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final DatasetService datasets;
    private final AccessPlanner planner;
    private final KnowledgeProperties properties;

    public AskExamples(JdbcClient jdbc, JsonMapper json, DatasetService datasets, AccessPlanner planner,
                       KnowledgeProperties properties) {
        this.jdbc = jdbc;
        this.json = json;
        this.datasets = datasets;
        this.planner = planner;
        this.properties = properties;
    }

    record Stored(long id, long workspaceId, String question, List<String> words, ExampleAnswer answer,
                  Long datasetId, List<Long> tableIds, List<ColumnRef> columns, boolean filterValues, String model,
                  float[] embedding) {
    }

    record Scored(Stored example, double score) {
    }

    /** The examples for the prompt (question, answer), best first; empty when none is close enough or allowed. */
    public List<Map<String, Object>> forQuestion(AppUser user, long workspaceId, String question,
                                                 Supplier<Optional<QuestionVector>> vector) {
        if (properties.exampleMax() == 0) {
            return List.of();
        }
        List<Stored> pool = jdbc.sql("""
                        select id, workspace_id, question, words, answer::text as answer_text, dataset_id, table_ids,
                               columns::text as columns_text, has_filter_values, embedding_model, embedding
                        from ask_example
                        where status = 'ACTIVE'
                          and ((answer ->> 'datasetId') is null or (dataset_id is not null and workspace_id = :ws))
                        order by used_count desc, id desc limit :pool""")
                .param("ws", workspaceId).param("pool", POOL).query(this::stored).list();
        if (pool.isEmpty()) {
            return List.of();
        }
        List<String> words = QuestionWords.of(question);
        Optional<QuestionVector> q = pool.stream().anyMatch(e -> e.model() != null) ? vector.get() : Optional.empty();
        List<Scored> close = new ArrayList<>();
        for (Stored e : pool) {
            double overlap = overlap(words, e.words());
            double similarity = q.filter(v -> v.model().equals(e.model()) && e.embedding() != null
                    && e.embedding().length == v.vector().length).map(v -> cosine(v.vector(), e.embedding()))
                    .orElse(0.0);
            if (similarity >= properties.exampleMinSimilarity() || overlap >= properties.exampleMinWordOverlap()) {
                close.add(new Scored(e, Math.max(similarity, overlap)));
            }
        }
        close.sort(Comparator.comparingDouble(Scored::score).reversed());
        Map<Long, TableAccessPlan> plans = new HashMap<>();
        List<Map<String, Object>> chosen = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (Scored s : close) {
            if (chosen.size() >= properties.exampleMax()) {
                break;
            }
            if (!allowed(user, s.example(), plans)) {
                continue;
            }
            Map<String, Object> data = promptData(s.example());
            if (json.writeValueAsString(data).length() <= MAX_PROMPT_CHARS) {
                chosen.add(data);
                ids.add(s.example().id());
            }
        }
        if (!ids.isEmpty()) {
            jdbc.sql("update ask_example set used_count = used_count + 1, last_used_at = now() where id in (:ids)")
                    .param("ids", ids).update();
        }
        return chosen;
    }

    /** Whether the caller may read everything the example uses. */
    boolean allowed(AppUser user, Stored e, Map<Long, TableAccessPlan> plans) {
        if (e.datasetId() != null) {
            try {
                datasets.readable(user, e.datasetId());
            } catch (ApiException ex) {
                return false;
            }
        }
        for (Long tableId : e.tableIds()) {
            TableAccessPlan plan;
            try {
                plan = plans.computeIfAbsent(tableId, id -> planner.plan(user, id));
            } catch (ApiException ex) {
                return false;
            }
            if (plan.noRows() || e.filterValues() && !plan.rowFilters().isEmpty()) {
                return false;
            }
        }
        for (ColumnRef c : e.columns()) {
            TableAccessPlan plan = plans.get(c.tableId());
            if (plan == null || plan.hiddenColumns().contains(c.column())) {
                return false;
            }
            boolean visible = false;
            for (PlannedColumn col : plan.columns()) {
                if (col.name().equals(c.column())) {
                    visible = col.action() == null;
                    break;
                }
            }
            if (!visible) {
                return false;
            }
        }
        return true;
    }

    /** The example as the model sees it: the question, the dataset (by id and name) or the proposed tables, the query. */
    Map<String, Object> promptData(Stored e) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("question", PromptData.cap(e.question(), AskExampleService.MAX_QUESTION));
        ExampleAnswer a = e.answer();
        if (a.datasetId() != null) {
            data.put("datasetId", a.datasetId());
            data.put("datasetName", a.datasetName());
        } else if (a.proposedDataset() != null) {
            DatasetRequest p = a.proposedDataset();
            Map<Long, String> names = tableNames(p);
            List<Map<String, Object>> tables = new ArrayList<>();
            for (TableRequest t : p.tables()) {
                Map<String, Object> table = new LinkedHashMap<>();
                table.put("alias", t.alias());
                table.put("table", names.getOrDefault(t.tableId(), String.valueOf(t.tableId())));
                table.put("tableId", t.tableId());
                if (t.parentAlias() != null) {
                    table.put("joinedTo", t.parentAlias());
                    table.put("joinType", t.joinType());
                    table.put("on", t.joinColumns());
                }
                tables.add(table);
            }
            Map<String, Object> dataset = new LinkedHashMap<>();
            dataset.put("tables", tables);
            dataset.put("fields", p.fields());
            if (p.calculatedFields() != null && !p.calculatedFields().isEmpty()) {
                dataset.put("calculatedFields", p.calculatedFields());
            }
            data.put("dataset", dataset);
        }
        data.put("query", a.query());
        if (a.title() != null) {
            data.put("title", a.title());
        }
        return data;
    }

    private Map<Long, String> tableNames(DatasetRequest p) {
        Set<Long> ids = new HashSet<>();
        for (TableRequest t : p.tables()) {
            if (t.tableId() != null) {
                ids.add(t.tableId());
            }
        }
        Map<Long, String> names = new HashMap<>();
        if (!ids.isEmpty()) {
            jdbc.sql("""
                            select t.id, s.name || '.' || t.name as name from bi_table t
                            join bi_schema s on s.id = t.schema_id where t.id in (:ids)""")
                    .param("ids", ids).query(rs -> {
                        names.put(rs.getLong("id"), rs.getString("name"));
                    });
        }
        return names;
    }

    /** Keywords of the question found in the example's (as prefixes either way), over the larger keyword count. */
    static double overlap(List<String> question, List<String> example) {
        if (question.isEmpty() || example.isEmpty()) {
            return 0.0;
        }
        int common = 0;
        for (String w : question) {
            for (String x : example) {
                if (w.startsWith(x) || x.startsWith(w)) {
                    common++;
                    break;
                }
            }
        }
        return (double) common / Math.max(question.size(), example.size());
    }

    static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0.0 : dot / Math.sqrt(na * nb);
    }

    private Stored stored(ResultSet rs, int i) throws SQLException {
        Array tables = rs.getArray("table_ids");
        List<Long> tableIds = new ArrayList<>();
        if (tables != null) {
            for (Object o : (Object[]) tables.getArray()) {
                tableIds.add(((Number) o).longValue());
            }
        }
        float[] embedding = null;
        Array vector = rs.getArray("embedding");
        if (vector != null) {
            Object[] values = (Object[]) vector.getArray();
            embedding = new float[values.length];
            for (int k = 0; k < values.length; k++) {
                embedding[k] = ((Number) values[k]).floatValue();
            }
        }
        String words = rs.getString("words");
        return new Stored(rs.getLong("id"), rs.getLong("workspace_id"), rs.getString("question"),
                words == null || words.isBlank() ? List.of() : List.of(words.split(" ")),
                json.readValue(rs.getString("answer_text"), ExampleAnswer.class),
                (Long) rs.getObject("dataset_id"), tableIds,
                json.readValue(rs.getString("columns_text"), new TypeReference<List<ColumnRef>>() { }),
                rs.getBoolean("has_filter_values"), rs.getString("embedding_model"), embedding);
    }
}
