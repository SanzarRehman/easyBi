package com.easybi.ai.settings;

import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.AiChannelRegistry;
import com.easybi.ai.AiConfig;
import com.easybi.ai.AiProperties;
import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.settings.AiSettingsApi.TestRequest;
import com.easybi.ai.settings.AiSettingsApi.TestResult;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** "Test connection" against a stub server only; no real model is called. */
class AiChannelTesterTest {

    private static final AppUser ADMIN = new AppUser(1, "root", "Root", "", true, Set.of(Role.PLATFORM_ADMIN));
    private static final String KEY = "sk-test-secret-key-0001";

    private final StubAiServer stub = new StubAiServer();
    private final AuditService audit = mock(AuditService.class);

    @AfterEach
    void stop() {
        stub.close();
    }

    private AiChannelTester tester(boolean enabled, String embeddingModel) {
        AiProperties p = new AiProperties(enabled, AiProviderType.OPENAI_COMPATIBLE, stub.baseUrl() + "/v1", KEY,
                "stub-model", embeddingModel, 5, null, null, null, null, 30, null, null, null, null);
        return new AiChannelTester(new AiChannelRegistry(AiConfig.channels(p, null, JsonMapper.builder().build(),
                "v1beta", Clock.systemUTC())), audit);
    }

    @Test
    void aCompletionThatAnswersIsOk() {
        stub.enqueue(Reply.ok(StubAiServer.chat("OK")));
        TestResult r = tester(true, null).test(ADMIN, Kind.INTERACTIVE, null);
        assertThat(r.ok()).isTrue();
        assertThat(r.kind()).isEqualTo("COMPLETION");
        assertThat(r.model()).isEqualTo("stub-model");
        assertThat(stub.received()).hasSize(1);
        verify(audit).record(eq("root"), eq("AI_SETTINGS_TEST"), eq("AI_CHANNEL"), eq("INTERACTIVE"),
                eq(AuditService.Outcome.SUCCESS), anyMap());
    }

    @Test
    void anEmbeddingGoesToTheEmbeddingModel() {
        stub.fallback(req -> Reply.ok(StubAiServer.embeddings(req.body())));
        TestResult r = tester(true, "stub-embed").test(ADMIN, Kind.METADATA, new TestRequest("embedding"));
        assertThat(r.ok()).isTrue();
        assertThat(r.model()).isEqualTo("stub-embed");
        assertThat(stub.received().getFirst().path()).endsWith("/embeddings");
    }

    @Test
    void aRejectedKeyGivesASafeMessage() {
        stub.enqueue(Reply.status(401, "{\"error\": {\"message\": \"bad key " + KEY + "\"}}"));
        TestResult r = tester(true, null).test(ADMIN, Kind.INTERACTIVE, null);
        assertThat(r.ok()).isFalse();
        assertThat(r.message()).contains("credentials").doesNotContain(KEY);
        verify(audit).record(eq("root"), eq("AI_SETTINGS_TEST"), eq("AI_CHANNEL"), eq("INTERACTIVE"),
                eq(AuditService.Outcome.FAILURE), any());
    }

    @Test
    void anOffChannelOrNoEmbeddingModelIsReportedWithoutACall() {
        assertThat(tester(false, null).test(ADMIN, Kind.INTERACTIVE, null).message()).contains("off");
        assertThat(tester(true, null).test(ADMIN, Kind.METADATA, new TestRequest("EMBEDDING")).message())
                .contains("No embedding model");
        assertThat(stub.received()).isEmpty();
        assertThatThrownBy(() -> tester(true, null).test(ADMIN, Kind.INTERACTIVE, new TestRequest("chat")))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void scrubRemovesTheKey() {
        AiSettings settings = AiSettings.resolve(true, AiProviderType.OPENAI, null, KEY, "m", null, null, null, null,
                null, null, null, null, null);
        assertThat(AiChannelTester.scrub("failed with " + KEY, settings)).isEqualTo("failed with ***");
        assertThat(AiChannelTester.scrub(null, settings)).contains("failed");
    }
}
