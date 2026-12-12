package com.easybi.knowledge;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Knowledge preparation limits ({@code easybi.knowledge.*}).
 *
 * @param joinCheckMaxChecks      value checks one join check runs to find new joins, at most (scoring suggested
 *                                joins is not counted)
 * @param joinCheckSampleValues   distinct values of the referencing column checked per join
 * @param joinCheckTimeoutSeconds timeout of each check statement
 * @param documentMaxMb           largest knowledge document accepted for upload
 * @param documentChunkChars      characters of one chunk of document text (the unit a fact cites)
 * @param documentMaxChunks       chunks of one document the AI reads, at most (the rest is kept, not read)
 * @param documentChunksPerCall   chunks sent in one model call
 */
@ConfigurationProperties("easybi.knowledge")
public record KnowledgeProperties(Integer joinCheckMaxChecks, Integer joinCheckSampleValues,
                                  Integer joinCheckTimeoutSeconds, Integer documentMaxMb, Integer documentChunkChars,
                                  Integer documentMaxChunks, Integer documentChunksPerCall) {

    public KnowledgeProperties {
        joinCheckMaxChecks = clamp(joinCheckMaxChecks, 300, 0, 5_000);
        joinCheckSampleValues = clamp(joinCheckSampleValues, 1_000, 10, 100_000);
        joinCheckTimeoutSeconds = clamp(joinCheckTimeoutSeconds, 20, 1, 600);
        documentMaxMb = clamp(documentMaxMb, 20, 1, 100);
        documentChunkChars = clamp(documentChunkChars, 6_000, 1_000, 30_000);
        documentMaxChunks = clamp(documentMaxChunks, 60, 1, 1_000);
        documentChunksPerCall = clamp(documentChunksPerCall, 2, 1, 10);
    }

    private static int clamp(Integer value, int fallback, int min, int max) {
        return value == null ? fallback : Math.max(min, Math.min(max, value));
    }
}
