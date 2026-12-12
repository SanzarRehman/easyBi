package com.easybi.ai.embedding;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Request and response shapes of {@code /api/ai/embeddings}. */
public final class EmbeddingApi {

    private EmbeddingApi() {
    }

    /** @param full embed every object again, even when its text did not change */
    public record RebuildRequest(Boolean full) {
    }

    /**
     * A background embedding job. {@code total} objects are in scope; {@code processed} of them were looked at:
     * {@code embedded} (new or changed text), {@code unchanged} (skipped) or {@code failed}. {@code removed} counts
     * stored embeddings of objects that are gone. {@code requests}: calls made to the embeddings API.
     */
    public record JobView(long id, String status, String model, boolean fullRebuild, String triggeredBy, int total,
                          int processed, int embedded, int unchanged, int removed, int failed, int requests,
                          Integer dimension, boolean cancelRequested, OffsetDateTime startedAt,
                          OffsetDateTime finishedAt, String lastError) {
    }

    /** Objects of one type in scope, and how many have an embedding under the current model. */
    public record ObjectCount(String type, int total, int embedded) {
    }

    /**
     * Whether hybrid retrieval is on. {@code retrievalMode} is HYBRID when embeddings can be searched, else
     * KEYWORD_ONLY; {@code reason} says why not (AI_DISABLED, NO_EMBEDDING_MODEL, PROVIDER_UNSUPPORTED,
     * PGVECTOR_MISSING, NOT_EMBEDDED, REINDEX_REQUIRED: the stored vectors were made by another model or with another
     * dimension, so they are ignored until a rebuild), {@code message} in words.
     */
    public record Status(boolean available, String retrievalMode, String reason, String message, String provider,
                         String model, Integer configuredDimensions, Integer dimension, boolean pgvector,
                         String indexType, boolean indexPresent, List<String> scopeSchemas,
                         List<ObjectCount> objects, JobView lastJob, Map<String, Object> retrieval) {
    }
}
