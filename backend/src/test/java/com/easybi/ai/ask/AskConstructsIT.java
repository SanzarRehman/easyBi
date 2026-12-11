package com.easybi.ai.ask;

import com.easybi.ai.AiIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Ask drafts with calculated fields, measure modifiers, HAVING and top N (prompt version ask-2). */
class AskConstructsIT extends AiIntegrationTest {

    private long dataset() {
        return createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Orders"),
                "tables", List.of(Map.of("alias", "orders", "tableId", tableId("sales", "sales_order"))),
                "fields", List.of(
                        Map.of("name", "status", "tableAlias", "orders", "column", "status"),
                        Map.of("name", "total_amount", "tableAlias", "orders", "column", "total_amount",
                                "role", "MEASURE", "aggregation", "SUM"),
                        Map.of("name", "order_id", "tableAlias", "orders", "column", "id"))));
    }

    private static String answer(long dataset, String query) {
        return """
                {"datasetId": %d, "query": %s, "visual": {"type": "TABLE"}, "title": "t", "explanation": "e",
                 "assumptions": []}""".formatted(dataset, query);
    }

    private Map<String, Object> ask(long dataset, String question) {
        return Map.of("workspaceId", workspace, "datasetId", dataset, "question", question, "run", true);
    }

    @Test
    void topNHavingModifiersAndFormulasRun() {
        long dataset = dataset();
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(answer(dataset, """
                {"dimensions": [{"field": "status"}],
                 "calculatedFields": [{"name": "avg_order", "expression": "SUM([total_amount]) / COUNT([order_id])",
                                       "label": "Average order", "format": "CURRENCY"}],
                 "measures": [{"field": "total_amount", "aggregation": "SUM",
                               "modifier": {"type": "PERCENT_OF_TOTAL"}},
                              {"field": "avg_order", "aggregation": "NONE"},
                              {"aggregation": "COUNT"}],
                 "having": [{"field": "row_count", "aggregation": "", "operator": "GTE", "values": [2]}],
                 "topN": {"field": "total_amount", "aggregation": "SUM", "n": 2, "direction": "TOP"},
                 "sort": null}"""));
        JsonNode draft = body(post(analyst, "/api/ai/ask", ask(dataset, "Top 2 statuses by share of revenue")),
                200);
        assertThat(draft.get("repairRounds").asInt()).isZero();
        assertThat(draft.get("query").get("topN").get("n").asInt()).isEqualTo(2);
        assertThat(draft.get("query").get("having").get(0).get("aggregation").isNull()).isTrue();
        assertThat(draft.get("query").get("measures").get(0).get("modifier").get("type").asString())
                .isEqualTo("PERCENT_OF_TOTAL");
        assertThat(draft.get("result").get("rowCount").asInt()).isEqualTo(2);

        String system = sentMessages().getFirst().getFirst();
        assertThat(system).contains("topN").contains("having").contains("calculatedFields").contains("modifier");
    }

    @Test
    void formulaErrorsAreSentBackWithTheirPositionAndExcerpt() {
        long dataset = dataset();
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        String query = """
                {"dimensions": [{"field": "status"}],
                 "calculatedFields": [{"name": "big", "expression": "%s"}],
                 "measures": [{"field": "big", "aggregation": "NONE"}]}""";
        answer(answer(dataset, query.formatted("SUM([total_amount]) * NOPE([order_id])")));
        answer(answer(dataset, query.formatted("SUM([total_amount]) * 2")));
        JsonNode draft = body(post(analyst, "/api/ai/ask", ask(dataset, "Double revenue by status")), 200);
        assertThat(draft.get("repairRounds").asInt()).isEqualTo(1);
        assertThat(draft.get("result").get("rowCount").asInt()).isEqualTo(3);

        String feedback = sentMessages().get(1).getLast();
        assertThat(feedback).contains("errors (path is inside your \"query\"")
                .contains("\"path\":\"calculatedFields[0].expression\"").contains("\"position\":")
                .contains("\"excerpt\":\"N");
    }
}
