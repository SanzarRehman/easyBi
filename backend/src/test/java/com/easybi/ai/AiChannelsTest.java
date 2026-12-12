package com.easybi.ai;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.AiGateway.AiStatus;
import com.easybi.ai.AiGateway.ChannelStatus;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiProvider;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.EmbeddingTask;
import com.easybi.audit.AuditService;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** The two AI channels: routing, fallback, independent switches, separate limits and a key-free status. */
class AiChannelsTest {

    private static final AppUser ANALYST = new AppUser(7, "bob", "Bob", "", true, Set.of(Role.ANALYST));
    private static final AppUser ADMIN = new AppUser(8, "ann", "Ann", "", true, Set.of(Role.DATA_ADMIN));
    private static final AiPrompt PROMPT = new AiPrompt("s", List.of(AiPrompt.AiMessage.user("q")), null, null);

    private final JsonMapper json = JsonMapper.builder().build();
    private final AuditService audit = mock(AuditService.class);

    /** A provider that records which channel answered. */
    private static final class Recorder implements AiProvider {
        final String name;
        final List<String> calls = new ArrayList<>();

        Recorder(String name) {
            this.name = name;
        }

        @Override
        public AiCompletion complete(AiPrompt prompt) {
            calls.add("complete");
            return new AiCompletion("{\"by\": \"" + name + "\"}", null, new AiCompletion.Usage(1, 1, 2), "stop",
                    name);
        }

        @Override
        public boolean supportsEmbeddings() {
            return true;
        }

        @Override
        public List<float[]> embed(List<String> texts, EmbeddingTask task, Integer dimensions) {
            calls.add("embed");
            return texts.stream().map(t -> new float[] {1, 2}).toList();
        }
    }

    private static AiSettings settings(boolean enabled, AiProviderType type, String url, String key, String model,
                                       String embeddingModel) {
        return AiSettings.resolve(enabled, type, url, key, model, embeddingModel, null, null, null, null, null, null,
                null, null);
    }

    private static AiChannel channel(Kind kind, AiSettings settings, AiProvider provider, int perMinute) {
        return new AiChannel(kind, settings, provider, new AiRateLimiter(perMinute, Clock.systemUTC()),
                kind == Kind.INTERACTIVE ? "easybi.ai" : "easybi.ai.metadata");
    }

    private AiGateway twoChannels(Recorder interactive, boolean interactiveOn, Recorder metadata, boolean metadataOn,
                                  int perMinute) {
        return new AiGateway(new AiChannels(
                channel(Kind.INTERACTIVE, settings(interactiveOn, AiProviderType.OPENAI, null, "sk-hosted-secret",
                        "gpt-x", null), interactive, perMinute),
                channel(Kind.METADATA, settings(metadataOn, AiProviderType.OPENAI_COMPATIBLE,
                        "http://host.docker.internal:11434/v1", "local-secret", "llama-local", "nomic-embed"),
                        metadata, perMinute),
                false), audit, json);
    }

    private static AiProperties interactiveProps(boolean enabled, String embeddingModel, Integer perMinute) {
        return new AiProperties(enabled, AiProviderType.OPENAI, null, "sk-hosted-secret", "gpt-x", embeddingModel,
                null, null, null, null, null, perMinute, null, null, null, null);
    }

    private static AiMetadataProperties metadataProps(Boolean enabled, String model, String embeddingModel,
                                                      Integer perMinute) {
        return new AiMetadataProperties(enabled, null, "http://host.docker.internal:11434/v1/", "local-secret", model,
                embeddingModel, 300, null, null, null, null, perMinute, null);
    }

    @Test
    void everyFeatureBelongsToOneChannel() {
        assertThat(Feature.ASK.channel()).isEqualTo(Kind.INTERACTIVE);
        assertThat(Feature.EXPLAIN.channel()).isEqualTo(Kind.INTERACTIVE);
        assertThat(Feature.TABLE_DESCRIPTION.channel()).isEqualTo(Kind.METADATA);
        assertThat(Feature.GLOSSARY_DRAFT.channel()).isEqualTo(Kind.METADATA);
        assertThat(Feature.EMBEDDING.channel()).isEqualTo(Kind.METADATA);
    }

    @Test
    void callsGoToTheFeaturesChannelAndAreAuditedWithIt() {
        Recorder hosted = new Recorder("hosted");
        Recorder local = new Recorder("local");
        AiGateway ai = twoChannels(hosted, true, local, true, 30);
        assertThat(ai.complete("bob", Feature.ASK, PROMPT, null).json().get("by").asString()).isEqualTo("hosted");
        assertThat(ai.complete("bob", Feature.EXPLAIN, PROMPT, null).json().get("by").asString())
                .isEqualTo("hosted");
        assertThat(ai.complete("bob", Feature.TABLE_DESCRIPTION, PROMPT, null).json().get("by").asString())
                .isEqualTo("local");
        assertThat(ai.complete("bob", Feature.GLOSSARY_DRAFT, PROMPT, null).json().get("by").asString())
                .isEqualTo("local");
        assertThat(ai.embed("bob", List.of("a"), EmbeddingTask.QUERY, null, null)).hasSize(1);
        assertThat(hosted.calls).containsExactly("complete", "complete");
        assertThat(local.calls).containsExactly("complete", "complete", "embed");
        assertThat(ai.embeddingModel()).isEqualTo("nomic-embed");
        assertThat(ai.settings(Feature.ASK).model()).isEqualTo("gpt-x");
        assertThat(ai.settings(Feature.GLOSSARY_DRAFT).model()).isEqualTo("llama-local");
        verify(audit).record(eq("bob"), eq("AI_REQUEST"), eq("AI_FEATURE"), eq("GLOSSARY_DRAFT"),
                eq(AuditService.Outcome.SUCCESS), argThat((Map<String, ?> d) -> "METADATA".equals(d.get("channel"))
                        && "llama-local".equals(d.get("model"))));
        verify(audit).record(eq("bob"), eq("AI_REQUEST"), eq("AI_FEATURE"), eq("EMBEDDING"),
                eq(AuditService.Outcome.SUCCESS), argThat((Map<String, ?> d) -> "METADATA".equals(d.get("channel"))
                        && "nomic-embed".equals(d.get("model"))));
        assertThatThrownBy(() -> ai.complete("bob", Feature.EMBEDDING, PROMPT, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void metadataOnALocalModelWorksWhileTheInteractiveChannelIsOff() {
        Recorder hosted = new Recorder("hosted");
        Recorder local = new Recorder("local");
        AiGateway ai = twoChannels(hosted, false, local, true, 30);
        assertThatThrownBy(() -> ai.admit(ANALYST, Feature.ASK)).isInstanceOfSatisfying(AiException.class,
                e -> assertThat(e.reason()).isEqualTo("NOT_CONFIGURED"));
        assertThatThrownBy(() -> ai.complete("bob", Feature.EXPLAIN, PROMPT, null))
                .isInstanceOf(AiException.class);
        assertThat(ai.enabled(Feature.ASK)).isFalse();
        ai.admit(ADMIN, Feature.TABLE_DESCRIPTION);
        ai.requireEnabled(Feature.EMBEDDING);
        assertThat(ai.complete("ann", Feature.TABLE_DESCRIPTION, PROMPT, null).text()).contains("local");
        assertThat(ai.embeddingsConfigured()).isTrue();
        assertThat(hosted.calls).isEmpty();

        AiStatus status = ai.status(ADMIN);
        assertThat(status.enabled()).isTrue();
        assertThat(status.provider()).isNull();
        assertThat(status.model()).isNull();
        assertThat(status.features()).containsExactly("TABLE_DESCRIPTIONS");
        assertThat(ai.status(ANALYST).features()).isEmpty();
        assertThat(status.channels()).extracting(ChannelStatus::name, ChannelStatus::enabled)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("INTERACTIVE", false),
                        org.assertj.core.groups.Tuple.tuple("METADATA", true));
    }

    @Test
    void theInteractiveChannelWorksWhileMetadataIsSwitchedOff() {
        Recorder hosted = new Recorder("hosted");
        Recorder local = new Recorder("local");
        AiGateway ai = twoChannels(hosted, true, local, false, 30);
        ai.admit(ANALYST, Feature.ASK);
        assertThatThrownBy(() -> ai.admit(ADMIN, Feature.GLOSSARY_DRAFT)).isInstanceOf(AiException.class);
        assertThatThrownBy(() -> ai.requireEnabled(Feature.TABLE_DESCRIPTION)).isInstanceOf(AiException.class);
        assertThat(ai.embeddingsConfigured()).isFalse();
        assertThat(ai.embeddingModel()).isNull();
        assertThatThrownBy(() -> ai.embed("a", List.of("x"), EmbeddingTask.QUERY, null, null))
                .isInstanceOfSatisfying(AiException.class, e -> assertThat(e.reason()).isEqualTo("NOT_CONFIGURED"));
        assertThat(ai.status(ADMIN).features()).containsExactly("ASK", "EXPLAIN");
        assertThat(local.calls).isEmpty();
    }

    @Test
    void eachChannelHasItsOwnRateLimit() {
        AiGateway ai = twoChannels(new Recorder("hosted"), true, new Recorder("local"), true, 1);
        ai.admit(ADMIN, Feature.ASK);
        ai.admit(ADMIN, Feature.TABLE_DESCRIPTION);
        assertThatThrownBy(() -> ai.admit(ADMIN, Feature.EXPLAIN)).isInstanceOfSatisfying(AiException.class,
                e -> assertThat(e.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        assertThatThrownBy(() -> ai.admit(ADMIN, Feature.GLOSSARY_DRAFT)).isInstanceOfSatisfying(AiException.class,
                e -> assertThat(e.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(audit).record(eq("ann"), eq("AI_REQUEST"), eq("AI_FEATURE"), eq("GLOSSARY_DRAFT"),
                eq(AuditService.Outcome.DENIED), argThat((Map<String, ?> d) -> "METADATA".equals(d.get("channel"))));
        AiChannels shared = AiChannels.shared(settings(true, AiProviderType.OPENAI, null, "k", "m", null),
                new Recorder("x"), 5);
        assertThat(shared.interactive().limiter()).isNotSameAs(shared.metadata().limiter());
        assertThat(shared.of(Kind.METADATA)).isSameAs(shared.metadata());
    }

    @Test
    void theStatusReportsBothChannelsWithoutKeysOrUrls() {
        AiGateway ai = twoChannels(new Recorder("hosted"), true, new Recorder("local"), true, 30);
        AiStatus status = ai.status(ADMIN);
        assertThat(status.enabled()).isTrue();
        assertThat(status.provider()).isEqualTo("OPENAI");
        assertThat(status.model()).isEqualTo("gpt-x");
        assertThat(status.features()).containsExactly("TABLE_DESCRIPTIONS", "ASK", "EXPLAIN");
        ChannelStatus interactive = status.channels().get(0);
        assertThat(interactive.name()).isEqualTo("INTERACTIVE");
        assertThat(interactive.features()).containsExactly("ASK", "EXPLAIN");
        assertThat(interactive.embeddingModel()).isNull();
        ChannelStatus metadata = status.channels().get(1);
        assertThat(metadata.name()).isEqualTo("METADATA");
        assertThat(metadata.provider()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(metadata.model()).isEqualTo("llama-local");
        assertThat(metadata.embeddingModel()).isEqualTo("nomic-embed");
        assertThat(metadata.sharedWithInteractive()).isFalse();
        assertThat(metadata.features()).containsExactly("TABLE_DESCRIPTION", "GLOSSARY_DRAFT", "EMBEDDING", "DOCUMENT_READ");
        String serialized = json.writeValueAsString(status);
        assertThat(serialized).doesNotContain("sk-hosted-secret", "local-secret", "host.docker.internal", "11434");

        AiStatus off = twoChannels(new Recorder("a"), false, new Recorder("b"), false, 30).status(ADMIN);
        assertThat(off.enabled()).isFalse();
        assertThat(off.features()).isEmpty();
        assertThat(off.channels()).allSatisfy(c -> {
            assertThat(c.enabled()).isFalse();
            assertThat(c.provider()).isNull();
            assertThat(c.model()).isNull();
        });
    }

    // ---- configuration ------------------------------------------------------------------------------------------

    @Test
    void anUnconfiguredMetadataChannelFallsBackToTheInteractiveSettings() {
        AiChannels channels = AiConfig.channels(interactiveProps(true, "text-embedding-3-small", 12),
                AiMetadataProperties.unset(), json, "v1beta", Clock.systemUTC());
        assertThat(channels.metadataShared()).isTrue();
        AiSettings metadata = channels.metadata().settings();
        assertThat(metadata.enabled()).isTrue();
        assertThat(metadata.provider()).isEqualTo(AiProviderType.OPENAI);
        assertThat(metadata.model()).isEqualTo("gpt-x");
        assertThat(metadata.embeddingModel()).isEqualTo("text-embedding-3-small");
        assertThat(channels.metadata().source()).isEqualTo("easybi.ai");
        assertThat(channels.interactive().settings().embeddingModel()).isNull();
        assertThat(channels.interactive().limiter()).isNotSameAs(channels.metadata().limiter());
        assertThat(channels.metadata().canEmbed()).isTrue();
        assertThat(channels.interactive().canEmbed()).isFalse();

        // Only the embedding model applies while easybi.ai.metadata.enabled is blank.
        AiChannels override = AiConfig.channels(interactiveProps(true, "old-embed", null),
                metadataProps(null, "ignored-model", "new-embed", null), json, "v1beta", Clock.systemUTC());
        assertThat(override.metadataShared()).isTrue();
        assertThat(override.metadata().settings().model()).isEqualTo("gpt-x");
        assertThat(override.metadata().settings().embeddingModel()).isEqualTo("new-embed");

        AiChannels off = AiConfig.channels(interactiveProps(false, "e", null), null, json, "v1beta",
                Clock.systemUTC());
        assertThat(off.metadata().enabled()).isFalse();
        assertThatThrownBy(() -> off.metadata().provider().complete(PROMPT)).isInstanceOf(AiException.class);
    }

    @Test
    void aDedicatedMetadataChannelHasItsOwnSettingsAndProvider() {
        AiChannels channels = AiConfig.channels(interactiveProps(false, "old-embed", 30),
                metadataProps(true, "llama3.1:8b", null, null), json, "v1beta", Clock.systemUTC());
        assertThat(channels.metadataShared()).isFalse();
        assertThat(channels.interactive().enabled()).isFalse();
        AiSettings metadata = channels.metadata().settings();
        assertThat(metadata.enabled()).isTrue();
        assertThat(metadata.provider()).isEqualTo(AiProviderType.OPENAI_COMPATIBLE);
        assertThat(metadata.baseUrl()).isEqualTo("http://host.docker.internal:11434/v1");
        assertThat(metadata.model()).isEqualTo("llama3.1:8b");
        assertThat(metadata.embeddingModel()).isEqualTo("old-embed");
        assertThat(metadata.timeout().toSeconds()).isEqualTo(300);
        assertThat(channels.metadata().source()).isEqualTo("easybi.ai.metadata");
        assertThat(channels.metadata().provider()).isNotSameAs(channels.interactive().provider());

        AiChannels gemini = AiConfig.channels(interactiveProps(true, null, null),
                new AiMetadataProperties(true, AiProviderType.GEMINI, null, "g-key", "gemini-x", "gemini-embedding",
                        null, null, null, null, null, 3, null), json, "v1beta", Clock.systemUTC());
        assertThat(gemini.metadata().provider().getClass().getSimpleName())
                .isEqualTo("GeminiInteractionsProvider");
        assertThat(gemini.metadata().canEmbed()).isTrue();

        AiChannels switchedOff = AiConfig.channels(interactiveProps(true, "e", null),
                metadataProps(false, null, null, null), json, "v1beta", Clock.systemUTC());
        assertThat(switchedOff.metadataShared()).isFalse();
        assertThat(switchedOff.metadata().enabled()).isFalse();
        assertThat(switchedOff.interactive().enabled()).isTrue();
    }

    @Test
    void aMisconfiguredMetadataChannelRefusesToStartAndNamesItsOwnProperties() {
        AiMetadataProperties noModel = new AiMetadataProperties(true, AiProviderType.OPENAI_COMPATIBLE, null, null,
                null, null, null, null, null, null, null, null, null);
        assertThatThrownBy(() -> AiConfig.channels(interactiveProps(false, null, null), noModel, json, "v1beta",
                Clock.systemUTC())).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("easybi.ai.metadata.base-url")
                .hasMessageContaining("easybi.ai.metadata.model");
        assertThat(noModel.toString()).doesNotContain("local-secret");
        assertThat(metadataProps(true, "m", null, null).toString()).doesNotContain("local-secret").contains("***");
    }

    @Test
    void startupLogsNameModelsButNeverKeysOrUrls() {
        Logger logger = (Logger) LoggerFactory.getLogger(AiConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            AiMetadataProperties ignored = metadataProps(null, "ignored", null, null);
            AiConfig.logChannels(AiConfig.channels(interactiveProps(true, "e", null), ignored, json, "v1beta",
                    Clock.systemUTC()), ignored);
            AiConfig.logChannels(AiConfig.channels(interactiveProps(false, null, null), null, json, "v1beta",
                    Clock.systemUTC()), null);
            AiMetadataProperties local = metadataProps(true, "llama", "nomic", null);
            AiConfig.logChannels(AiConfig.channels(interactiveProps(true, null, null), local, json, "v1beta",
                    Clock.systemUTC()), local);
            AiMetadataProperties off = metadataProps(false, null, null, null);
            AiConfig.logChannels(AiConfig.channels(interactiveProps(true, null, null), off, json, "v1beta",
                    Clock.systemUTC()), off);
            List<String> lines = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
            assertThat(String.join("\n", lines))
                    .contains("use the interactive channel (provider OPENAI, model gpt-x, embedding model e)")
                    .contains("are ignored while easybi.ai.metadata.enabled is blank")
                    .contains("use the interactive channel, which is off")
                    .contains("AI metadata channel enabled: provider OPENAI_COMPATIBLE, model llama, "
                            + "embedding model nomic")
                    .contains("AI metadata channel disabled")
                    .doesNotContain("sk-hosted-secret", "local-secret", "host.docker.internal");
        } finally {
            logger.detachAppender(appender);
        }
    }
}
