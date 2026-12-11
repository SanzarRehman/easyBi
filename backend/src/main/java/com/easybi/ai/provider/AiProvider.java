package com.easybi.ai.provider;

import java.util.List;

/**
 * A model service. Implementations translate {@link AiPrompt} into their wire protocol and failures into
 * {@link AiException}s whose messages are safe to show (never the key, never the provider's raw body).
 */
public interface AiProvider {

    AiCompletion complete(AiPrompt prompt);

    default boolean supportsEmbeddings() {
        return false;
    }

    /** One vector per text, in order. */
    default List<float[]> embed(List<String> texts) {
        throw AiException.unsupported("Embeddings are not available with this AI provider");
    }
}
