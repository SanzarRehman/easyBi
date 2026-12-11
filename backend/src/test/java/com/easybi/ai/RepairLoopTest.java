package com.easybi.ai;

import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RepairLoopTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final AuditService audit = mock(AuditService.class);
    private final Deque<String> answers = new ArrayDeque<>();
    private final List<AiPrompt> prompts = new ArrayList<>();

    private AiGateway gateway(boolean enabled, int perMinute) {
        AiSettings settings = AiSettings.resolve(enabled, AiProviderType.OPENAI_COMPATIBLE, "http://stub", null,
                "m", null, null, null, null, null, null, null, null, null);
        AiProperties properties = new AiProperties(enabled, null, null, null, "m", null, null, null, null, null, null,
                perMinute, null, null, null, null);
        return new AiGateway(settings, prompt -> {
            prompts.add(prompt);
            return new AiCompletion(answers.removeFirst(), null, new AiCompletion.Usage(5, 3, 8), "stop", "m");
        }, audit, json, properties);
    }

    private RepairLoop.Request request(int rounds) {
        return new RepairLoop.Request("alice", Feature.ASK, "system", "question", "s", null, Map.of("k", 1),
                rounds, "Could not do it");
    }

    @Test
    void invalidAnswerIsSentBackWithTheErrorAndTheCorrectionIsUsed() {
        answers.add("{\"field\": \"nope\"}");
        answers.add("Here: {\"field\": \"ok\"}");
        RepairLoop.Outcome<String> outcome = RepairLoop.run(gateway(true, 30), request(2), answer -> {
            String field = answer.path("field").asString();
            if (!field.equals("ok")) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "The dataset has no field 'nope'");
            }
            return field;
        });
        assertThat(outcome.value()).isEqualTo("ok");
        assertThat(outcome.repairs()).isEqualTo(1);
        assertThat(prompts).hasSize(2);
        List<AiPrompt.AiMessage> second = prompts.get(1).messages();
        assertThat(second).hasSize(3);
        assertThat(second.get(1).role()).isEqualTo(AiPrompt.AiMessage.Role.ASSISTANT);
        assertThat(second.get(2).text()).contains("The dataset has no field 'nope'");
        verify(audit, atLeastOnce()).record(eq("alice"), eq("AI_REQUEST"), eq("AI_FEATURE"), eq("ASK"),
                eq(AuditService.Outcome.SUCCESS), anyMap());
    }

    @Test
    void garbageEveryTimeIs502AndPersistentErrorsAre422() {
        answers.addAll(List.of("no", "still no", "nope"));
        assertThatThrownBy(() -> RepairLoop.run(gateway(true, 30), request(2), a -> a))
                .isInstanceOfSatisfying(AiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getMessage()).contains("could not understand");
                });
        assertThat(prompts).hasSize(3);

        answers.addAll(List.of("{}", "{}"));
        assertThatThrownBy(() -> RepairLoop.run(gateway(true, 30), request(1), a -> {
            throw new RepairLoop.Invalid("summary is missing");
        })).isInstanceOfSatisfying(AiException.class, e -> {
            assertThat(e.status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(e.getMessage()).isEqualTo("Could not do it: summary is missing");
        });
    }

    @Test
    void nonRepairableErrorsStopAtOnce() {
        answers.add("{}");
        assertThatThrownBy(() -> RepairLoop.run(gateway(true, 30), request(2), a -> {
            throw new ApiException(HttpStatus.NOT_FOUND, "Table not found");
        })).isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(prompts).hasSize(1);
    }

    @Test
    void disabledAssistantAndRateLimitAreRefused() {
        AppUser user = new AppUser(7, "bob", "Bob", "", true, Set.of(Role.ANALYST));
        assertThatThrownBy(() -> gateway(false, 30).admit(user, Feature.ASK))
                .isInstanceOfSatisfying(AiException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getMessage()).isEqualTo("AI assistant is not configured");
                });
        assertThat(gateway(false, 30).status(user).enabled()).isFalse();
        AiGateway limited = gateway(true, 1);
        limited.admit(user, Feature.ASK);
        assertThatThrownBy(() -> limited.admit(user, Feature.EXPLAIN))
                .isInstanceOfSatisfying(AiException.class, e -> assertThat(e.status())
                        .isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(audit).record(eq("bob"), eq("AI_REQUEST"), eq("AI_FEATURE"), eq("EXPLAIN"),
                eq(AuditService.Outcome.DENIED), any());
        assertThat(limited.status(user).features()).containsExactly("ASK", "EXPLAIN");
        AppUser admin = new AppUser(8, "ann", "Ann", "", true, Set.of(Role.DATA_ADMIN));
        assertThat(limited.status(admin).features()).containsExactly("TABLE_DESCRIPTIONS", "ASK", "EXPLAIN");
        assertThat(limited.status(admin).provider()).isEqualTo("OPENAI_COMPATIBLE");
    }

    @Test
    void unexpectedProviderErrorsAreAuditedAndWrapped() {
        AiSettings settings = AiSettings.resolve(true, AiProviderType.OPENAI_COMPATIBLE, "http://stub", null, "m",
                null, null, null, null, null, null, null, null, null);
        AiGateway broken = new AiGateway(settings, prompt -> {
            throw new IllegalStateException("boom");
        }, audit, json, new AiProperties(true, null, null, null, "m", null, null, null, null, null, null, null, null,
                null, null, null));
        AiPrompt prompt = new AiPrompt("s", List.of(AiPrompt.AiMessage.user("q")), null, null);
        assertThatThrownBy(() -> broken.complete("x", Feature.ASK, prompt, null))
                .isInstanceOfSatisfying(AiException.class, e -> assertThat(e.reason()).isEqualTo("PROVIDER_ERROR"));
        verify(audit).record(eq("x"), eq("AI_REQUEST"), eq("AI_FEATURE"), eq("ASK"),
                eq(AuditService.Outcome.FAILURE), anyMap());
    }
}
