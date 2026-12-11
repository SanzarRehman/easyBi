package com.easybi.conversation;

import com.easybi.ai.AiIntegrationTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Conversations with the (stubbed) assistant: follow-ups carry earlier questions and queries, never rows. */
class ConversationAiIT extends AiIntegrationTest {

    private static String draft(long datasetId, String dimension) {
        return """
                {"datasetId": %d,
                 "query": {"dimensions": [{"field": "%s"}],
                           "measures": [{"field": "total_amount", "aggregation": "SUM"}]},
                 "visual": {"type": "BAR", "options": {"title": "Revenue"}},
                 "title": "Revenue by %s",
                 "explanation": "Sums order totals.",
                 "assumptions": []}""".formatted(datasetId, dimension, dimension);
    }

    @Test
    void aConversationRemembersEarlierQuestionsButNotTheirRows() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        String first = "What is the revenue by status? " + "x".repeat(100);
        answer(draft(dataset, "status"));

        JsonNode created = body(post(analyst, "/api/conversations",
                Map.of("workspaceId", workspace, "question", first, "datasetId", dataset, "run", true)), 201);
        long id = created.get("id").asLong();
        assertThat(created.get("title").asString()).hasSize(80).endsWith("…");
        assertThat(created.get("messages")).hasSize(2);
        JsonNode reply = created.get("messages").get(1);
        assertThat(reply.get("status").asString()).isEqualTo("SUCCESS");
        assertThat(reply.get("answer").get("title").asString()).isEqualTo("Revenue by status");
        assertThat(reply.get("answer").get("datasetName").asString()).isNotBlank();
        assertThat(reply.get("result").get("rowCount").asInt()).isEqualTo(3);
        String stored = platform.sql("select answer::text from conversation_message where conversation_id = ? "
                + "and role = 'ASSISTANT'").param(id).query(String.class).single();
        assertThat(stored).as("rows are never stored").doesNotContain("rows").doesNotContain("rowCount");

        // The result is attached only to the response that ran it.
        assertThat(body(get(analyst, "/api/conversations/" + id), 200).get("messages").get(1).get("result")
                .isNull()).isTrue();

        STUB.reset();
        answer(draft(dataset, "customer_id"));
        JsonNode followUp = body(post(analyst, "/api/conversations/" + id + "/messages",
                Map.of("question", "And by customer?")), 200);
        assertThat(followUp.get("messages")).hasSize(4);
        assertThat(followUp.get("messages").get(3).get("answer").get("title").asString())
                .isEqualTo("Revenue by customer_id");
        assertThat(followUp.get("messages").get(3).get("result").isNull()).isTrue();
        assertThat(followUp.get("title").asString()).as("the title stays the first question")
                .isEqualTo(created.get("title").asString());

        List<String> messages = sentMessages().getFirst();
        String user = messages.get(1);
        assertThat(user).contains("<data name=\"conversation\">").contains("What is the revenue by status?")
                .contains("\"status\"").contains("Question: And by customer?");
        assertThat(user.indexOf("<data name=\"conversation\">")).isLessThan(user.indexOf("Question: And by"));
        assertThat(everythingSent()).as("no result values go to the model").doesNotContain("rowCount");

        MockHttpSession other = member("CONTRIBUTOR", "ANALYST");
        assertThat(post(other, "/api/conversations/" + id + "/messages", Map.of("question", "Mine now?")))
                .hasStatus(404);
    }

    @Test
    void anUnansweredQuestionIsKeptAsAFailedTurn() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        for (int i = 0; i < 3; i++) {
            answer("Sorry, I would rather talk about the weather.");
        }
        JsonNode created = body(post(analyst, "/api/conversations",
                Map.of("workspaceId", workspace, "question", "Revenue by status", "datasetId", dataset)), 201);
        JsonNode reply = created.get("messages").get(1);
        assertThat(reply.get("status").asString()).isEqualTo("FAILED");
        assertThat(reply.get("error").asString()).contains("could not understand");
        assertThat(reply.get("answer").isNull()).isTrue();

        // Failed turns are not context for the next question.
        STUB.reset();
        answer(draft(dataset, "status"));
        assertThat(post(analyst, "/api/conversations/" + created.get("id").asLong() + "/messages",
                Map.of("question", "Try again"))).hasStatusOk();
        assertThat(sentMessages().getFirst().get(1)).doesNotContain("<data name=\"conversation\">");

        // Bad input is refused before the assistant is asked.
        assertThat(post(analyst, "/api/conversations", Map.of("workspaceId", workspace, "question", " ")))
                .hasStatus(400);
        assertThat(post(analyst, "/api/conversations", Map.of("question", "No workspace"))).hasStatus(400);
        MockHttpSession outsider = member(null, "ANALYST");
        assertThat(post(outsider, "/api/conversations", Map.of("workspaceId", workspace, "question", "Hi?")))
                .hasStatus(404);
        long elsewhere = id(post(admin, "/api/workspaces", Map.of("name", unique("ws"))), 201);
        assertThat(post(admin, "/api/conversations",
                Map.of("workspaceId", elsewhere, "question", "Hi?", "datasetId", dataset))).hasStatus(400);
    }
}
