package com.easybi.ai;

import com.easybi.ai.provider.AiProvider;
import com.easybi.ai.provider.AiSettings;

/**
 * One AI channel: its settings, provider and per-user rate limiter. EasyBI has two (see {@link AiChannels}).
 *
 * @param source the property group the settings come from ({@code easybi.ai} or {@code easybi.ai.metadata}); a
 *               metadata channel that falls back to the interactive settings says {@code easybi.ai}
 */
public record AiChannel(Kind kind, AiSettings settings, AiProvider provider, AiRateLimiter limiter, String source) {

    /** INTERACTIVE: the app's hosted API model. METADATA: ingestion and metadata building, maybe a local model. */
    public enum Kind { INTERACTIVE, METADATA }

    public boolean enabled() {
        return settings.enabled();
    }

    /** True when the channel is on, has an embedding model, and its provider can embed. */
    public boolean canEmbed() {
        return settings.enabled() && settings.embeddingModel() != null && provider.supportsEmbeddings();
    }
}
