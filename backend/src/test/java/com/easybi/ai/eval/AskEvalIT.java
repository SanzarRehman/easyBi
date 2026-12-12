package com.easybi.ai.eval;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * The eval harness end to end: the fixture gold set is asked through Ask (two-step proposals, verified joins,
 * repairs, clarifications) against the stub AI, scored and executed. The run is written to {@code target/eval/}.
 * {@code ./mvnw -Peval verify} runs only this test.
 */
class AskEvalIT extends AiIntegrationTest {

    static final String GOLD_SET = "fixture_sales.v1";

    private String orders() {
        return """
                {"alias": "orders", "tableId": %d}""".formatted(tableId("sales", "sales_order"));
    }

    private String ordersAndCustomers() {
        return orders() + """
                , {"alias": "customer", "tableId": %d}""".formatted(tableId("sales", "customer"));
    }

    private static final String FIELDS = """
            {"name": "status", "tableAlias": "orders", "column": "status"},
            {"name": "total_amount", "tableAlias": "orders", "column": "total_amount", "aggregation": "SUM"},
            {"name": "order_date", "tableAlias": "orders", "column": "order_date"},
            {"name": "order_id", "tableAlias": "orders", "column": "id"}""";

    private static final String REGION = """
            , {"name": "region", "tableAlias": "customer", "column": "region"}""";

    private static String proposal(String tables, String fields, String query) {
        return """
                {"dataset": {"name": "Orders", "tables": [%s], "fields": [%s]},
                 "query": %s, "visual": {"type": "TABLE"}, "title": "t", "explanation": "e", "assumptions": []}"""
                .formatted(tables, fields, query);
    }

    /** The model's answers, by question (the stub matches the question in the request). */
    private Map<String, String> answers() {
        Map<String, String> a = new LinkedHashMap<>();
        a.put("How many orders are there?", proposal(orders(), FIELDS, """
                {"measures": [{"aggregation": "COUNT"}]}"""));
        a.put("Order count by status", proposal(orders(), FIELDS, """
                {"dimensions": [{"field": "status"}], "measures": [{"aggregation": "COUNT"}]}"""));
        a.put("Revenue by customer region", proposal(ordersAndCustomers(), FIELDS + REGION, """
                {"dimensions": [{"field": "region"}], "measures": [{"field": "total_amount", "aggregation": "SUM"}]}"""));
        a.put("Which status has the highest revenue?", proposal(orders(), FIELDS, """
                {"dimensions": [{"field": "status"}], "measures": [{"field": "total_amount", "aggregation": "SUM"}],
                 "topN": {"field": "total_amount", "aggregation": "SUM", "n": 1, "direction": "TOP"}}"""));
        a.put("Share of revenue per status", proposal(orders(), FIELDS, """
                {"dimensions": [{"field": "status"}],
                 "measures": [{"field": "total_amount", "aggregation": "SUM",
                               "modifier": {"type": "PERCENT_OF_TOTAL"}}]}"""));
        a.put("Order count per region, only regions with more than 4 orders", proposal(ordersAndCustomers(),
                FIELDS + REGION, """
                {"dimensions": [{"field": "region"}], "measures": [{"aggregation": "COUNT"}],
                 "having": [{"field": "row_count", "operator": "GT", "values": [4]}]}"""));
        a.put("Average revenue per order in each region", proposal(ordersAndCustomers(), FIELDS + REGION, """
                {"dimensions": [{"field": "region"}],
                 "calculatedFields": [{"name": "avg_revenue", "expression": "SUM([total_amount]) / COUNT([order_id])"}],
                 "measures": [{"field": "avg_revenue", "aggregation": "NONE"}]}"""));
        // Imperfect on purpose: by year instead of by month.
        a.put("Completed orders per month", proposal(orders(), FIELDS, """
                {"dimensions": [{"field": "order_date", "timeGrain": "YEAR"}], "measures": [{"aggregation": "COUNT"}],
                 "filters": [{"field": "status", "operator": "EQ", "values": ["COMPLETED"]}]}"""));
        a.put("Quantity transferred per warehouse", proposal("""
                {"alias": "t", "tableId": %d}, {"alias": "w", "tableId": %d}""".formatted(
                tableId("inventory", "transfer"), tableId("inventory", "warehouse")), """
                {"name": "warehouse", "tableAlias": "w", "column": "name"},
                {"name": "quantity", "tableAlias": "t", "column": "quantity", "aggregation": "SUM"}""", """
                {"dimensions": [{"field": "warehouse"}], "measures": [{"field": "quantity", "aggregation": "SUM"}]}"""));
        return a;
    }

    /** The first answer to the HAVING question names a result column that does not exist: it must be repaired. */
    private static final String BROKEN_HAVING = "\"field\": \"row_count\", \"operator\": \"GT\"";

    private void modelAnswers(Map<String, String> answers) {
        String pick = StubAiServer.chat("{\"tableIds\": [%d, %d, %d, %d]}".formatted(
                tableId("sales", "sales_order"), tableId("sales", "customer"), tableId("inventory", "transfer"),
                tableId("inventory", "warehouse")));
        STUB.fallback(r -> {
            if (!r.path().endsWith("/chat/completions")) {
                return defaultReply(r);
            }
            if (r.body().contains("table_list")) {
                return Reply.ok(pick);
            }
            String question = null;
            for (String q : answers.keySet()) {
                if (r.body().contains(q) && (question == null || q.length() > question.length())) {
                    question = q;
                }
            }
            if (question == null) {
                return Reply.ok(StubAiServer.chat("I would rather talk about the weather."));
            }
            String answer = answers.get(question);
            if (answer.contains(BROKEN_HAVING) && !r.body().contains("errors (path is inside")) {
                answer = answer.replace(BROKEN_HAVING, "\"field\": \"orders__sum\", \"operator\": \"GT\"");
            }
            return Reply.ok(StubAiServer.chat(answer));
        });
    }

    private JsonNode finished(long runId) {
        long until = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < until) {
            JsonNode run = body(get(admin, "/api/ai/eval/runs/" + runId), 200);
            if (!"RUNNING".equals(run.get("status").asString())) {
                return run;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("eval run " + runId + " did not finish");
    }

    private JsonNode run(Map<String, Object> request) {
        JsonNode started = body(post(admin, "/api/ai/eval/runs", request), 202);
        assertThat(started.get("status").asString()).isEqualTo("RUNNING");
        return finished(started.get("id").asLong());
    }

    private static Map<String, JsonNode> byQuestion(JsonNode run) {
        Map<String, JsonNode> results = new HashMap<>();
        run.get("results").forEach(r -> results.put(r.get("questionId").asString(), r));
        return results;
    }

    private void report(JsonNode run) throws IOException {
        Path dir = Path.of("target", "eval");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(GOLD_SET + ".json"),
                json.writerWithDefaultPrettyPrinter().writeValueAsString(run));
    }

    @Test
    void theFixtureGoldSetIsAskedScoredAndExecuted() throws IOException {
        modelAnswers(answers());
        JsonNode run = run(Map.of("goldSetId", GOLD_SET, "workspaceId", workspace));
        report(run);

        assertThat(run.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(run.get("total").asInt()).isEqualTo(10);
        assertThat(run.get("processed").asInt()).isEqualTo(10);
        assertThat(run.get("goldSetVersion").asInt()).isEqualTo(1);
        assertThat(run.get("provider").asString()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(run.get("model").asString()).isEqualTo("stub-model");
        assertThat(run.get("embeddingModel").asString()).isEqualTo("stub-embed");
        assertThat(run.get("promptVersion").asString()).isEqualTo("ask-3");
        assertThat(run.get("retrievalConfig").get("mode").asString()).isEqualTo("KEYWORD_ONLY");
        assertThat(run.get("options").get("k").asInt()).isEqualTo(10);
        assertThat(run.get("options").get("execute").asBoolean()).isTrue();

        Map<String, JsonNode> results = byQuestion(run);
        for (String id : List.of("f1", "f2", "f3", "f4", "f5", "f6", "f7")) {
            JsonNode r = results.get(id);
            assertThat(r.get("outcome").asString()).as(id + ": " + r).isEqualTo("ANSWERED");
            assertThat(r.get("exactMatch").asBoolean()).as(id + ": " + r).isTrue();
            assertThat(r.get("definitionScore").asDouble()).as(id).isEqualTo(1.0);
            assertThat(r.get("tableRecall").asDouble()).as(id).isEqualTo(1.0);
            assertThat(r.get("executionOk").asBoolean()).as(id + ": " + r.get("error")).isTrue();
            assertThat(r.get("resultMatch").asBoolean()).as(id).isTrue();
        }
        assertThat(results.get("f6").get("repairRounds").asInt()).as("the HAVING answer was repaired").isEqualTo(1);
        assertThat(results.get("f7").get("draft").get("query").get("calculatedFields")).hasSize(1);
        assertThat(results.get("f4").get("components").get("topN").get("f1").asDouble()).isEqualTo(1.0);

        JsonNode partial = results.get("f8");
        assertThat(partial.get("outcome").asString()).isEqualTo("ANSWERED");
        assertThat(partial.get("exactMatch").asBoolean()).isFalse();
        assertThat(partial.get("definitionScore").asDouble()).isCloseTo(2.0 / 3, within(1e-3));
        assertThat(partial.get("components").get("dimensions").get("matched").asInt()).isZero();
        assertThat(partial.get("executionOk").asBoolean()).isTrue();
        assertThat(partial.get("resultMatch").isNull()).isTrue();

        assertThat(results.get("f9").get("outcome").asString()).isIn("NO_ANSWER", "ERROR");
        assertThat(results.get("f9").get("definitionScore").isNull()).isTrue();
        JsonNode clarification = results.get("f10");
        assertThat(clarification.get("outcome").asString()).isEqualTo("CLARIFICATION");
        assertThat(clarification.get("draft").get("clarification").get("options")).hasSize(2);

        JsonNode m = run.get("metrics");
        assertThat(m.get("questions").asInt()).isEqualTo(10);
        assertThat(m.get("answered").asInt()).isEqualTo(8);
        assertThat(m.get("clarifications").asInt()).isEqualTo(1);
        assertThat(m.get("exactMatchRate").asDouble()).isEqualTo(0.7);
        assertThat(m.get("executed").asInt()).isEqualTo(8);
        assertThat(m.get("executionSuccessRate").asDouble()).isEqualTo(1.0);
        assertThat(m.get("resultMatchRate").asDouble()).isEqualTo(1.0);
        assertThat(m.get("resultChecks").asInt()).isEqualTo(7);
        assertThat(m.get("meanRecallAtK").asDouble()).isGreaterThan(0.5);
        assertThat(m.get("byDifficulty").get("HARD").get("questions").asInt()).isEqualTo(3);
        assertThat(m.get("byCategory").get("having").get("exactMatchRate").asDouble()).isEqualTo(1.0);
        assertThat(results.get("f1").get("retrievedTables").toString()).contains("sales.sales_order");

        // The repair round told the model exactly what was wrong, machine-readably.
        String repair = STUB.received().stream().map(StubAiServer.Received::body)
                .filter(b -> b.contains("errors (path is inside")).findFirst().orElseThrow();
        assertThat(repair).contains("having[0]").contains("orders__sum").contains("code");
        // Proposals are executed through the secured engine and audited, not saved.
        assertThat(platform.sql("select count(*) from audit_event where action = 'AI_EVAL_QUERY'")
                .query(Long.class).single()).isPositive();

        JsonNode list = body(get(admin, "/api/ai/eval/runs?goldSetId=" + GOLD_SET + "&limit=5"), 200);
        assertThat(list.get(0).get("id").asLong()).isEqualTo(run.get("id").asLong());
        assertThat(list.get(0).has("results")).isTrue();
        assertThat(detail(post(admin, "/api/ai/eval/runs/" + run.get("id").asLong() + "/cancel", Map.of()), 409))
                .contains("not running");
    }

    @Test
    void anExistingDatasetIsUsedAndScoredByItsFields() {
        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Orders"),
                "tables", List.of(Map.of("alias", "orders", "tableId", tableId("sales", "sales_order")),
                        Map.of("alias", "customer", "tableId", tableId("sales", "customer"),
                                "parentAlias", "orders"))));
        JsonNode fields = body(get(admin, "/api/datasets/" + dataset), 200).get("fields");
        String region = null;
        for (JsonNode f : fields) {
            if (f.get("column").asString().equals("region")) {
                region = f.get("name").asString();
            }
        }
        String answer = """
                {"datasetId": %d, "query": {"dimensions": [{"field": "%s"}],
                 "measures": [{"field": "total_amount", "aggregation": "SUM"}]},
                 "visual": {"type": "BAR"}, "title": "Revenue by region", "explanation": "e", "assumptions": []}"""
                .formatted(dataset, region);
        STUB.fallback(r -> r.path().endsWith("/chat/completions") ? Reply.ok(StubAiServer.chat(answer))
                : defaultReply(r));

        JsonNode run = run(Map.of("goldSetId", GOLD_SET, "workspaceId", workspace, "questionIds", List.of("f3"),
                "k", 5, "strictSchema", true));
        assertThat(run.get("status").asString()).isEqualTo("SUCCEEDED");
        JsonNode r = run.get("results").get(0);
        assertThat(r.get("outcome").asString()).isEqualTo("ANSWERED");
        assertThat(r.get("draft").get("datasetId").asLong()).isEqualTo(dataset);
        assertThat(r.get("exactMatch").asBoolean()).as(r.toString()).isTrue();
        assertThat(r.get("resultMatch").asBoolean()).isTrue();
        assertThat(run.get("options").get("strictSchema").asBoolean()).isTrue();
        assertThat(run.get("options").get("questionIds").get(0).asString()).isEqualTo("f3");
    }

    @Test
    void runsAreForAdministratorsAndCheckTheirInput() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        assertThat(post(analyst, "/api/ai/eval/runs", Map.of("goldSetId", GOLD_SET, "workspaceId", workspace)))
                .hasStatus(403);
        assertThat(get(analyst, "/api/ai/eval/gold-sets")).hasStatus(403);

        JsonNode sets = body(get(admin, "/api/ai/eval/gold-sets"), 200);
        List<String> ids = new ArrayList<>();
        sets.forEach(s -> ids.add(s.get("id").asString()));
        assertThat(ids).contains("bpa_final_1.v1", GOLD_SET);
        JsonNode bpa = body(get(admin, "/api/ai/eval/gold-sets/bpa_final_1.v1"), 200);
        assertThat(bpa.get("questions").size()).isBetween(50, 100);
        assertThat(get(admin, "/api/ai/eval/gold-sets/nope.v1")).hasStatus(404);

        assertThat(post(admin, "/api/ai/eval/runs", Map.of("goldSetId", "nope.v1", "workspaceId", workspace)))
                .hasStatus(404);
        assertThat(detail(post(admin, "/api/ai/eval/runs", Map.of("goldSetId", GOLD_SET)), 400))
                .contains("workspaceId");
        assertThat(detail(post(admin, "/api/ai/eval/runs", Map.of("goldSetId", GOLD_SET, "workspaceId", workspace,
                "questionIds", List.of("zz"))), 400)).contains("None of the requested questions");
        assertThat(get(admin, "/api/ai/eval/runs/99999999")).hasStatus(404);
    }

    @Test
    void badProviderCredentialsStopTheRun() {
        STUB.fallback(r -> r.path().endsWith("/chat/completions")
                ? Reply.status(401, "{\"error\":{\"message\":\"bad key stub-key-123\"}}") : defaultReply(r));
        JsonNode run = run(Map.of("goldSetId", GOLD_SET, "workspaceId", workspace, "questionIds",
                List.of("f1", "f2"), "execute", false));
        assertThat(run.get("status").asString()).isEqualTo("FAILED");
        assertThat(run.get("lastError").asString()).startsWith("Stopped: ").doesNotContain("stub-key-123");
        assertThat(run.get("results")).isEmpty();
        assertThat(run.get("metrics").get("questions").asInt()).isZero();
        // A run stopped before any answer has no mean score; it is still audited as a failure.
        assertThat(finishedAudit(run.get("id").asLong())).isEqualTo("FAILURE");
    }

    /** The outcome of the run's AI_EVAL_RUN_FINISHED event, waiting briefly: it is written after the status. */
    private String finishedAudit(long runId) {
        for (int i = 0; i < 50; i++) {
            List<String> outcome = platform.sql("select outcome from audit_event where action = 'AI_EVAL_RUN_FINISHED'"
                    + " and object_id = ?").param(String.valueOf(runId)).query(String.class).list();
            if (!outcome.isEmpty()) {
                return outcome.getFirst();
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return null;
    }
}
