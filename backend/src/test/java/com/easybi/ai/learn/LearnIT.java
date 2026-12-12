package com.easybi.ai.learn;

import com.easybi.ai.AiIntegrationTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

class LearnIT extends AiIntegrationTest {

    @AfterEach
    void clean() {
        platform.sql("delete from ask_feedback").update();
        platform.sql("delete from ask_example").update();
    }

    private static Map<String, Object> revenueQuery(String from, String to) {
        return Map.of("dimensions", List.of(Map.of("field", "status")),
                "measures", List.of(Map.of("field", "total_amount", "aggregation", "SUM")),
                "filters", List.of(Map.of("field", "order_date", "operator", "BETWEEN", "values", List.of(from, to))));
    }

    private static String revenueAnswer(long datasetId) {
        return """
                {"datasetId": %d,
                 "query": {"dimensions": [{"field": "status"}],
                           "measures": [{"field": "total_amount", "aggregation": "SUM"}],
                           "filters": [{"field": "order_date", "operator": "BETWEEN",
                                        "values": ["2024-01-01", "2024-12-31"]}]},
                 "visual": {"type": "BAR"}, "title": "Revenue by status, 2024",
                 "explanation": "Sums order totals per status for 2024.", "assumptions": []}""".formatted(datasetId);
    }

    private Map<String, Object> ask(String question) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("question", question);
        body.put("run", false);
        return body;
    }

    private String feedbackUri(long conversation, long message) {
        return "/api/conversations/" + conversation + "/messages/" + message + "/feedback";
    }

    @Test
    void usersRateAnswersAndStewardsTurnThemIntoExamples() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(revenueAnswer(dataset));
        Map<String, Object> start = new HashMap<>(ask("Revenue by status in 2024"));
        start.put("datasetId", dataset);
        JsonNode conversation = body(post(analyst, "/api/conversations", start), 201);
        long conversationId = conversation.get("id").asLong();
        long questionId = conversation.get("messages").get(0).get("id").asLong();
        long answerId = conversation.get("messages").get(1).get("id").asLong();

        JsonNode up = body(put(analyst, feedbackUri(conversationId, answerId),
                Map.of("rating", "UP", "reason", "WRONG_JOIN")), 200);
        assertThat(up.get("rating").asString()).isEqualTo("UP");
        assertThat(up.get("reason").isNull()).isTrue();
        JsonNode down = body(put(analyst, feedbackUri(conversationId, answerId),
                Map.of("rating", "DOWN", "reason", "WRONG_FILTER", "comment", " We meant 2023 ")), 200);
        assertThat(down.get("comment").asString()).isEqualTo("We meant 2023");
        JsonNode shown = body(get(analyst, "/api/conversations/" + conversationId), 200).get("messages").get(1);
        assertThat(shown.get("feedback").get("rating").asString()).isEqualTo("DOWN");
        assertThat(shown.get("feedback").get("reason").asString()).isEqualTo("WRONG_FILTER");
        assertThat(platform.sql("select count(*) from ask_feedback").query(Long.class).single()).isEqualTo(1);

        assertThat(put(analyst, feedbackUri(conversationId, questionId), Map.of("rating", "UP"))).hasStatus(400);
        assertThat(put(analyst, feedbackUri(conversationId, answerId), Map.of())).hasStatus(400);
        assertThat(put(analyst, feedbackUri(conversationId, 999_999), Map.of("rating", "UP"))).hasStatus(404);
        MockHttpSession other = member("CONTRIBUTOR", "ANALYST");
        assertThat(put(other, feedbackUri(conversationId, answerId), Map.of("rating", "UP"))).hasStatus(404);

        // Stewards review; analysts cannot.
        assertThat(get(analyst, "/api/knowledge/feedback")).hasStatus(403);
        MockHttpSession steward = member("VIEWER", "DATA_STEWARD");
        JsonNode list = body(get(steward, "/api/knowledge/feedback?status=NEW&rating=DOWN&workspaceId=" + workspace),
                200);
        assertThat(list.get("total").asLong()).isEqualTo(1);
        JsonNode item = list.get("items").get(0);
        long feedbackId = item.get("id").asLong();
        assertThat(item.get("question").asString()).isEqualTo("Revenue by status in 2024");
        assertThat(item.get("answer").get("datasetId").asLong()).isEqualTo(dataset);
        assertThat(item.get("username").asString()).isNotBlank();

        // A wrong answer becomes an example only with its correction, checked as the steward.
        String promote = "/api/knowledge/feedback/" + feedbackId + "/example";
        assertThat(detail(post(admin, promote, Map.of()), 400)).contains("corrected query");
        assertThat(post(admin, promote, Map.of("query", Map.of("dimensions", List.of(Map.of("field", "nope"))))))
                .hasStatus(400);
        JsonNode promoted = body(post(admin, promote, Map.of("query", revenueQuery("2023-01-01", "2023-12-31"),
                "question", "Revenue by status in 2023", "note", "The year was wrong")), 201);
        assertThat(promoted.get("status").asString()).isEqualTo("REVIEWED");
        long exampleId = promoted.get("exampleId").asLong();
        assertThat(detail(post(admin, promote, Map.of("query", revenueQuery("2023-01-01", "2023-12-31"))), 409))
                .contains("already example");
        assertThat(countAudit("ASK_FEEDBACK_PROMOTED", feedbackId)).isEqualTo(1);

        JsonNode example = body(get(steward, "/api/knowledge/examples/" + exampleId), 200);
        assertThat(example.get("question").asString()).isEqualTo("Revenue by status in 2023");
        assertThat(example.get("source").asString()).isEqualTo("FEEDBACK");
        assertThat(example.get("feedbackId").asLong()).isEqualTo(feedbackId);
        assertThat(example.get("filterValues").asBoolean()).isTrue();
        assertThat(example.get("tables").toString()).contains("sales.sales_order", "sales.customer");
        assertThat(example.get("answer").get("query").get("filters").toString()).contains("2023-01-01");
        assertThat(example.get("note").asString()).isEqualTo("The year was wrong");

        // The rating can be withdrawn while it is not an example; this one is.
        assertThat(delete(analyst, feedbackUri(conversationId, answerId))).hasStatus(204);
        assertThat(platform.sql("select count(*) from ask_feedback").query(Long.class).single()).isEqualTo(1);

        // Reviewing another rating without making an example.
        answer(revenueAnswer(dataset));
        JsonNode next = body(post(analyst, "/api/conversations/" + conversationId + "/messages",
                Map.of("question", "and by month?")), 200);
        long secondAnswer = next.get("messages").get(3).get("id").asLong();
        body(put(analyst, feedbackUri(conversationId, secondAnswer), Map.of("rating", "UP")), 200);
        long secondId = platform.sql("select id from ask_feedback where message_id = ?").param(secondAnswer)
                .query(Long.class).single();
        JsonNode reviewed = body(post(steward, "/api/knowledge/feedback/" + secondId + "/review",
                Map.of("note", "Fine")), 200);
        assertThat(reviewed.get("status").asString()).isEqualTo("REVIEWED");
        assertThat(reviewed.get("reviewNote").asString()).isEqualTo("Fine");
        assertThat(body(get(steward, "/api/knowledge/feedback/" + secondId), 200).get("rating").asString())
                .isEqualTo("UP");
        assertThat(get(steward, "/api/knowledge/feedback/999999")).hasStatus(404);
        assertThat(delete(analyst, feedbackUri(conversationId, secondAnswer))).hasStatus(204);
        assertThat(get(steward, "/api/knowledge/feedback/" + secondId)).hasStatus(404);
    }

    @Test
    void askShowsCloseExamplesOnlyToCallersWhoMayReadThem() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        assertThat(post(admin, "/api/knowledge/examples", Map.of("workspaceId", workspace,
                "question", "Revenue by status", "query", revenueQuery("2023-01-01", "2023-12-31"))))
                .hasStatus(400);
        JsonNode created = body(post(admin, "/api/knowledge/examples", Map.of("workspaceId", workspace,
                "question", "Total revenue by order status for 2023", "datasetId", dataset,
                "query", revenueQuery("2023-01-01", "2023-12-31"), "note", "Revenue is total_amount")), 201);
        long exampleId = created.get("id").asLong();
        assertThat(created.get("source").asString()).isEqualTo("MANUAL");
        assertThat(created.get("answer").get("datasetName").asString()).startsWith("Orders");

        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(revenueAnswer(dataset));
        body(post(analyst, "/api/ai/ask", ask("revenue by order status for 2024")), 200);
        String sent = everythingSent();
        assertThat(sent).contains("<data name=\"examples\">", "Total revenue by order status for 2023");
        assertThat(platform.sql("select used_count from ask_example where id = ?").param(exampleId)
                .query(Integer.class).single()).isEqualTo(1);

        // An unrelated question gets no example.
        STUB.reset();
        STUB.fallback(AiIntegrationTest::defaultReply);
        answer(revenueAnswer(dataset));
        post(analyst, "/api/ai/ask", ask("how many products per category"));
        assertThat(everythingSent()).doesNotContain("<data name=\"examples\">");

        // Not for a caller who cannot see a column it uses.
        columnPolicy("sales", "sales_order", "status", "MASK_FULL");
        STUB.reset();
        STUB.fallback(AiIntegrationTest::defaultReply);
        answer(revenueAnswer(dataset));
        post(analyst, "/api/ai/ask", ask("revenue by order status for 2024"));
        assertThat(everythingSent()).doesNotContain("<data name=\"examples\">");
        platform.sql("delete from column_policy").update();

        // Not when it holds values and the caller's rows are filtered.
        rowPolicy("sales", "sales_order", "status", attribute(unique("region")));
        STUB.reset();
        STUB.fallback(AiIntegrationTest::defaultReply);
        answer(revenueAnswer(dataset));
        post(analyst, "/api/ai/ask", ask("revenue by order status for 2024"));
        assertThat(everythingSent()).doesNotContain("<data name=\"examples\">");
        platform.sql("delete from row_policy").update();

        // Retired examples are kept but not shown; edits are audited.
        MockHttpSession steward = member("VIEWER", "DATA_STEWARD");
        JsonNode retired = body(mvc.patch().uri("/api/knowledge/examples/" + exampleId).session(steward)
                .with(csrf()).contentType("application/json").content(json.writeValueAsString(Map.of("status", "RETIRED",
                        "question", "Order revenue per status in 2023", "note", "old")))
                .exchange(), 200);
        assertThat(retired.get("status").asString()).isEqualTo("RETIRED");
        assertThat(retired.get("question").asString()).isEqualTo("Order revenue per status in 2023");
        assertThat(platform.sql("select words from ask_example where id = ?").param(exampleId).query(String.class)
                .single()).isEqualTo("order revenue statu 2023");
        STUB.reset();
        STUB.fallback(AiIntegrationTest::defaultReply);
        answer(revenueAnswer(dataset));
        post(analyst, "/api/ai/ask", ask("revenue by order status for 2024"));
        assertThat(everythingSent()).doesNotContain("<data name=\"examples\">");

        JsonNode list = body(get(steward, "/api/knowledge/examples?status=RETIRED&q=revenue&workspaceId=" + workspace),
                200);
        assertThat(list.get("total").asLong()).isEqualTo(1);
        assertThat(get(analyst, "/api/knowledge/examples")).hasStatus(403);
        assertThat(countAudit("ASK_EXAMPLE_UPDATED", exampleId)).isEqualTo(1);
        assertThat(delete(steward, "/api/knowledge/examples/" + exampleId)).hasStatus(204);
        assertThat(get(steward, "/api/knowledge/examples/" + exampleId)).hasStatus(404);
    }
}
