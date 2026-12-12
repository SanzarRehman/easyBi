package com.easybi.ai.provider;

import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import com.easybi.ai.provider.AiPrompt.AiMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Wire contract of the Chat Completions provider, against a local stub (never a real API). */
class OpenAiCompatibleProviderTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final StubAiServer stub = new StubAiServer();

    private static final AiPrompt PROMPT = new AiPrompt("system text", List.of(AiMessage.user("question"),
            AiMessage.assistant("first answer"), AiMessage.user("fix it")), "answer",
            Map.of("type", "object", "properties", Map.of("a", Map.of("type", "string"))));

    @AfterEach
    void stop() {
        stub.close();
    }

    private OpenAiCompatibleProvider provider(AiProviderType type, String key, String temperature,
                                              ResponseFormatMode format, int timeoutSeconds) {
        AiSettings settings = AiSettings.resolve(true, type, stub.baseUrl() + "/v1", key, "test-model",
                "embed-model", timeoutSeconds, 300, temperature, null, format, null, null, null);
        assertThat(settings.problems()).isEmpty();
        return new OpenAiCompatibleProvider(settings, json);
    }

    private JsonNode lastBody() {
        return json.readTree(stub.received().getLast().body());
    }

    @Test
    void openAiPresetSendsBearerKeyMaxCompletionTokensAndJsonObjectMode() {
        stub.enqueue(Reply.ok(StubAiServer.chat("{\"a\":\"b\"}")));
        AiCompletion completion = provider(AiProviderType.OPENAI, "sk-test-key", null, null, 5).complete(PROMPT);

        StubAiServer.Received request = stub.received().getLast();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/v1/chat/completions");
        assertThat(request.header("Authorization")).isEqualTo("Bearer sk-test-key");
        assertThat(request.query()).isNull();
        JsonNode body = lastBody();
        assertThat(body.get("model").asString()).isEqualTo("test-model");
        assertThat(body.get("max_completion_tokens").asInt()).isEqualTo(300);
        assertThat(body.has("max_tokens")).isFalse();
        assertThat(body.has("temperature")).as("reasoning models reject a non-default temperature").isFalse();
        assertThat(body.get("response_format").get("type").asString()).isEqualTo("json_object");
        assertThat(body.get("messages")).hasSize(4);
        assertThat(body.get("messages").get(0).get("role").asString()).isEqualTo("system");
        assertThat(body.get("messages").get(2).get("role").asString()).isEqualTo("assistant");
        assertThat(body.get("messages").get(3).get("content").asString()).isEqualTo("fix it");

        assertThat(completion.text()).isEqualTo("{\"a\":\"b\"}");
        assertThat(completion.usage().inputTokens()).isEqualTo(11);
        assertThat(completion.usage().outputTokens()).isEqualTo(7);
        assertThat(completion.usage().totalTokens()).isEqualTo(18);
        assertThat(completion.finishReason()).isEqualTo("stop");
        assertThat(completion.model()).isEqualTo("stub-model");
    }

    @Test
    void compatiblePresetSendsMaxTokensTemperatureAndNoKeyWhenNoneIsSet() {
        stub.enqueue(Reply.ok(StubAiServer.chat("{}")));
        provider(AiProviderType.OPENAI_COMPATIBLE, null, null, null, 5).complete(PROMPT);
        StubAiServer.Received request = stub.received().getLast();
        assertThat(request.header("Authorization")).isNull();
        JsonNode body = lastBody();
        assertThat(body.get("max_tokens").asInt()).isEqualTo(300);
        assertThat(body.has("max_completion_tokens")).isFalse();
        assertThat(body.get("temperature").asDouble()).isEqualTo(0.2);
    }

    @Test
    void schemaModeAndNoneModeAndExplicitTemperature() {
        stub.enqueue(Reply.ok(StubAiServer.chat("{}"))).enqueue(Reply.ok(StubAiServer.chat("{}")));
        provider(AiProviderType.OPENAI_COMPATIBLE, "k", "0.5", ResponseFormatMode.JSON_SCHEMA, 5).complete(PROMPT);
        JsonNode schemaBody = lastBody();
        assertThat(schemaBody.get("temperature").asDouble()).isEqualTo(0.5);
        JsonNode format = schemaBody.get("response_format");
        assertThat(format.get("type").asString()).isEqualTo("json_schema");
        assertThat(format.get("json_schema").get("name").asString()).isEqualTo("answer");
        assertThat(format.get("json_schema").get("strict").asBoolean()).isFalse();
        assertThat(format.get("json_schema").get("schema").get("type").asString()).isEqualTo("object");

        provider(AiProviderType.OPENAI_COMPATIBLE, "k", "omit", ResponseFormatMode.NONE, 5).complete(PROMPT);
        JsonNode plain = lastBody();
        assertThat(plain.has("response_format")).isFalse();
        assertThat(plain.has("temperature")).isFalse();
    }

    @Test
    void refusalsAndContentFiltersAreDeclined() {
        stub.enqueue(Reply.ok("{\"choices\":[{\"message\":{\"content\":null,\"refusal\":\"no\"},"
                + "\"finish_reason\":\"stop\"}]}"));
        stub.enqueue(Reply.ok("{\"choices\":[{\"message\":{\"content\":\"x\"},\"finish_reason\":\"content_filter\"}]}"));
        OpenAiCompatibleProvider provider = provider(AiProviderType.OPENAI, "k", null, null, 5);
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> provider.complete(PROMPT)).isInstanceOfSatisfying(AiException.class, e -> {
                assertThat(e.status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                assertThat(e.getMessage()).isEqualTo("The AI provider declined to answer");
            });
        }
    }

    @Test
    void providerErrorsMapToClearProblemsWithoutEchoingTheKeyOrBody() {
        String secret = "sk-very-secret";
        OpenAiCompatibleProvider provider = provider(AiProviderType.OPENAI, secret, null, null, 5);
        record Case(int status, HttpStatus expected, String message) {
        }
        List<Case> cases = List.of(
                new Case(401, HttpStatus.BAD_GATEWAY, "AI provider rejected the credentials"),
                new Case(403, HttpStatus.BAD_GATEWAY, "AI provider rejected the credentials"),
                new Case(429, HttpStatus.SERVICE_UNAVAILABLE, "AI provider is rate limiting, try again"),
                new Case(500, HttpStatus.BAD_GATEWAY, "The AI provider failed to answer; try again"),
                new Case(504, HttpStatus.GATEWAY_TIMEOUT, "The AI provider took too long to answer"),
                new Case(400, HttpStatus.BAD_GATEWAY,
                        "The AI provider rejected the request; check the configured model and AI settings"));
        for (Case c : cases) {
            stub.enqueue(Reply.status(c.status(), "{\"error\":{\"message\":\"Incorrect API key " + secret + "\"}}"));
            assertThatThrownBy(() -> provider.complete(PROMPT)).isInstanceOfSatisfying(AiException.class, e -> {
                assertThat(e.status()).isEqualTo(c.expected());
                assertThat(e.getMessage()).isEqualTo(c.message()).doesNotContain(secret).doesNotContain("Incorrect");
            });
        }
        stub.enqueue(Reply.ok("not json at all"));
        assertThatThrownBy(() -> provider.complete(PROMPT)).isInstanceOfSatisfying(AiException.class,
                e -> assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    void timeoutsAnswer504AndUnreachableServers502() {
        stub.enqueue(new Reply(200, StubAiServer.chat("{}"), Duration.ofSeconds(3)));
        assertThatThrownBy(() -> provider(AiProviderType.OPENAI_COMPATIBLE, null, null, null, 1).complete(PROMPT))
                .isInstanceOfSatisfying(AiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
                    assertThat(e.reason()).isEqualTo("TIMEOUT");
                });

        AiSettings closed = AiSettings.resolve(true, AiProviderType.OPENAI_COMPATIBLE, "http://127.0.0.1:9/v1", null,
                "m", null, 2, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> new OpenAiCompatibleProvider(closed, json).complete(PROMPT))
                .isInstanceOfSatisfying(AiException.class, e -> assertThat(e.status())
                        .isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    @Test
    void embeddingsUseTheEmbeddingsEndpoint() {
        stub.enqueue(Reply.ok("{\"data\":[{\"embedding\":[0.1,0.2]},{\"embedding\":[0.3,0.4]}]}"));
        OpenAiCompatibleProvider provider = provider(AiProviderType.OPENAI, "k", null, null, 5);
        assertThat(provider.supportsEmbeddings()).isTrue();
        List<float[]> vectors = provider.embed(List.of("a", "b"));
        assertThat(vectors).hasSize(2);
        assertThat(vectors.get(1)[0]).isEqualTo(0.3f);
        assertThat(stub.received().getLast().path()).isEqualTo("/v1/embeddings");
        JsonNode body = lastBody();
        assertThat(body.get("model").asString()).isEqualTo("embed-model");
        assertThat(body.get("input")).hasSize(2);

        stub.enqueue(Reply.ok("{\"data\":[]}"));
        assertThatThrownBy(() -> provider.embed(List.of("a"))).isInstanceOf(AiException.class);

        AiSettings noEmbeddings = AiSettings.resolve(true, AiProviderType.OPENAI, null, "k", "m", null, null, null,
                null, null, null, null, null, null);
        assertThatThrownBy(() -> new OpenAiCompatibleProvider(noEmbeddings, json).embed(List.of("a")))
                .isInstanceOfSatisfying(AiException.class, e -> assertThat(e.status())
                        .isEqualTo(HttpStatus.NOT_IMPLEMENTED));
    }

    @Test
    void embeddingsAskForDimensionsAndAreOrderedByIndex() {
        stub.enqueue(Reply.ok("{\"data\":[{\"index\":1,\"embedding\":[0.3,0.4]},{\"index\":0,\"embedding\":[0.1,0.2]}]}"));
        OpenAiCompatibleProvider provider = provider(AiProviderType.OPENAI_COMPATIBLE, null, null, null, 5);
        List<float[]> vectors = provider.embed(List.of("a", "b"), EmbeddingTask.QUERY, 2);
        assertThat(vectors.get(0)[0]).isEqualTo(0.1f);
        assertThat(vectors.get(1)[1]).isEqualTo(0.4f);
        assertThat(lastBody().get("dimensions").asInt()).isEqualTo(2);

        stub.enqueue(Reply.ok("{\"data\":[{\"index\":5,\"embedding\":[0.1]}]}"));
        assertThatThrownBy(() -> provider.embed(List.of("a"))).isInstanceOf(AiException.class);
        stub.enqueue(Reply.ok("{\"data\":[{\"embedding\":\"nope\"}]}"));
        assertThatThrownBy(() -> provider.embed(List.of("a"))).isInstanceOf(AiException.class);
        stub.enqueue(Reply.ok("{\"data\":[{\"embedding\":[\"x\"]}]}"));
        assertThatThrownBy(() -> provider.embed(List.of("a"))).isInstanceOf(AiException.class);
        stub.enqueue(Reply.ok("{\"data\":[{\"index\":0,\"embedding\":[]}]}"));
        assertThatThrownBy(() -> provider.embed(List.of("a"))).isInstanceOf(AiException.class);
        stub.enqueue(Reply.ok("{\"data\":[{\"index\":0,\"embedding\":[1]},{\"index\":0,\"embedding\":[2]}]}"));
        assertThatThrownBy(() -> provider.embed(List.of("a", "b"))).isInstanceOf(AiException.class);
        assertThat(lastBody().has("dimensions")).isFalse();
    }

    @Test
    void ioFailuresAreClassified() {
        assertThat(ProviderHttp.forIoFailure(new RuntimeException(new java.net.ConnectException("x"))).reason())
                .isEqualTo("PROVIDER_UNREACHABLE");
        assertThat(ProviderHttp.forIoFailure(new RuntimeException(new java.net.SocketTimeoutException("x")))
                .reason()).isEqualTo("TIMEOUT");
        assertThat(ProviderHttp.forIoFailure(new RuntimeException("other")).reason()).isEqualTo("PROVIDER_ERROR");
        assertThat(ProviderHttp.forIoFailure(new java.io.IOException("io")).reason())
                .isEqualTo("PROVIDER_UNREACHABLE");
    }

    @Test
    void aStreamTerminatorAfterTheJsonBodyIsIgnored() {
        // Some routers (e.g. 9Router) append "data: [DONE]" to a non-streamed answer.
        stub.enqueue(Reply.ok(StubAiServer.chat("{\"a\":\"b\"}") + "\ndata: [DONE]\n"));
        AiCompletion completion = provider(AiProviderType.OPENAI_COMPATIBLE, null, null, null, 5).complete(PROMPT);
        assertThat(completion.text()).isEqualTo("{\"a\":\"b\"}");
        assertThat(ProviderHttp.withoutStreamEnd("{}")).isEqualTo("{}");
        assertThat(ProviderHttp.withoutStreamEnd("{\"x\":\"data: [DONE]\"}")).isEqualTo("{\"x\":\"data: [DONE]\"}");
    }
}
