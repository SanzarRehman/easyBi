package com.easybi.conversation;

import com.easybi.SemanticTestSupport;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Conversations with the AI assistant off: asking answers 503, the history stays readable and private. */
class ConversationIT extends SemanticTestSupport {

    @Autowired
    ConversationService conversations;

    private long seed(long ownerId, String title, String question) {
        long id = platform.sql("insert into conversation (owner_id, workspace_id, title) values (?, ?, ?) returning id")
                .params(ownerId, workspace, title).query(Long.class).single();
        platform.sql("""
                        insert into conversation_message (conversation_id, role, question, status)
                        values (?, 'USER', ?, 'SUCCESS')""").params(id, question).update();
        platform.sql("""
                        insert into conversation_message (conversation_id, role, answer, status)
                        values (?, 'ASSISTANT', cast(? as jsonb), 'SUCCESS')""")
                .params(id, """
                        {"datasetId": 5, "datasetName": "Orders", "query": {"datasetId": 5,
                         "dimensions": [{"field": "status"}], "measures": [{"aggregation": "COUNT"}]},
                         "visual": {"type": "BAR", "options": {"title": "Orders"}}, "title": "Orders by status",
                         "explanation": "Counts orders.", "assumptions": [], "warnings": [], "repairRounds": 0}""")
                .update();
        return id;
    }

    @Test
    void askingNeedsTheAssistantButHistoryStaysReadableAndPrivate() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        MockHttpSession other = member("CONTRIBUTOR", "ANALYST");
        assertThat(detail(post(analyst, "/api/conversations", Map.of("workspaceId", workspace, "question", "Hi?")),
                503)).isEqualTo("AI assistant is not configured");

        long analystId = userId(analyst);
        String question = unique("How many orders per status");
        long id = seed(analystId, "Orders per status", question);
        assertThat(detail(post(analyst, "/api/conversations/" + id + "/messages", Map.of("question", "and now?")),
                503)).isEqualTo("AI assistant is not configured");

        JsonNode list = body(get(analyst, "/api/conversations"), 200);
        assertThat(list.get("total").asLong()).isEqualTo(1);
        JsonNode summary = list.get("items").get(0);
        assertThat(summary.get("id").asLong()).isEqualTo(id);
        assertThat(summary.get("title").asString()).isEqualTo("Orders per status");
        assertThat(summary.get("workspaceId").asLong()).isEqualTo(workspace);
        assertThat(summary.get("workspaceName").asString()).startsWith("ws_");
        assertThat(summary.get("questionCount").asInt()).isEqualTo(1);
        assertThat(summary.get("lastQuestion").asString()).isEqualTo(question);
        assertThat(summary.get("archived").asBoolean()).isFalse();
        assertThat(summary.get("favorite").asBoolean()).isFalse();

        JsonNode detail = body(get(analyst, "/api/conversations/" + id), 200);
        assertThat(detail.get("titleCustom").asBoolean()).isFalse();
        assertThat(detail.get("messages")).hasSize(2);
        JsonNode answer = detail.get("messages").get(1);
        assertThat(answer.get("role").asString()).isEqualTo("ASSISTANT");
        assertThat(answer.get("status").asString()).isEqualTo("SUCCESS");
        assertThat(answer.get("answer").get("query").get("dimensions").get(0).get("field").asString())
                .isEqualTo("status");
        assertThat(answer.get("answer").get("title").asString()).isEqualTo("Orders by status");
        assertThat(answer.get("result").isNull()).isTrue();
        assertThat(detail.get("messages").get(0).get("question").asString()).isEqualTo(question);

        // Nobody else sees it, administrators included.
        assertThat(body(get(other, "/api/conversations"), 200).get("total").asLong()).isZero();
        assertThat(get(other, "/api/conversations/" + id)).hasStatus(404);
        assertThat(get(admin, "/api/conversations/" + id)).hasStatus(404);
        assertThat(mvc.patch().uri("/api/conversations/" + id).session(admin)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"title\":\"x\"}")
                .exchange()).hasStatus(404);
        assertThat(delete(admin, "/api/conversations/" + id)).hasStatus(404);

        // Search, rename, archive.
        assertThat(body(get(analyst, "/api/conversations?q=" + question.substring(0, 20)), 200).get("total")
                .asLong()).isEqualTo(1);
        assertThat(body(get(analyst, "/api/conversations?q=nothing-like-this"), 200).get("total").asLong()).isZero();
        JsonNode renamed = body(patch(analyst, id, "{\"title\": \"  Status   split \"}"), 200);
        assertThat(renamed.get("title").asString()).isEqualTo("Status split");
        assertThat(renamed.get("titleCustom").asBoolean()).isTrue();
        assertThat(body(patch(analyst, id, "{\"archived\": true}"), 200).get("archived").asBoolean()).isTrue();
        assertThat(body(get(analyst, "/api/conversations"), 200).get("total").asLong()).isZero();
        assertThat(body(get(analyst, "/api/conversations?archived=true"), 200).get("total").asLong()).isEqualTo(1);
        assertThat(body(patch(analyst, id, "{\"archived\": false}"), 200).get("archived").asBoolean()).isFalse();
        assertThat(patch(analyst, id, "{}")).hasStatus(400);
        assertThat(patch(analyst, id, "{\"title\": \"  \"}")).hasStatus(400);
        assertThat(get(analyst, "/api/conversations?size=500")).hasStatus(400);

        assertThat(put(analyst, "/api/favorites/CONVERSATION/" + id, Map.of())).hasStatus(204);
        assertThat(body(get(analyst, "/api/conversations/" + id), 200).get("favorite").asBoolean()).isTrue();

        assertThat(delete(analyst, "/api/conversations/" + id)).hasStatus(204);
        assertThat(get(analyst, "/api/conversations/" + id)).hasStatus(404);
        assertThat(countAudit("CONVERSATION_DELETED", id)).isEqualTo(1);
    }

    @Test
    void conversationsExpireAfterTheRetentionPeriod() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        long analystId = userId(analyst);
        long old = seed(analystId, "Old", "old question");
        long recent = seed(analystId, "Recent", "recent question");
        platform.sql("update conversation set updated_at = now() - interval '181 days' where id = ?").param(old)
                .update();
        assertThat(put(analyst, "/api/favorites/CONVERSATION/" + old, Map.of())).hasStatus(204);

        assertThat(conversations.cleanup()).isGreaterThanOrEqualTo(1);
        assertThat(get(analyst, "/api/conversations/" + old)).hasStatus(404);
        assertThat(get(analyst, "/api/conversations/" + recent)).hasStatusOk();
        assertThat(platform.sql("select count(*) from user_favorite where user_id = ?").param(analystId)
                .query(Long.class).single()).as("stale favorites are removed").isZero();
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult patch(MockHttpSession session, long id,
                                                                            String json) {
        return mvc.patch().uri("/api/conversations/" + id).session(session)
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(json).exchange();
    }
}
