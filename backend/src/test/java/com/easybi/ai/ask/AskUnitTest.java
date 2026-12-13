package com.easybi.ai.ask;

import com.easybi.ai.RepairLoop;
import com.easybi.ai.ask.CatalogRetriever.Candidate;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.query.QueryCompiler.Compiled;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.report.ReportApi.VisualType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AskUnitTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void questionWordsDropFillersAndSingularise() {
        assertThat(QuestionWords.of("Show me the total sales by categories for each region in 2024!"))
                .containsExactly("total", "sale", "categor", "region", "2024");
        assertThat(QuestionWords.of(null)).isEmpty();
        assertThat(QuestionWords.of("a b c")).isEmpty();
        assertThat(QuestionWords.matches("orderDate", "date")).isTrue();
        assertThat(QuestionWords.matches("customer_region", "region")).isTrue();
        assertThat(QuestionWords.matches("address", "dress")).isFalse();
        assertThat(QuestionWords.matches(null, "x")).isFalse();
        assertThat(QuestionWords.stem("class")).isEqualTo("class");
    }

    @Test
    void shortlistPrefersTheBestSchemaAndOneTablePerName() {
        List<Candidate> pool = List.of(cand(1, "s01", "orders", 3), cand(2, "s02", "orders", 3),
                cand(3, "s02", "customer", 2), cand(4, "s01", "customer", 1.5), cand(5, "s03", "invoice", 1));
        List<Candidate> picked = CatalogRetriever.pick(pool, 3);
        assertThat(picked).extracting(Candidate::id).containsExactly(1L, 4L, 5L);
        assertThat(CatalogRetriever.pick(List.of(), 3)).isEmpty();
    }

    private static Candidate cand(long id, String schema, String name, double score) {
        return new Candidate(id, schema, name, "TABLE", null, null, "NONE", null, score);
    }

    @Test
    void datasetsScoreByNameDescriptionAndFields() {
        Dataset d = new Dataset(1, 1, "Sales orders", "Revenue per customer", Status.PUBLISHED, 1, List.of(),
                List.of(new DatasetField("region", "o", "region", "Region", null, FieldRole.DIMENSION,
                        Aggregation.NONE, FieldFormat.TEXT, "text")), "a", null, "a", null, null, null);
        assertThat(AskService.score(d, List.of("sale", "region", "revenue", "zebra"))).isEqualTo(3 + 2 + 1);
    }

    @Test
    void visualsAreValidatedAndDefaultedSensibly() {
        Compiled compiled = new Compiled("x", Map.of(), List.of(new ResultColumn("d", "D", FieldRole.DIMENSION,
                DataKind.DATE, FieldFormat.DATE, false, "d", null, null)), List.of(), null, 10, Set.of());
        QueryDefinition byDate = new QueryDefinition(1L, List.of(new Dimension("d", null)),
                List.of(new Measure(null, Aggregation.COUNT)), List.of(), List.of(), null);
        List<String> warnings = new ArrayList<>();
        VisualSpec unknown = AskService.visual(json.readTree("{\"type\": \"HOLOGRAM\", \"options\": {\"title\": "
                + "\"T\", \"bad key!\": 1, \"stacked\": true, \"nested\": {\"x\": 1}, \"n\": 3}}"), "Title", byDate,
                compiled, warnings);
        assertThat(unknown.type()).isEqualTo(VisualType.LINE);
        assertThat(unknown.options()).containsOnlyKeys("title", "stacked", "n");
        assertThat(warnings).hasSize(1);

        VisualSpec pie = AskService.visual(json.readTree("{\"type\": \"pie\"}"), "My title", byDate, compiled,
                new ArrayList<>());
        assertThat(pie.type()).isEqualTo(VisualType.PIE);
        assertThat(pie.options()).containsEntry("title", "My title");

        Compiled none = new Compiled("x", Map.of(), List.of(), List.of(), null, 10, Set.of());
        assertThat(AskService.defaultVisual(new QueryDefinition(1L, List.of(), List.of(new Measure(null, null)),
                List.of(), List.of(), null), none)).isEqualTo(VisualType.KPI);
        assertThat(AskService.defaultVisual(new QueryDefinition(1L, List.of(new Dimension("a", null)), List.of(),
                List.of(), List.of(), null), none)).isEqualTo(VisualType.TABLE);
        assertThat(AskService.defaultVisual(new QueryDefinition(1L, List.of(new Dimension("a", null)),
                List.of(new Measure("b", null)), List.of(), List.of(), null), none)).isEqualTo(VisualType.BAR);
    }

    @Test
    void examplesAreADataBlockAndTheQuestionIsEmbeddedOnce() {
        assertThat(AskPrompts.examples(List.of(), json)).isEmpty();
        assertThat(AskPrompts.examples(List.of(Map.of("question", "Revenue by status")), json))
                .contains("verified", "<data name=\"examples\">", "Revenue by status");
        int[] calls = {0};
        java.util.function.Supplier<String> once = AskService.once(() -> "v" + ++calls[0]);
        assertThat(once.get()).isEqualTo("v1");
        assertThat(once.get()).isEqualTo("v1");
        assertThat(calls[0]).isEqualTo(1);
    }

    @Test
    void queryAnswersAreTidiedBeforeReading() {
        AskService service = new AskService(null, new com.easybi.ai.AiProperties(false, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null), null, null, null, null, null, null, null,
                json, null, null, null, null, null, AgentProperties.defaults(), null, null);
        QueryDefinition q = service.parseQuery(json.readTree("""
                {"datasetId": 99, "dimensions": [{"field": "d", "timeGrain": ""}, {"field": "e", "timeGrain": "NONE"}],
                 "measures": [{"field": "", "aggregation": "COUNT"}], "filters": [], "limit": 0}"""));
        assertThat(q.datasetId()).isNull();
        assertThat(q.dimensions()).allSatisfy(d -> assertThat(d.timeGrain()).isNull());
        assertThat(q.measures().getFirst().field()).isNull();
        assertThat(q.limit()).isNull();
        assertThatThrownBy(() -> service.parseQuery(json.readTree("{\"measures\": [{\"aggregation\": \"MEDIAN\"}]}")))
                .isInstanceOf(RepairLoop.Invalid.class).hasMessageContaining("query format");
        assertThatThrownBy(() -> service.parseQuery(json.readTree("[]"))).isInstanceOf(RepairLoop.Invalid.class);
    }

    @Test
    void newConstructsAreTidiedBeforeReading() {
        AskService service = new AskService(null, new com.easybi.ai.AiProperties(false, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null), null, null, null, null, null, null, null,
                json, null, null, null, null, null, AgentProperties.defaults(), null, null);
        QueryDefinition q = service.parseQuery(json.readTree("""
                {"measures": [{"field": "rev", "aggregation": "NONE", "modifier": {"type": "NONE"}},
                              {"field": "amount", "aggregation": "SUM", "modifier": null},
                              {"field": "amount", "aggregation": "SUM", "modifier": ""},
                              {"field": "amount", "aggregation": "SUM",
                               "modifier": {"type": "RUNNING_TOTAL", "along": "month"}}],
                 "calculatedFields": null, "sort": null,
                 "having": [{"field": "amount", "aggregation": "", "operator": "GT", "values": [5]}],
                 "topN": {"field": "amount", "aggregation": "NONE", "n": 3, "direction": "TOP"}}"""));
        assertThat(q.measures().get(0).aggregation()).isNull();
        assertThat(q.measures().get(0).modifier()).isNull();
        assertThat(q.measures().get(1).modifier()).isNull();
        assertThat(q.measures().get(2).modifier()).isNull();
        assertThat(q.measures().get(3).modifier().type()).isEqualTo(QueryDefinition.ModifierType.RUNNING_TOTAL);
        assertThat(q.having().getFirst().aggregation()).isNull();
        assertThat(q.topN().aggregation()).isNull();
        assertThat(q.topN().n()).isEqualTo(3);
    }

    @Test
    void aSingleObjectWhereAListBelongsIsReadAsAListOfOne() {
        AskService service = new AskService(null, new com.easybi.ai.AiProperties(false, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null), null, null, null, null, null, null, null,
                json, null, null, null, null, null, AgentProperties.defaults(), null, null);
        QueryDefinition q = service.parseQuery(json.readTree("""
                {"dimensions": {"field": "month"}, "measures": {"field": "amount", "aggregation": "SUM"},
                 "filters": {"field": "status", "operator": "EQ", "values": ["CLOSED"]},
                 "sort": {"field": "amount", "direction": "DESC"},
                 "having": {"field": "amount", "aggregation": "SUM", "operator": "GT", "values": [5]}}"""));
        assertThat(q.dimensions()).extracting(QueryDefinition.Dimension::field).containsExactly("month");
        assertThat(q.measures()).extracting(QueryDefinition.Measure::field).containsExactly("amount");
        assertThat(q.filters()).hasSize(1);
        assertThat(q.sort()).extracting(QueryDefinition.Sort::field).containsExactly("amount");
        assertThat(q.having()).hasSize(1);
    }

    @Test
    void datasetsAreFusedByWordsAndMeaning() {
        Dataset a = ds(1, "a");
        Dataset b = ds(2, "b");
        Dataset c = ds(3, "c");
        Dataset d = ds(4, "d");
        var retrieval = com.easybi.ai.embedding.RetrievalProperties.defaults();
        List<Dataset> words = AskService.fuseDatasets(List.of(a, b, c, d), Map.of(1L, 0, 2L, 4, 3L, 1, 4L, 0),
                Map.of(), retrieval, 5);
        assertThat(words).extracting(Dataset::id).containsExactly(2L, 3L);
        List<Dataset> both = AskService.fuseDatasets(List.of(a, b, c, d), Map.of(1L, 0, 2L, 4, 3L, 1, 4L, 0),
                Map.of(3L, 0.9, 4L, 0.8, 1L, 0.2), retrieval, 2);
        assertThat(both).extracting(Dataset::id).containsExactly(3L, 2L);
    }

    private static Dataset ds(long id, String name) {
        return new Dataset(id, 1, name, null, Status.PUBLISHED, 1, List.of(), List.of(), "a", null, "a", null, null,
                null);
    }

    @Test
    void theQuerySchemaTeachesTheNewConstructs() {
        String schema = json.writeValueAsString(AskPrompts.QUERY_SCHEMA);
        assertThat(schema).contains("calculatedFields", "having", "topN", "modifier", "PERCENT_OF_TOTAL", "BOTTOM");
        assertThat(AskService.PROMPT_VERSION).isEqualTo(AskPrompts.VERSION).isEqualTo("ask-5");
        assertThat(AskPrompts.datasetSystem(java.time.LocalDate.of(2026, 1, 2)))
                .contains("topN").contains("having").contains("__");
    }

    @Test
    void schemasOnlyUseTheCommonJsonSchemaSubset() {
        String all = json.writeValueAsString(List.of(AskPrompts.DATASET_ANSWER_SCHEMA, AskPrompts.PROPOSAL_SCHEMA));
        assertThat(all).doesNotContain("anyOf", "oneOf", "$ref", "nullable");
        assertThat(AskPrompts.datasetSystem(java.time.LocalDate.of(2026, 1, 2))).contains("2026-01-02")
                .contains("LAST_12_MONTHS").contains("untrusted DATA");
        assertThat(AskPrompts.proposalSystem(java.time.LocalDate.of(2026, 1, 2))).contains("foreign key");
    }
}
