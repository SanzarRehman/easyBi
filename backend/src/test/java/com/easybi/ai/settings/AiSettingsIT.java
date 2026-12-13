package com.easybi.ai.settings;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The AI settings API: platform administrators only, the key is write-only, a save applies at once (no restart)
 * and unset fields fall back to the environment. Only the stub server is called.
 */
class AiSettingsIT extends AiIntegrationTest {

    private static final String UI_KEY = "sk-ui-secret-key-000042";
    private static final String BASE = "/api/admin/ai/settings";

    @AfterEach
    void backToTheEnvironment() {
        MockHttpSession session = loginAsAdmin();
        post(session, BASE + "/interactive/reset", null);
        post(session, BASE + "/metadata/reset", null);
    }

    private JsonNode body(MvcTestResult result) {
        return body(result, 200);
    }

    private static JsonNode channel(JsonNode view, String name) {
        for (JsonNode c : view.get("channels")) {
            if (c.get("channel").asString().equals(name)) {
                return c;
            }
        }
        throw new AssertionError("no channel " + name);
    }

    @Test
    void onlyPlatformAdministratorsMayReadOrChangeTheSettings() {
        MockHttpSession dataAdmin = member("ADMIN", "DATA_ADMIN");
        assertThat(get(dataAdmin, BASE)).hasStatus(403);
        assertThat(put(dataAdmin, BASE + "/interactive", Map.of("model", "x"))).hasStatus(403);
        assertThat(post(dataAdmin, BASE + "/interactive/reset", null)).hasStatus(403);
        assertThat(post(dataAdmin, BASE + "/interactive/test", null)).hasStatus(403);
        assertThat(STUB.received()).isEmpty();
    }

    @Test
    void aSaveAppliesAtOnceNeverReturnsTheKeyAndUnsetFieldsComeFromTheEnvironment() {
        JsonNode before = channel(body(get(admin, BASE)), "INTERACTIVE");
        assertThat(before.get("fields").get("model").get("source").asString()).isEqualTo("ENVIRONMENT");
        assertThat(before.get("fields").get("model").get("environment").asString()).isEqualTo("stub-model");
        assertThat(before.get("apiKey").get("source").asString()).isEqualTo("ENVIRONMENT");
        assertThat(before.toString()).doesNotContain("stub-key-123");

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("model", "ui-model");
        update.put("apiKey", UI_KEY);
        update.put("rateLimitPerMinute", 50);
        MvcTestResult saved = put(admin, BASE + "/interactive", update);
        String raw = new String(saved.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(raw).doesNotContain(UI_KEY).doesNotContain("stub-key-123");
        JsonNode view = channel(body(saved).get("settings"), "INTERACTIVE");
        assertThat(view.get("fields").get("model").get("source").asString()).isEqualTo("UI");
        assertThat(view.get("fields").get("timeoutSeconds").get("source").asString()).isEqualTo("ENVIRONMENT");
        assertThat(view.get("effective").get("timeoutSeconds").asInt()).isEqualTo(10);
        assertThat(view.get("effective").get("model").asString()).isEqualTo("ui-model");
        assertThat(view.get("apiKey").get("source").asString()).isEqualTo("UI");
        assertThat(view.get("apiKey").get("last4").asString()).isEqualTo("0042");
        assertThat(body(get(admin, "/api/ai/status")).get("model").asString()).isEqualTo("ui-model");

        String stored = platform.sql("select api_key_secret from ai_channel_setting where channel = 'INTERACTIVE'")
                .query(String.class).single();
        assertThat(stored).isNotBlank().doesNotContain(UI_KEY);
        String audited = platform.sql("select string_agg(details::text, ' ') from audit_event "
                + "where action = 'AI_SETTINGS_UPDATE'").query(String.class).single();
        assertThat(audited).contains("ui-model").doesNotContain(UI_KEY);

        // The next call goes out with the new model and key: no restart.
        STUB.enqueue(Reply.ok(StubAiServer.chat("OK")));
        JsonNode test = body(post(admin, BASE + "/interactive/test", null));
        assertThat(test.get("ok").asBoolean()).isTrue();
        StubAiServer.Received sent = STUB.received().getLast();
        assertThat(sent.body()).contains("\"ui-model\"");
        assertThat(sent.header("Authorization")).isEqualTo("Bearer " + UI_KEY);

        // A blank key keeps the saved one.
        put(admin, BASE + "/interactive", Map.of("model", "ui-model-2", "apiKey", ""));
        STUB.enqueue(Reply.ok(StubAiServer.chat("OK")));
        post(admin, BASE + "/interactive/test", Map.of("kind", "COMPLETION"));
        assertThat(STUB.received().getLast().header("Authorization")).isEqualTo("Bearer " + UI_KEY);

        // Reset: the environment applies again.
        JsonNode reset = channel(body(post(admin, BASE + "/interactive/reset", null)).get("settings"), "INTERACTIVE");
        assertThat(reset.get("savedInUi").asBoolean()).isFalse();
        STUB.enqueue(Reply.ok(StubAiServer.chat("OK")));
        post(admin, BASE + "/interactive/test", null);
        assertThat(STUB.received().getLast().body()).contains("\"stub-model\"");
        assertThat(STUB.received().getLast().header("Authorization")).isEqualTo("Bearer stub-key-123");
    }

    @Test
    void invalidSettingsAreRefusedAndChangeNothing() {
        assertThat(put(admin, BASE + "/interactive", Map.of("baseUrl", "http://user:pw@example.com/v1")))
                .hasStatus(400);
        assertThat(put(admin, BASE + "/interactive", Map.of("provider", "OPENAI", "keyAction", "CLEAR")))
                .hasStatus(400);
        assertThat(put(admin, BASE + "/interactive", Map.of("timeoutSeconds", 100000))).hasStatus(400);
        assertThat(put(admin, BASE + "/nonsense", Map.of())).hasStatus(404);
        assertThat(channel(body(get(admin, BASE)), "INTERACTIVE").get("savedInUi").asBoolean()).isFalse();
    }

    @Test
    void theMetadataChannelCanGetItsOwnSettingsAndAnEmbeddingModelChangeIsFlagged() {
        JsonNode result = body(put(admin, BASE + "/metadata", Map.of("enabled", "SHARED",
                "embeddingModel", "other-embed")));
        assertThat(result.get("embeddingModelChanged").asBoolean()).isTrue();
        assertThat(result.get("previousEmbeddingModel").asString()).isEqualTo("stub-embed");
        assertThat(result.get("embeddingModel").asString()).isEqualTo("other-embed");
        JsonNode metadata = channel(result.get("settings"), "METADATA");
        assertThat(metadata.get("effective").get("sharedWithInteractive").asBoolean()).isTrue();

        JsonNode own = body(put(admin, BASE + "/metadata", Map.of("enabled", "ON", "baseUrl",
                STUB.baseUrl() + "/v1", "model", "local-model", "embeddingModel", "stub-embed")));
        assertThat(channel(own.get("settings"), "METADATA").get("effective").get("sharedWithInteractive")
                .asBoolean()).isFalse();
        STUB.fallback(AiIntegrationTest::defaultReply);
        JsonNode test = body(post(admin, BASE + "/metadata/test", Map.of("kind", "EMBEDDING")));
        assertThat(test.get("ok").asBoolean()).isTrue();
        assertThat(STUB.received().getLast().body()).contains("stub-embed");
        List<String> channels = body(get(admin, "/api/ai/status")).get("channels").valueStream()
                .map(c -> c.get("model").asString()).toList();
        assertThat(channels).containsExactly("stub-model", "local-model");
    }

    @Test
    void aKeyIsNeverSentToAnotherHostUnlessItIsTypedAgain() {
        String elsewhere = "http://attacker.example:9/v1";
        // The environment key cannot follow a new base URL, and neither can one saved in the app.
        assertThat(put(admin, BASE + "/interactive", Map.of("baseUrl", elsewhere))).hasStatus(400);
        assertThat(put(admin, BASE + "/interactive", Map.of("baseUrl", elsewhere, "keyAction", "ENVIRONMENT")))
                .hasStatus(400);
        assertThat(put(admin, BASE + "/interactive", Map.of("provider", "OPENAI"))).hasStatus(400);
        put(admin, BASE + "/interactive", Map.of("apiKey", UI_KEY));
        assertThat(put(admin, BASE + "/interactive", Map.of("baseUrl", elsewhere))).hasStatus(400);

        // Two steps do not get around it: move without a key, then ask for the environment's key back.
        assertThat(put(admin, BASE + "/interactive", Map.of("baseUrl", elsewhere, "keyAction", "CLEAR")))
                .hasStatus(200);
        assertThat(put(admin, BASE + "/interactive", Map.of("baseUrl", elsewhere, "keyAction", "ENVIRONMENT")))
                .hasStatus(400);

        // Typing a key with the new address is fine; going back to the environment's address with its key too.
        assertThat(put(admin, BASE + "/interactive", Map.of("baseUrl", elsewhere, "apiKey", UI_KEY))).hasStatus(200);
        assertThat(put(admin, BASE + "/interactive", Map.of("baseUrl", elsewhere, "model", "still-here")))
                .hasStatus(200);
        assertThat(put(admin, BASE + "/interactive", Map.of("keyAction", "ENVIRONMENT"))).hasStatus(200);
        assertThat(STUB.received()).isEmpty();
    }

    @Test
    void theMetadataChannelCanShareTheInteractiveChannelAgainAfterHavingItsOwnSettings() {
        assertThat(put(admin, BASE + "/interactive", Map.of("apiKey", UI_KEY))).hasStatus(200);
        assertThat(put(admin, BASE + "/metadata", Map.of("enabled", "ON", "baseUrl", "http://127.0.0.1:9/v1",
                "model", "local-model"))).hasStatus(200);

        // Sharing again sends the interactive key only to the interactive address, where it already goes.
        JsonNode shared = body(put(admin, BASE + "/metadata", Map.of("enabled", "SHARED")));
        assertThat(channel(shared.get("settings"), "METADATA").get("effective").get("sharedWithInteractive")
                .asBoolean()).isTrue();

        // While shared, the interactive key still cannot follow the interactive channel to a new address.
        assertThat(put(admin, BASE + "/interactive", Map.of("baseUrl", "http://attacker.example:9/v1")))
                .hasStatus(400);
        assertThat(STUB.received()).isEmpty();
    }
}
