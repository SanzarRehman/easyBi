package com.easybi.ai;

import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiProvider;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.EmbeddingTask;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.common.ApiException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RepairFeedbackTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private final JsonNode answer = json.readTree("""
            {"query": {"calculatedFields": [{"name": "a", "expression": "SUM([x])"},
                                            {"name": "b", "expression": "[a] / COUNT(]"}]},
             "dataset": {"fields": [{"name": "f", "formula": "LEFT([n], )"}]}}""");

    @Test
    void plainErrorsAreJustTheMessage() {
        assertThat(RepairFeedback.describe(new ApiException(HttpStatus.BAD_REQUEST, "No such field"), answer))
                .isEqualTo("No such field");
    }

    @Test
    void machineReadableErrorsAreListedWithTheExcerptTheyPointAt() {
        ApiErrorsException error = new ApiErrorsException(HttpStatus.BAD_REQUEST, List.of(
                new ApiError("FORMULA_SYNTAX", "Unexpected ']'", "calculatedFields[1].expression", "b", 12, 1),
                new ApiError("FORMULA_SYNTAX", "Missing argument", "fields[0].formula", "f", 10, null),
                new ApiError("UNKNOWN_FIELD", "No field 'zz'", "measures[0].field", null, null, null)));
        String text = RepairFeedback.describe(error, answer);
        assertThat(text).startsWith(error.getMessage()).contains("errors (path is inside your")
                .contains("FORMULA_SYNTAX").contains("calculatedFields[1].expression").contains("\"position\":12")
                .contains("\"excerpt\":\"]\"").contains("\"excerpt\":\")\"").contains("UNKNOWN_FIELD");
    }

    @Test
    void atMostTenErrorsAreSent() {
        List<ApiError> many = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            many.add(new ApiError("E" + i, "m", null, null, null, null));
        }
        String text = RepairFeedback.describe(new ApiErrorsException(HttpStatus.BAD_REQUEST, many), null);
        assertThat(text).contains("E9").doesNotContain("E10");
    }

    @Test
    void excerptsAreFoundSafely() {
        assertThat(RepairFeedback.excerpt(null, new ApiError("c", "m", "a", null, 1, 1))).isNull();
        assertThat(RepairFeedback.excerpt(answer, new ApiError("c", "m", null, null, 1, 1))).isNull();
        assertThat(RepairFeedback.excerpt(answer, new ApiError("c", "m", "a", null, null, 1))).isNull();
        assertThat(RepairFeedback.excerpt(answer, new ApiError("c", "m", "nothing.here", null, 0, 1))).isNull();
        assertThat(RepairFeedback.excerpt(answer, new ApiError("c", "m", "calculatedFields[0]", null, 0, 1)))
                .isNull();
        assertThat(RepairFeedback.excerpt(answer, new ApiError("c", "m", "calculatedFields[0].expression", null,
                99, 5))).isEmpty();
        assertThat(RepairFeedback.excerpt(answer, new ApiError("c", "m", "calculatedFields[0].expression", null,
                -3, 3))).isEqualTo("SUM");
        assertThat(RepairFeedback.excerpt(answer, new ApiError("c", "m", "calculatedFields[0].expression", null,
                0, 500))).isEqualTo("SUM([x])");
        assertThat(RepairFeedback.at(answer, "query.calculatedFields[9].name")).isNull();
        assertThat(RepairFeedback.at(answer, "query.bad-step")).isNull();
    }

    @Test
    void theRepairLoopSendsTheErrorListBack() {
        Deque<String> replies = new ArrayDeque<>(List.of(
                "{\"query\": {\"calculatedFields\": [{\"name\": \"a\", \"expression\": \"SUM(\"}]}}",
                "{\"query\": {\"ok\": true}}"));
        List<AiPrompt> prompts = new ArrayList<>();
        AiSettings settings = AiSettings.resolve(true, AiProviderType.OPENAI_COMPATIBLE, "http://stub", null, "m",
                null, null, null, null, null, null, null, null, null);
        AiProperties properties = new AiProperties(true, null, null, null, "m", null, null, null, null, null, null,
                30, null, null, null, null);
        AiGateway gateway = new AiGateway(settings, prompt -> {
            prompts.add(prompt);
            return new AiCompletion(replies.removeFirst(), null, new AiCompletion.Usage(1, 1, 2), "stop", "m");
        }, mock(AuditService.class), json, properties);
        RepairLoop.Outcome<Boolean> outcome = RepairLoop.run(gateway, new RepairLoop.Request("alice",
                AiGateway.Feature.ASK, "system", "question", "s", null, Map.of(), 2, "Could not"), a -> {
                    if (!a.path("query").path("ok").asBoolean()) {
                        throw new ApiErrorsException(HttpStatus.BAD_REQUEST, new ApiError("FORMULA_SYNTAX",
                                "Unexpected end", "calculatedFields[0].expression", "a", 4, 1));
                    }
                    return true;
                });
        assertThat(outcome.value()).isTrue();
        String feedback = prompts.get(1).messages().get(2).text();
        assertThat(feedback).contains("FORMULA_SYNTAX").contains("calculatedFields[0].expression")
                .contains("position");
    }

    // ---- embeddings through the gateway ------------------------------------------------------------------------

    private AiGateway embeddingGateway(boolean enabled, String embeddingModel, AiProvider provider,
                                       AuditService audit) {
        AiSettings settings = AiSettings.resolve(enabled, AiProviderType.OPENAI_COMPATIBLE, "http://stub", null, "m",
                embeddingModel, null, null, null, null, null, null, null, null);
        AiProperties properties = new AiProperties(enabled, null, null, null, "m", embeddingModel, null, null, null,
                null, null, 30, null, null, null, null);
        return new AiGateway(settings, provider, audit, json, properties);
    }

    private static AiProvider embedder(java.util.function.Function<List<String>, List<float[]>> embed) {
        return new AiProvider() {
            @Override
            public AiCompletion complete(AiPrompt prompt) {
                throw new UnsupportedOperationException();
            }

            @Override
            public boolean supportsEmbeddings() {
                return true;
            }

            @Override
            public List<float[]> embed(List<String> texts, EmbeddingTask task, Integer dimensions) {
                return embed.apply(texts);
            }
        };
    }

    @Test
    void embeddingsAreAuditedWithoutTheTexts() {
        AuditService audit = mock(AuditService.class);
        AiGateway gateway = embeddingGateway(true, "emb", embedder(texts -> texts.stream()
                .map(t -> new float[] {1, 2, 3}).toList()), audit);
        assertThat(gateway.embeddingsConfigured()).isTrue();
        List<float[]> vectors = gateway.embed("alice", List.of("secret text", "b"), EmbeddingTask.QUERY, null,
                Map.of("purpose", "ask"));
        assertThat(vectors).hasSize(2);
        verify(audit).record(eq("alice"), eq("AI_REQUEST"), eq("AI_FEATURE"), eq("EMBEDDING"),
                eq(AuditService.Outcome.SUCCESS), argThat((Map<String, ?> d) -> d.get("dimension").equals(3)
                        && d.get("texts").equals(2) && "ask".equals(d.get("purpose"))
                        && !d.toString().contains("secret")));
    }

    @Test
    void embeddingFailuresAreAuditedAndRaisedSafely() {
        AuditService audit = mock(AuditService.class);
        AiGateway failing = embeddingGateway(true, "emb", embedder(t -> {
            throw AiException.providerFailed();
        }), audit);
        assertThatThrownBy(() -> failing.embed("bob", List.of("x"), EmbeddingTask.DOCUMENT, 8, null))
                .isInstanceOf(AiException.class);
        AiGateway broken = embeddingGateway(true, "emb", embedder(t -> {
            throw new IllegalStateException("boom");
        }), audit);
        assertThatThrownBy(() -> broken.embed("bob", List.of("x"), EmbeddingTask.DOCUMENT, 8, null))
                .isInstanceOf(AiException.class).hasMessageNotContaining("boom");
        verify(audit, org.mockito.Mockito.times(2)).record(eq("bob"), eq("AI_REQUEST"), eq("AI_FEATURE"),
                eq("EMBEDDING"), eq(AuditService.Outcome.FAILURE), anyMap());
        AiGateway empty = embeddingGateway(true, "emb", embedder(t -> List.of()), audit);
        assertThat(empty.embed("bob", List.of(), EmbeddingTask.DOCUMENT, null, null)).isEmpty();
    }

    @Test
    void embeddingsNeedTheAssistantAModelAndAProviderThatCanEmbed() {
        AuditService audit = mock(AuditService.class);
        AiGateway off = embeddingGateway(false, "emb", embedder(t -> List.of()), audit);
        assertThat(off.embeddingsConfigured()).isFalse();
        assertThatThrownBy(() -> off.embed("a", List.of("x"), EmbeddingTask.QUERY, null, null))
                .isInstanceOf(AiException.class).extracting(e -> ((AiException) e).reason())
                .isEqualTo("NOT_CONFIGURED");
        AiGateway noModel = embeddingGateway(true, null, embedder(t -> List.of()), audit);
        assertThatThrownBy(() -> noModel.embed("a", List.of("x"), EmbeddingTask.QUERY, null, null))
                .isInstanceOf(AiException.class).extracting(e -> ((AiException) e).reason())
                .isEqualTo("UNSUPPORTED");
        AiGateway chatOnly = embeddingGateway(true, "emb", prompt -> null, audit);
        assertThat(chatOnly.embeddingsConfigured()).isFalse();
    }
}
