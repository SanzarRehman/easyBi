package com.easybi.ai;

import com.easybi.ai.embedding.EmbeddingProperties;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiProvider;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.GeminiInteractionsProvider;
import com.easybi.ai.provider.OpenAiCompatibleProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/** Resolves the AI settings (failing fast when an enabled assistant is misconfigured) and picks the provider. */
@Configuration(proxyBeanMethods = false)
public class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);

    @Bean
    AiSettings aiSettings(AiProperties p) {
        AiSettings settings = settings(p);
        if (settings.enabled()) {
            if (!settings.problems().isEmpty()) {
                throw new IllegalStateException("The AI assistant is enabled (easybi.ai.enabled=true) but not "
                        + "configured correctly: " + String.join("; ", settings.problems()));
            }
            log.info("AI assistant enabled: provider {}, model {}", settings.provider(), settings.model());
        } else {
            log.info("AI assistant disabled (easybi.ai.enabled=false)");
        }
        return settings;
    }

    static AiSettings settings(AiProperties p) {
        return AiSettings.resolve(p.enabled(), p.provider(), p.baseUrl(), p.apiKey(), p.model(), p.embeddingModel(),
                p.timeoutSeconds(), p.maxOutputTokens(), p.temperature(), p.tokenLimitParam(), p.responseFormat(),
                p.gemini().apiVersion(), p.gemini().apiRevision(), p.gemini().thinkingLevel());
    }

    @Bean
    AiProvider aiProvider(AiSettings settings, JsonMapper json, EmbeddingProperties embeddings) {
        if (!settings.enabled()) {
            return (AiPrompt prompt) -> {
                throw AiException.notConfigured();
            };
        }
        return settings.provider() == AiProviderType.GEMINI
                ? new GeminiInteractionsProvider(settings, json, embeddings.geminiApiVersion())
                : new OpenAiCompatibleProvider(settings, json);
    }
}
