package com.easybi.ai;

import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.provider.AiProvider;
import com.easybi.ai.provider.AiSettings;
import java.time.Clock;

/**
 * The two AI channels: {@code interactive} (Ask, Explain, Home, conversations, eval) and {@code metadata} (table
 * descriptions, glossary drafts, embeddings). {@code metadataShared} is true when the metadata channel is not
 * configured and uses the interactive settings (it still has a rate limiter of its own).
 */
public record AiChannels(AiChannel interactive, AiChannel metadata, boolean metadataShared) {

    public AiChannel of(Kind kind) {
        return kind == Kind.INTERACTIVE ? interactive : metadata;
    }

    /**
     * Both channels on the same settings and provider, each with its own limiter of {@code perMinute} requests per
     * user: what an unconfigured metadata channel looks like (also handy in tests).
     */
    public static AiChannels shared(AiSettings settings, AiProvider provider, int perMinute) {
        return new AiChannels(
                new AiChannel(Kind.INTERACTIVE, settings, provider, new AiRateLimiter(perMinute, Clock.systemUTC()),
                        "easybi.ai"),
                new AiChannel(Kind.METADATA, settings, provider, new AiRateLimiter(perMinute, Clock.systemUTC()),
                        "easybi.ai"),
                true);
    }
}
