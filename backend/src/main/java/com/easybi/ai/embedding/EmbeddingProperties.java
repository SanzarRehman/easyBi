package com.easybi.ai.embedding;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Embeddings for hybrid retrieval ({@code easybi.ai.embeddings.*}). Embeddings run on the metadata AI channel:
 * its provider, and {@code easybi.ai.metadata.embedding-model} (falling back to {@code easybi.ai.embedding-model});
 * without a model retrieval stays keyword-only. Ask's questions are embedded on the same channel and model.
 *
 * @param dimensions          vector length to ask the model for (OpenAI {@code dimensions}, Gemini
 *                            {@code outputDimensionality}); blank: the model's own length
 * @param batchSize           texts per embeddings request (1-256)
 * @param requestsPerMinute   embeddings requests the background job sends per minute at most
 * @param maxRetries          retries of a rate-limited or failed batch, with a growing pause
 * @param scopeSchemas        SQL LIKE patterns of the catalog schemas whose tables and columns are embedded (none =
 *                            every schema); glossary terms and datasets are always embedded
 * @param indexType           HNSW (default), IVFFLAT or NONE (exact search)
 * @param geminiApiVersion    path version of Google's embeddings API (default v1beta)
 * @param maxTextChars        characters of one embedded text at most
 */
@ConfigurationProperties("easybi.ai.embeddings")
public record EmbeddingProperties(Integer dimensions, Integer batchSize, Integer requestsPerMinute, Integer maxRetries,
                                  List<String> scopeSchemas, IndexType indexType, String geminiApiVersion,
                                  Integer maxTextChars) {

    public enum IndexType { HNSW, IVFFLAT, NONE }

    public EmbeddingProperties {
        dimensions = dimensions == null || dimensions < 1 ? null : Math.min(dimensions, 16_000);
        batchSize = batchSize == null || batchSize < 1 ? 64 : Math.min(batchSize, 256);
        requestsPerMinute = requestsPerMinute == null || requestsPerMinute < 1 ? 60 : requestsPerMinute;
        maxRetries = maxRetries == null || maxRetries < 0 ? 3 : Math.min(maxRetries, 10);
        scopeSchemas = scopeSchemas == null ? List.of()
                : scopeSchemas.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        indexType = indexType == null ? IndexType.HNSW : indexType;
        geminiApiVersion = geminiApiVersion == null || geminiApiVersion.isBlank() ? "v1beta" : geminiApiVersion.trim();
        maxTextChars = maxTextChars == null || maxTextChars < 100 ? 2000 : Math.min(maxTextChars, 8000);
    }
}
