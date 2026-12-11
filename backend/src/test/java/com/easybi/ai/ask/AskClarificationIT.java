package com.easybi.ai.ask;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import com.easybi.graph.sync.GraphSyncService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

/**
 * Ask clarification end to end: two equally short verified join paths make Ask ask back; the clarification is
 * stored in the conversation, the user answers it by id and option, the planner uses exactly that path, the answer
 * is stored in the same conversation, later questions do not ask again, and the history shows it all after a
 * reload. The model is the stub server; its answers are scripted.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AskClarificationIT extends AiIntegrationTest {

    @BeforeAll
    void createFixture() {
        sourceFixture.execute("""
                drop schema if exists graphclarify cascade;
                create schema graphclarify;
                create table graphclarify.harbour (id int primary key, port_name text);
                create table graphclarify.voyage (id int primary key,
                    from_harbour_id int references graphclarify.harbour (id),
                    to_harbour_id int references graphclarify.harbour (id), cargo int);
                insert into graphclarify.harbour values (1, 'Oslo'), (2, 'Kiel');
                insert into graphclarify.voyage values (1, 1, 2, 10), (2, 1, 2, 5), (3, 2, 1, 7);
                """);
    }

    @Autowired
    GraphSyncService graph;

    /** The graph projection has the fixture's relationships (a sync started with the context may have timed out). */
    @BeforeEach
    void graphHasTheFixture() {
        graph.rebuildNow("test");
    }

    @AfterAll
    void dropFixture() {
        sourceFixture.execute("drop schema if exists graphclarify cascade");
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    /** The model's answer: voyages and harbours, cargo summed by port name. */
    private String proposal() {
        long voyage = tableId("graphclarify", "voyage");
        long harbour = tableId("graphclarify", "harbour");
        return """
                {"dataset": {"name": "Cargo", "description": "d",
                   "tables": [{"alias": "v", "tableId": %d}, {"alias": "h", "tableId": %d}],
                   "fields": [{"name": "port", "tableAlias": "h", "column": "port_name", "label": "Port",
                               "role": "DIMENSION", "aggregation": "NONE"},
                              {"name": "cargo", "tableAlias": "v", "column": "cargo", "label": "Cargo",
                               "role": "MEASURE", "aggregation": "SUM"}]},
                 "query": {"dimensions": [{"field": "port"}], "measures": [{"field": "cargo", "aggregation": "SUM"}],
                           "sort": [{"field": "port"}]},
                 "visual": {"type": "BAR"}, "title": "Cargo by port", "explanation": "e", "assumptions": []}"""
                .formatted(voyage, harbour);
    }

    /**
     * The model always proposes voyages and harbours (picking both when the table list step comes first); the
     * embeddings get the default answer. Clears what was sent so far.
     */
    private void modelProposes() {
        String draft = proposal();
        String pick = StubAiServer.chat("{\"tableIds\": [%d, %d]}".formatted(tableId("graphclarify", "voyage"),
                tableId("graphclarify", "harbour")));
        STUB.reset();
        STUB.fallback(r -> r.path().endsWith("/embeddings") ? defaultReply(r)
                : r.body().contains("table_selection") ? Reply.ok(pick) : Reply.ok(StubAiServer.chat(draft)));
    }

    /** The messages of the last request that proposed tables and fields. */
    private String proposalSent() {
        String last = null;
        for (StubAiServer.Received r : STUB.received()) {
            if (r.body().contains("candidate_tables")) {
                last = json.readTree(r.body()).get("messages").get(1).get("content").asString();
            }
        }
        assertThat(last).as("a proposal was asked for").isNotNull();
        return last;
    }

    private static int optionWith(JsonNode clarification, String text) {
        JsonNode options = clarification.get("options");
        for (int i = 0; i < options.size(); i++) {
            if (options.get(i).asString().contains(text)) {
                return i;
            }
        }
        throw new AssertionError("no option with " + text + " in " + options);
    }

    private static String joinColumn(JsonNode answer) {
        JsonNode tables = answer.get("proposedDataset").get("tables");
        return tables.get(1).get("joinColumns").get(0).get("parentColumn").asString();
    }

    @Test
    void aClarificationIsStoredAnsweredByIdAndNotAskedAgain() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        modelProposes();
        JsonNode created = body(post(analyst, "/api/conversations",
                Map.of("workspaceId", workspace, "question", "Cargo per harbour voyage")), 201);
        long id = created.get("id").asLong();
        JsonNode clarification = created.get("messages").get(1).get("answer").get("clarification");
        assertThat(clarification.get("question").asString()).contains("more than one way");
        assertThat(clarification.get("options")).hasSize(2);
        assertThat(clarification.has("paths")).as("the verified paths stay on the server").isFalse();
        long clarificationId = clarification.get("id").asLong();

        // Stored: it is there after a reload.
        JsonNode reloaded = body(get(analyst, "/api/conversations/" + id), 200);
        assertThat(reloaded.get("messages").get(1).get("answer").get("clarification").get("id").asLong())
                .isEqualTo(clarificationId);
        int to = optionWith(clarification, "to_harbour_id");

        // Wrong choices are refused before the model is asked.
        STUB.reset();
        assertThat(post(analyst, "/api/conversations/" + id + "/messages",
                Map.of("clarificationId", clarificationId, "choice", 2))).hasStatus(400);
        assertThat(post(analyst, "/api/conversations/" + id + "/messages",
                Map.of("clarificationId", clarificationId))).hasStatus(400);
        MockHttpSession other = member("CONTRIBUTOR", "ANALYST");
        assertThat(post(other, "/api/conversations/" + id + "/messages",
                Map.of("clarificationId", clarificationId, "choice", to))).hasStatus(404);
        assertThat(post(analyst, "/api/ai/ask", Map.of("clarificationId", clarificationId, "choice", to)))
                .as("a conversation's clarification is answered in the conversation").hasStatus(404);
        modelProposes();
        long otherConversation = body(post(analyst, "/api/conversations",
                Map.of("workspaceId", workspace, "question", "Cargo per harbour voyage")), 201).get("id").asLong();
        assertThat(post(analyst, "/api/conversations/" + otherConversation + "/messages",
                Map.of("clarificationId", clarificationId, "choice", to))).hasStatus(404);

        // The choice: the question is asked again and the planner uses exactly the chosen path.
        modelProposes();
        JsonNode chosen = body(post(analyst, "/api/conversations/" + id + "/messages",
                Map.of("clarificationId", clarificationId, "choice", to, "question", "ignored")), 200);
        JsonNode messages = chosen.get("messages");
        assertThat(messages).hasSize(4);
        assertThat(messages.get(2).get("role").asString()).isEqualTo("USER");
        assertThat(messages.get(2).get("question").asString()).isEqualTo("Cargo per harbour voyage");
        assertThat(messages.get(2).get("clarificationId").asLong()).isEqualTo(clarificationId);
        assertThat(messages.get(2).get("choice").asString()).isEqualTo(clarification.get("options").get(to)
                .asString());
        JsonNode answer = messages.get(3).get("answer");
        assertThat(answer.get("clarification").isNull()).isTrue();
        assertThat(joinColumn(answer)).isEqualTo("to_harbour_id");
        String sent = proposalSent();
        assertThat(sent).contains("<data name=\"chosen_joins\">").contains("to_harbour_id")
                .contains("Question: Cargo per harbour voyage").doesNotContain("ignored");

        // The answer runs over the chosen path, as the analyst, through the secured query engine.
        long dataset = createDataset(analyst, json.convertValue(answer.get("proposedDataset"), Map.class));
        @SuppressWarnings("unchecked")
        Map<String, Object> query = new HashMap<>(json.convertValue(answer.get("query"), Map.class));
        query.put("datasetId", dataset);
        assertThat(rows(body(post(analyst, "/api/query", query), 200)))
                .containsExactly(List.of("Kiel", "15"), List.of("Oslo", "7"));

        // A later question in the same conversation keeps the choice instead of asking again.
        modelProposes();
        JsonNode followUp = body(post(analyst, "/api/conversations/" + id + "/messages",
                Map.of("question", "And cargo per harbour again?")), 200);
        JsonNode last = followUp.get("messages").get(5).get("answer");
        assertThat(last.get("clarification").isNull()).isTrue();
        assertThat(joinColumn(last)).isEqualTo("to_harbour_id");

        // The history after a reload: question, clarification, choice, answer, follow-up, answer.
        JsonNode history = body(get(analyst, "/api/conversations/" + id), 200).get("messages");
        assertThat(history).hasSize(6);
        assertThat(history.get(1).get("answer").get("clarification").get("options")).hasSize(2);
        assertThat(history.get(2).get("choice").asString()).contains("to_harbour_id");
        assertThat(joinColumn(history.get(3).get("answer"))).isEqualTo("to_harbour_id");
        assertThat(platform.sql("select chosen from ask_clarification where id = ?").param(clarificationId)
                .query(Integer.class).single()).isEqualTo(to);
    }

    @Test
    void theSidePanelAnswersItsOwnClarificationByIdToo() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        modelProposes();
        JsonNode draft = body(post(analyst, "/api/ai/ask",
                Map.of("workspaceId", workspace, "question", "Cargo per harbour voyage")), 200);
        JsonNode clarification = draft.get("clarification");
        long clarificationId = clarification.get("id").asLong();
        int from = optionWith(clarification, "from_harbour_id");

        MockHttpSession other = member("CONTRIBUTOR", "ANALYST");
        assertThat(post(other, "/api/ai/ask", Map.of("clarificationId", clarificationId, "choice", from)))
                .hasStatus(404);
        assertThat(post(analyst, "/api/ai/ask", Map.of("clarificationId", clarificationId, "choice", -1)))
                .hasStatus(400);

        modelProposes();
        JsonNode answer = body(post(analyst, "/api/ai/ask",
                Map.of("clarificationId", clarificationId, "choice", from)), 200);
        assertThat(answer.get("clarification").isNull()).isTrue();
        assertThat(joinColumn(answer)).isEqualTo("from_harbour_id");
    }
}
