package com.easybi.ai;

import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.ResponseFormatMode;
import com.easybi.ai.provider.TokenLimitParam;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The metadata AI channel ({@code easybi.ai.metadata.*}): table and column descriptions, glossary drafts and
 * embeddings, often on a local OpenAI-compatible model. {@code enabled} has three states:
 * <ul>
 *   <li>blank (default): not configured; metadata features use the interactive channel ({@code easybi.ai.*}) and
 *       every other setting here except {@code embedding-model} is ignored;</li>
 *   <li>{@code true}: a channel of its own with these settings, checked at startup like {@code easybi.ai.*};</li>
 *   <li>{@code false}: metadata features are off, whatever the interactive channel does.</li>
 * </ul>
 * {@code embeddingModel} falls back to {@code easybi.ai.embedding-model}; {@code rateLimitPerMinute} to
 * {@code easybi.ai.rate-limit-per-minute}. The API key is never logged or returned.
 */
@ConfigurationProperties("easybi.ai.metadata")
public record AiMetadataProperties(Boolean enabled, AiProviderType provider, String baseUrl, String apiKey,
                                   String model, String embeddingModel, Integer timeoutSeconds,
                                   Integer maxOutputTokens, String temperature, TokenLimitParam tokenLimitParam,
                                   ResponseFormatMode responseFormat, Integer rateLimitPerMinute,
                                   AiProperties.Gemini gemini) {

    public AiMetadataProperties {
        provider = provider == null ? AiProviderType.OPENAI_COMPATIBLE : provider;
        baseUrl = AiProperties.blankToNull(baseUrl);
        apiKey = AiProperties.blankToNull(apiKey);
        model = AiProperties.blankToNull(model);
        embeddingModel = AiProperties.blankToNull(embeddingModel);
        temperature = AiProperties.blankToNull(temperature);
        gemini = gemini == null ? new AiProperties.Gemini(null, null, null) : gemini;
    }

    /** Nothing set: metadata features use the interactive channel. */
    public static AiMetadataProperties unset() {
        return new AiMetadataProperties(null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** True when a channel-specific setting is present (ignored while {@code enabled} is blank). */
    boolean hasChannelSettings() {
        return baseUrl != null || apiKey != null || model != null;
    }

    /** Never prints the API key. */
    @Override
    public String toString() {
        return "AiMetadataProperties[enabled=" + enabled + ", provider=" + provider + ", model=" + model
                + ", apiKey=" + (apiKey == null ? "none" : "***") + "]";
    }
}
