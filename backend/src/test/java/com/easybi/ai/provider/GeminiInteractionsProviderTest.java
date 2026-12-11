package com.easybi.ai.provider;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import com.easybi.ai.provider.AiPrompt.AiMessage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Wire contract of the Gemini Interactions API provider (POST /{version}/interactions, x-goog-api-key), checked
 * against a local stub that answers in the documented "steps" response shape. Never calls Google.
 */
class GeminiInteractionsProviderTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final StubAiServer stub = new StubAiServer();

    private static final Map<String, Object> SCHEMA = Map.of("type", "object",
            "properties", Map.of("summary", Map.of("type", "string")), "required", List.of("summary"));
    private static final AiPrompt PROMPT = new AiPrompt("You are careful.", List.of(AiMessage.user("Explain this.")),
            "explanation", SCHEMA);

    static final String COMPLETED = """
            {"id": "int-1", "status": "completed", "model": "gemini-test",
             "steps": [{"type": "model_output", "content": [{"type": "text", "text": "{\\"summary\\": "},
                                                             {"type": "text", "text": "\\"ok\\"}"}]}],
             "usage": {"total_input_tokens": 120, "total_output_tokens": 30, "total_thought_tokens": 12,
                       "total_tokens": 162}}""";

    @AfterEach
    void stop() {
        stub.close();
    }

    private GeminiInteractionsProvider provider(String temperature, String version, String revision, String thinking,
                                                ResponseFormatMode format) {
        AiSettings settings = AiSettings.resolve(true, AiProviderType.GEMINI, stub.baseUrl(), "g-secret-key",
                "gemini-test", null, 5, 512, temperature, null, format, version, revision, thinking);
        assertThat(settings.problems()).isEmpty();
        return new GeminiInteractionsProvider(settings, json);
    }

    @Test
    void sendsTheDocumentedInteractionsRequest() {
        stub.enqueue(Reply.ok(COMPLETED));
        AiCompletion completion = provider(null, null, null, "low", null).complete(PROMPT);

        StubAiServer.Received request = stub.received().getLast();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/v1/interactions");
        assertThat(request.query()).as("the key never goes in the URL").isNull();
        assertThat(request.header("x-goog-api-key")).isEqualTo("g-secret-key");
        assertThat(request.header("Authorization")).isNull();
        assertThat(request.header("Api-Revision")).isNull();
        assertThat(request.header("Content-Type")).startsWith("application/json");

        JsonNode body = json.readTree(request.body());
        assertThat(body.get("model").asString()).isEqualTo("gemini-test");
        assertThat(body.get("input").asString()).isEqualTo("Explain this.");
        assertThat(body.get("system_instruction").asString()).isEqualTo("You are careful.");
        JsonNode generation = body.get("generation_config");
        assertThat(generation.get("max_output_tokens").asInt()).isEqualTo(512);
        assertThat(generation.get("thinking_level").asString()).isEqualTo("low");
        assertThat(generation.has("thinking_budget")).isFalse();
        assertThat(generation.has("temperature")).isFalse();
        JsonNode format = body.get("response_format");
        assertThat(format.get("type").asString()).isEqualTo("text");
        assertThat(format.get("mime_type").asString()).isEqualTo("application/json");
        assertThat(format.get("schema").get("required").get(0).asString()).isEqualTo("summary");
        assertThat(body.get("store").asBoolean()).isFalse();

        assertThat(completion.text()).isEqualTo("{\"summary\": \"ok\"}");
        assertThat(completion.usage().inputTokens()).isEqualTo(120);
        assertThat(completion.usage().outputTokens()).isEqualTo(30);
        assertThat(completion.usage().totalTokens()).isEqualTo(162);
        assertThat(completion.finishReason()).isEqualTo("completed");
        assertThat(completion.model()).isEqualTo("gemini-test");
    }

    @Test
    void versionRevisionTemperatureAndFormatAreConfigurable() {
        stub.enqueue(Reply.ok(COMPLETED)).enqueue(Reply.ok(COMPLETED)).enqueue(Reply.ok(COMPLETED));
        provider("0.3", "v1beta", "2026-05-20", null, null).complete(PROMPT);
        StubAiServer.Received beta = stub.received().getLast();
        assertThat(beta.path()).isEqualTo("/v1beta/interactions");
        assertThat(beta.header("Api-Revision")).isEqualTo("2026-05-20");
        JsonNode body = json.readTree(beta.body());
        assertThat(body.get("generation_config").get("temperature").asDouble()).isEqualTo(0.3);
        assertThat(body.get("generation_config").has("thinking_level")).isFalse();

        provider(null, null, null, null, ResponseFormatMode.JSON_OBJECT).complete(PROMPT);
        JsonNode jsonOnly = json.readTree(stub.received().getLast().body()).get("response_format");
        assertThat(jsonOnly.get("mime_type").asString()).isEqualTo("application/json");
        assertThat(jsonOnly.has("schema")).isFalse();

        provider(null, null, null, null, ResponseFormatMode.NONE).complete(PROMPT);
        assertThat(json.readTree(stub.received().getLast().body()).has("response_format")).isFalse();
    }

    @Test
    void correctionRoundsAreSentAsOneQuotedInput() {
        stub.enqueue(Reply.ok(COMPLETED));
        AiPrompt repair = new AiPrompt("sys", List.of(AiMessage.user("Q1"), AiMessage.assistant("bad answer"),
                AiMessage.user("fix: field x is unknown")), "x", SCHEMA);
        provider(null, null, null, null, null).complete(repair);
        String input = json.readTree(stub.received().getLast().body()).get("input").asString();
        assertThat(input).contains("### User\nQ1", "### Your previous answer\nbad answer",
                "### User\nfix: field x is unknown");
    }

    @Test
    void incompleteAnswersWithTextAreUsedButFailedOrEmptyOnesAreDeclined() {
        stub.enqueue(Reply.ok(COMPLETED.replace("\"completed\"", "\"incomplete\"")));
        assertThat(provider(null, null, null, null, null).complete(PROMPT).finishReason()).isEqualTo("incomplete");

        List<String> declined = List.of(
                "{\"id\":\"i\",\"status\":\"failed\",\"errors\":[{\"code\":\"SAFETY\",\"message\":\"blocked: SAFETY\"}]}",
                "{\"id\":\"i\",\"status\":\"failed\",\"errors\":[]}",
                "{\"id\":\"i\",\"status\":\"completed\",\"steps\":[]}",
                "{\"id\":\"i\",\"status\":\"completed\",\"steps\":[{\"type\":\"thought\",\"content\":[]}]}",
                "{\"id\":\"i\",\"status\":\"cancelled\"}");
        for (String reply : declined) {
            stub.enqueue(Reply.ok(reply));
            assertThatThrownBy(() -> provider(null, null, null, null, null).complete(PROMPT))
                    .isInstanceOfSatisfying(AiException.class, e -> {
                        assertThat(e.status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                        assertThat(e.getMessage()).isEqualTo("The AI provider declined to answer")
                                .doesNotContain("SAFETY");
                    });
        }
    }

    private static String failed(String errors) {
        return "{\"id\":\"i\",\"status\":\"failed\",\"errors\":" + errors + "}";
    }

    @Test
    void failedInteractionsSplitIntoDeclinedAndProviderFailures() {
        GeminiInteractionsProvider provider = provider(null, null, null, null, null);
        List<String> blocked = List.of(
                failed("[{\"code\":\"SAFETY\",\"message\":\"harm category x\"}]"),
                failed("[{\"code\":\"prohibited_content\",\"message\":\"no\"}]"),
                failed("[{\"code\":\"RESOURCE_EXHAUSTED\"},{\"code\":\"BLOCKLIST\",\"message\":\"term\"}]"),
                failed("[{\"code\":\"RECITATION\"}]"),
                failed("[{\"code\":\"SPII\"}]"));
        for (String reply : blocked) {
            stub.enqueue(Reply.ok(reply));
            assertThatThrownBy(() -> provider.complete(PROMPT)).as(reply)
                    .isInstanceOfSatisfying(AiException.class, e -> {
                        assertThat(e.status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                        assertThat(e.reason()).isEqualTo("DECLINED");
                        assertThat(e.getMessage()).isEqualTo("The AI provider declined to answer");
                    });
        }

        Map<String, String> failures = Map.of(
                failed("[{\"code\":\"INTERNAL\",\"message\":\"backend g-secret-key exploded\\nat host x\"}]"),
                "The AI provider failed: INTERNAL",
                failed("[{\"code\":500,\"message\":\"oops\"}]"), "The AI provider failed: 500",
                failed("[{\"code\":\"bad code <script>\\n\",\"message\":\"m\"}]"),
                "The AI provider failed: badcodescript",
                failed("[{\"message\":\"no code at all\"}]"), "The AI provider failed: UNKNOWN",
                failed("[{\"code\":\"" + "X".repeat(200) + "\"}]"), "The AI provider failed: " + "X".repeat(64));
        failures.forEach((reply, expected) -> {
            stub.enqueue(Reply.ok(reply));
            assertThatThrownBy(() -> provider.complete(PROMPT)).as(reply)
                    .isInstanceOfSatisfying(AiException.class, e -> {
                        assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                        assertThat(e.reason()).isEqualTo("PROVIDER_ERROR");
                        assertThat(e.getMessage()).isEqualTo(expected).doesNotContain("exploded", "oops", "secret");
                    });
        });
    }

    @Test
    void failedInteractionMessagesAreOnlyLoggedTrimmedAndWithoutTheKey() {
        try (LogCapture log = LogCapture.of(GeminiInteractionsProvider.class)) {
            stub.enqueue(Reply.ok(failed("[{\"code\":\"INTERNAL\",\"message\":\"key g-secret-key\\nfailed "
                    + "y".repeat(500) + "\"}]")));
            assertThatThrownBy(() -> provider(null, null, null, null, null).complete(PROMPT))
                    .isInstanceOf(AiException.class);
            assertThat(log.messages()).singleElement().satisfies(m -> {
                assertThat(m).contains("INTERNAL").contains("key *** failed").doesNotContain("g-secret-key", "\n");
                assertThat(m.length()).isLessThan(450);
            });
        }
    }

    @Test
    void a404OnTheFirstV1CallSuggestsV1betaOnceWithoutSwitching() {
        try (LogCapture log = LogCapture.of(GeminiInteractionsProvider.class)) {
            GeminiInteractionsProvider provider = provider(null, null, null, null, null);
            stub.enqueue(Reply.status(404, "{\"error\":{\"code\":404,\"status\":\"NOT_FOUND\"}}"));
            stub.enqueue(Reply.status(404, "{}"));
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> provider.complete(PROMPT)).isInstanceOfSatisfying(AiException.class,
                        e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY));
            }
            assertThat(stub.received()).as("no silent retry on another version").hasSize(2)
                    .allSatisfy(r -> assertThat(r.path()).isEqualTo("/v1/interactions"));
            assertThat(log.messages()).as("warned once").singleElement().satisfies(m -> assertThat(m)
                    .contains("404", "/v1/interactions", "EASYBI_AI_GEMINI_API_VERSION=v1beta")
                    .doesNotContain("\n"));
        }
    }

    @Test
    void noVersionHintAfterASuccessOrOnOtherVersions() {
        try (LogCapture log = LogCapture.of(GeminiInteractionsProvider.class)) {
            GeminiInteractionsProvider v1 = provider(null, null, null, null, null);
            stub.enqueue(Reply.ok(COMPLETED)).enqueue(Reply.status(404, "{}"));
            v1.complete(PROMPT);
            assertThatThrownBy(() -> v1.complete(PROMPT)).isInstanceOf(AiException.class);

            stub.enqueue(Reply.status(404, "{}"));
            assertThatThrownBy(() -> provider(null, "v1beta", null, null, null).complete(PROMPT))
                    .isInstanceOf(AiException.class);
            stub.enqueue(Reply.status(400, "{}"));
            assertThatThrownBy(() -> provider(null, null, null, null, null).complete(PROMPT))
                    .isInstanceOf(AiException.class);
            assertThat(log.messages()).isEmpty();
        }
    }

    @Test
    void errorsMapLikeEveryProvider() {
        GeminiInteractionsProvider provider = provider(null, null, null, null, null);
        stub.enqueue(Reply.status(403, "{\"error\":{\"code\":403,\"message\":\"API key g-secret-key not valid\"}}"));
        assertThatThrownBy(() -> provider.complete(PROMPT)).isInstanceOfSatisfying(AiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
            assertThat(e.getMessage()).isEqualTo("AI provider rejected the credentials").doesNotContain("g-secret");
        });
        stub.enqueue(Reply.status(429, "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\"}}"));
        assertThatThrownBy(() -> provider.complete(PROMPT)).isInstanceOfSatisfying(AiException.class,
                e -> assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        stub.enqueue(Reply.status(503, "{}"));
        assertThatThrownBy(() -> provider.complete(PROMPT)).isInstanceOfSatisfying(AiException.class,
                e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY));
        assertThat(provider.supportsEmbeddings()).isFalse();
        assertThatThrownBy(() -> provider.embed(List.of("x"))).isInstanceOf(AiException.class);
    }

    private GeminiInteractionsProvider embedder(String model, String version) {
        AiSettings settings = AiSettings.resolve(true, AiProviderType.GEMINI, stub.baseUrl(), "g-secret-key",
                "gemini-test", model, 5, 512, null, null, null, null, null, null);
        return version == null ? new GeminiInteractionsProvider(settings, json)
                : new GeminiInteractionsProvider(settings, json, version);
    }

    @Test
    void embeddingsUseBatchEmbedContentsWithTaskPrefixesForEmbedding2() {
        GeminiInteractionsProvider provider = embedder("models/gemini-embedding-2", null);
        assertThat(provider.supportsEmbeddings()).isTrue();
        stub.enqueue(Reply.ok("{\"embeddings\":[{\"values\":[0.1,0.2]},{\"values\":[0.3,0.4]}]}"));
        List<float[]> vectors = provider.embed(List.of("orders", "sales"), EmbeddingTask.DOCUMENT, 768);
        assertThat(vectors).hasSize(2);
        assertThat(vectors.get(1)[0]).isEqualTo(0.3f);
        StubAiServer.Received request = stub.received().getLast();
        assertThat(request.path()).isEqualTo("/v1beta/models/gemini-embedding-2:batchEmbedContents");
        assertThat(request.header("x-goog-api-key")).isEqualTo("g-secret-key");
        assertThat(request.query()).isNull();
        JsonNode first = json.readTree(request.body()).get("requests").get(0);
        assertThat(first.get("model").asString()).isEqualTo("models/gemini-embedding-2");
        assertThat(first.get("content").get("parts").get(0).get("text").asString())
                .isEqualTo("title: none | text: orders");
        assertThat(first.has("taskType")).isFalse();
        assertThat(first.get("outputDimensionality").asInt()).isEqualTo(768);

        stub.enqueue(Reply.ok("{\"embeddings\":[{\"values\":[0.5]}]}"));
        provider.embed(List.of("how many orders"), EmbeddingTask.QUERY, null);
        JsonNode query = json.readTree(stub.received().getLast().body()).get("requests").get(0);
        assertThat(query.get("content").get("parts").get(0).get("text").asString())
                .isEqualTo("task: search result | query: how many orders");
        assertThat(query.has("outputDimensionality")).isFalse();
    }

    @Test
    void olderEmbeddingModelsUseTaskTypesAndTheConfiguredVersion() {
        GeminiInteractionsProvider provider = embedder("gemini-embedding-001", "v1");
        stub.enqueue(Reply.ok("{\"embeddings\":[{\"values\":[0.1]}]}"));
        provider.embed(List.of("q"), EmbeddingTask.QUERY, null);
        StubAiServer.Received request = stub.received().getLast();
        assertThat(request.path()).isEqualTo("/v1/models/gemini-embedding-001:batchEmbedContents");
        JsonNode first = json.readTree(request.body()).get("requests").get(0);
        assertThat(first.get("taskType").asString()).isEqualTo("RETRIEVAL_QUERY");
        assertThat(first.get("content").get("parts").get(0).get("text").asString()).isEqualTo("q");
        stub.enqueue(Reply.ok("{\"embeddings\":[{\"values\":[0.1]}]}"));
        provider.embed(List.of("d"));
        assertThat(json.readTree(stub.received().getLast().body()).get("requests").get(0).get("taskType")
                .asString()).isEqualTo("RETRIEVAL_DOCUMENT");
        assertThat(embedder("text-embedding-004", null).usesTaskType()).isTrue();
        assertThat(embedder("embedding-001", null).usesTaskType()).isTrue();

        stub.enqueue(Reply.ok("{\"embeddings\":[{\"values\":[0.1]},{\"values\":[0.2]}]}"));
        assertThatThrownBy(() -> provider.embed(List.of("one"))).isInstanceOf(AiException.class);
        stub.enqueue(Reply.ok("{\"embeddings\":[]}"));
        assertThatThrownBy(() -> provider.embed(List.of("one"))).isInstanceOf(AiException.class);
        stub.enqueue(Reply.status(401, "{\"error\":{\"code\":401}}"));
        assertThatThrownBy(() -> provider.embed(List.of("one"))).isInstanceOfSatisfying(AiException.class,
                e -> assertThat(e.getMessage()).doesNotContain("g-secret"));
    }

    /** Collects WARN-and-above messages of one logger while open. */
    static final class LogCapture implements AutoCloseable {
        private final Logger logger;
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        private LogCapture(Logger logger) {
            this.logger = logger;
            appender.start();
            logger.addAppender(appender);
        }

        static LogCapture of(Class<?> type) {
            return new LogCapture((Logger) LoggerFactory.getLogger(type));
        }

        List<String> messages() {
            return appender.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
                    .map(ILoggingEvent::getFormattedMessage).toList();
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}
