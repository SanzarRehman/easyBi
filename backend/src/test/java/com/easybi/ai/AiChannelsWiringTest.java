package com.easybi.ai;

import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.embedding.EmbeddingProperties;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.EmbeddingTask;
import com.easybi.audit.AuditService;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The channels as Spring builds them from properties (blank environment values included), each talking to its own
 * stub server. No real model is called.
 */
class AiChannelsWiringTest {

    private final StubAiServer hosted = new StubAiServer();
    private final StubAiServer local = new StubAiServer();

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({AiProperties.class, AiMetadataProperties.class, EmbeddingProperties.class})
    @Import({AiConfig.class, AiGateway.class})
    static class Wiring {
        @Bean
        JsonMapper jsonMapper() {
            return JsonMapper.builder().build();
        }

        @Bean
        AuditService auditService() {
            return mock(AuditService.class);
        }
    }

    /** The properties as application.properties leaves them when no metadata variable is set. */
    private static final String[] BLANK_METADATA = {
            "easybi.ai.metadata.enabled=", "easybi.ai.metadata.provider=", "easybi.ai.metadata.base-url=",
            "easybi.ai.metadata.api-key=", "easybi.ai.metadata.model=", "easybi.ai.metadata.embedding-model=",
            "easybi.ai.metadata.timeout-seconds=", "easybi.ai.metadata.rate-limit-per-minute=",
            "easybi.ai.metadata.token-limit-param=", "easybi.ai.metadata.response-format=",
            "easybi.ai.metadata.gemini.api-version="};

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(Wiring.class)
                .withPropertyValues("easybi.ai.enabled=true", "easybi.ai.provider=OPENAI_COMPATIBLE",
                        "easybi.ai.base-url=" + hosted.baseUrl() + "/v1", "easybi.ai.api-key=hosted-key-1",
                        "easybi.ai.model=hosted-model", "easybi.ai.embedding-model=legacy-embed")
                .withPropertyValues(BLANK_METADATA);
    }

    @AfterEach
    void stop() {
        hosted.close();
        local.close();
    }

    private static void answerEverything(StubAiServer stub) {
        stub.fallback(r -> r.path().endsWith("/embeddings")
                ? StubAiServer.Reply.ok(StubAiServer.embeddings(r.body()))
                : StubAiServer.Reply.ok(StubAiServer.chat("{\"ok\": true}")));
    }

    private static final AiPrompt PROMPT = new AiPrompt("s", List.of(AiPrompt.AiMessage.user("q")), null, null);

    @Test
    void blankMetadataVariablesKeepEverythingOnTheInteractiveServer() {
        answerEverything(hosted);
        runner().run(context -> {
            AiChannels channels = context.getBean(AiChannelRegistry.class).current();
            assertThat(channels.metadataShared()).isTrue();
            AiGateway ai = context.getBean(AiGateway.class);
            ai.complete("bob", Feature.ASK, PROMPT, null);
            ai.complete("bob", Feature.GLOSSARY_DRAFT, PROMPT, null);
            ai.embed("bob", List.of("orders"), EmbeddingTask.QUERY, null, null);
        });
        assertThat(hosted.received()).hasSize(3);
        assertThat(hosted.received().get(2).body()).contains("legacy-embed");
        assertThat(local.received()).isEmpty();
    }

    @Test
    void aDedicatedMetadataChannelTalksToItsOwnServer() {
        answerEverything(hosted);
        answerEverything(local);
        runner().withPropertyValues("easybi.ai.metadata.enabled=true",
                        "easybi.ai.metadata.base-url=" + local.baseUrl() + "/v1",
                        "easybi.ai.metadata.model=local-model", "easybi.ai.metadata.embedding-model=local-embed",
                        "easybi.ai.metadata.rate-limit-per-minute=2")
                .run(context -> {
                    AiGateway ai = context.getBean(AiGateway.class);
                    ai.complete("bob", Feature.ASK, PROMPT, null);
                    ai.complete("bob", Feature.EXPLAIN, PROMPT, null);
                    ai.complete("bob", Feature.TABLE_DESCRIPTION, PROMPT, null);
                    ai.complete("bob", Feature.GLOSSARY_DRAFT, PROMPT, null);
                    ai.embed("bob", List.of("orders"), EmbeddingTask.QUERY, null, null);
                    assertThat(ai.status(new com.easybi.identity.AppUser(1, "a", "A", "", true,
                            java.util.Set.of(com.easybi.identity.Role.PLATFORM_ADMIN))).toString())
                            .doesNotContain("hosted-key-1", "127.0.0.1");
                });
        assertThat(hosted.received()).hasSize(2).allSatisfy(r -> {
            assertThat(r.path()).isEqualTo("/v1/chat/completions");
            assertThat(r.body()).contains("hosted-model");
            assertThat(r.header("Authorization")).isEqualTo("Bearer hosted-key-1");
        });
        assertThat(local.received()).hasSize(3);
        assertThat(local.received().get(0).body()).contains("local-model");
        assertThat(local.received().get(2).path()).isEqualTo("/v1/embeddings");
        assertThat(local.received().get(2).body()).contains("local-embed");
        assertThat(local.received()).allSatisfy(r -> assertThat(r.header("Authorization")).isNull());
    }

    @Test
    void theMetadataChannelCanRunAloneOnALocalModel() {
        answerEverything(local);
        runner().withPropertyValues("easybi.ai.enabled=false", "easybi.ai.metadata.enabled=true",
                        "easybi.ai.metadata.base-url=" + local.baseUrl() + "/v1",
                        "easybi.ai.metadata.model=local-model")
                .run(context -> {
                    AiGateway ai = context.getBean(AiGateway.class);
                    assertThat(ai.enabled(Feature.ASK)).isFalse();
                    ai.complete("bob", Feature.TABLE_DESCRIPTION, PROMPT, null);
                    assertThat(ai.embeddingModel()).isEqualTo("legacy-embed");
                });
        assertThat(local.received()).hasSize(1);
        assertThat(hosted.received()).isEmpty();
    }

    @Test
    void aMisconfiguredMetadataChannelStopsTheStart() {
        runner().withPropertyValues("easybi.ai.metadata.enabled=true").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("easybi.ai.metadata.model");
        });
    }
}
