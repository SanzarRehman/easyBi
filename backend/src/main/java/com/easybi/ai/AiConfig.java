package com.easybi.ai;

import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.embedding.EmbeddingProperties;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiProvider;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.GeminiInteractionsProvider;
import com.easybi.ai.provider.OpenAiCompatibleProvider;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds the two AI channels (failing fast when an enabled channel is misconfigured) and logs, once, which model
 * each one uses. Never logs keys or base URLs.
 *
 * <ul>
 *   <li>interactive: {@code easybi.ai.*}, as before;</li>
 *   <li>metadata: {@code easybi.ai.metadata.*} when {@code easybi.ai.metadata.enabled} is set, otherwise the
 *       interactive settings. Its embedding model is {@code easybi.ai.metadata.embedding-model}, falling back to
 *       {@code easybi.ai.embedding-model}.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);
    static final String INTERACTIVE = "easybi.ai";
    static final String METADATA = "easybi.ai.metadata";

    @Bean
    AiChannels aiChannels(AiProperties p, AiMetadataProperties m, JsonMapper json, EmbeddingProperties embeddings) {
        AiChannels channels = channels(p, m, json, embeddings.geminiApiVersion(), Clock.systemUTC());
        logChannels(channels, m);
        return channels;
    }

    /** Resolves and checks both channels; throws when an enabled one is misconfigured. */
    static AiChannels channels(AiProperties p, AiMetadataProperties m, JsonMapper json, String geminiEmbeddingVersion,
                               Clock clock) {
        AiMetadataProperties meta = m == null ? AiMetadataProperties.unset() : m;
        AiSettings interactive = check(interactiveSettings(p), INTERACTIVE);
        String embeddingModel = meta.embeddingModel() != null ? meta.embeddingModel() : p.embeddingModel();
        boolean shared = meta.enabled() == null;
        AiSettings metadata = shared ? interactive.withEmbeddingModel(embeddingModel)
                : check(metadataSettings(meta, embeddingModel), METADATA);
        int interactiveRate = rate(p.rateLimitPerMinute(), 30);
        int metadataRate = rate(meta.rateLimitPerMinute(), interactiveRate);
        return new AiChannels(
                new AiChannel(Kind.INTERACTIVE, interactive, provider(interactive, json, geminiEmbeddingVersion),
                        new AiRateLimiter(interactiveRate, clock), INTERACTIVE),
                new AiChannel(Kind.METADATA, metadata, provider(metadata, json, geminiEmbeddingVersion),
                        new AiRateLimiter(metadataRate, clock), shared ? INTERACTIVE : METADATA),
                shared);
    }

    /** The interactive channel never embeds: embeddings belong to the metadata channel. */
    static AiSettings interactiveSettings(AiProperties p) {
        return AiSettings.resolve(INTERACTIVE, p.enabled(), p.provider(), p.baseUrl(), p.apiKey(), p.model(), null,
                p.timeoutSeconds(), p.maxOutputTokens(), p.temperature(), p.tokenLimitParam(), p.responseFormat(),
                p.gemini().apiVersion(), p.gemini().apiRevision(), p.gemini().thinkingLevel());
    }

    static AiSettings metadataSettings(AiMetadataProperties m, String embeddingModel) {
        return AiSettings.resolve(METADATA, Boolean.TRUE.equals(m.enabled()), m.provider(), m.baseUrl(), m.apiKey(),
                m.model(), embeddingModel, m.timeoutSeconds(), m.maxOutputTokens(), m.temperature(),
                m.tokenLimitParam(), m.responseFormat(), m.gemini().apiVersion(), m.gemini().apiRevision(),
                m.gemini().thinkingLevel());
    }

    private static AiSettings check(AiSettings settings, String prefix) {
        if (settings.enabled() && !settings.problems().isEmpty()) {
            throw new IllegalStateException("The AI channel " + prefix + " is enabled (" + prefix + ".enabled=true) "
                    + "but not configured correctly: " + String.join("; ", settings.problems()));
        }
        return settings;
    }

    static AiProvider provider(AiSettings settings, JsonMapper json, String geminiEmbeddingVersion) {
        if (!settings.enabled()) {
            return (AiPrompt prompt) -> {
                throw AiException.notConfigured();
            };
        }
        return settings.provider() == AiProviderType.GEMINI
                ? new GeminiInteractionsProvider(settings, json, geminiEmbeddingVersion)
                : new OpenAiCompatibleProvider(settings, json);
    }

    private static int rate(Integer configured, int fallback) {
        return configured == null || configured < 1 ? fallback : configured;
    }

    /** One line per channel at startup: provider and models only, never keys or URLs. */
    static void logChannels(AiChannels channels, AiMetadataProperties m) {
        AiSettings i = channels.interactive().settings();
        if (i.enabled()) {
            log.info("AI interactive channel enabled: provider {}, model {}", i.provider(), i.model());
        } else {
            log.info("AI interactive channel disabled (easybi.ai.enabled=false)");
        }
        AiSettings md = channels.metadata().settings();
        if (channels.metadataShared()) {
            if (m != null && m.hasChannelSettings()) {
                log.warn("easybi.ai.metadata.* settings are ignored while easybi.ai.metadata.enabled is blank");
            }
            log.info("AI metadata channel not configured (easybi.ai.metadata.enabled is blank): descriptions, "
                    + "glossary drafts and embeddings use the interactive channel{}", md.enabled()
                    ? " (provider " + md.provider() + ", model " + md.model() + ", embedding model "
                    + md.embeddingModel() + ")" : ", which is off");
        } else if (md.enabled()) {
            log.info("AI metadata channel enabled: provider {}, model {}, embedding model {}", md.provider(),
                    md.model(), md.embeddingModel());
        } else {
            log.info("AI metadata channel disabled (easybi.ai.metadata.enabled=false): descriptions, glossary "
                    + "drafts and embeddings are off");
        }
    }
}
