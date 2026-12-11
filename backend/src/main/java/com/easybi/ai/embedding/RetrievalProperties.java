package com.easybi.ai.embedding;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How Ask finds catalog tables and datasets ({@code easybi.ai.retrieval.*}): reciprocal-rank fusion of three ranked
 * lists, each list adding {@code weight / (rrfK + rank)} to a table's score.
 *
 * @param rrfK                 the RRF constant: larger values flatten the difference between ranks
 * @param keywordWeight        weight of the full-text and trigram ranking
 * @param vectorWeight         weight of the embedding-similarity ranking (used only when embeddings are available)
 * @param glossaryWeight       weight of the tables mapped to approved glossary terms named in the question
 * @param vectorPool           nearest embedded objects (tables, columns, glossary terms) read per question
 * @param minDatasetSimilarity cosine similarity (0-1) above which a dataset is offered on meaning alone
 */
@ConfigurationProperties("easybi.ai.retrieval")
public record RetrievalProperties(Integer rrfK, Double keywordWeight, Double vectorWeight, Double glossaryWeight,
                                  Integer vectorPool, Double minDatasetSimilarity) {

    public RetrievalProperties {
        rrfK = rrfK == null || rrfK < 1 ? 60 : rrfK;
        keywordWeight = weight(keywordWeight, 1.0);
        vectorWeight = weight(vectorWeight, 1.0);
        glossaryWeight = weight(glossaryWeight, 3.0);
        vectorPool = vectorPool == null || vectorPool < 1 ? 60 : Math.min(vectorPool, 500);
        minDatasetSimilarity = minDatasetSimilarity == null || minDatasetSimilarity < 0 || minDatasetSimilarity > 1
                ? 0.5 : minDatasetSimilarity;
    }

    public static RetrievalProperties defaults() {
        return new RetrievalProperties(null, null, null, null, null, null);
    }

    /** The settings as recorded with an eval run. */
    public Map<String, Object> describe() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("rrfK", rrfK);
        map.put("keywordWeight", keywordWeight);
        map.put("vectorWeight", vectorWeight);
        map.put("glossaryWeight", glossaryWeight);
        map.put("vectorPool", vectorPool);
        map.put("minDatasetSimilarity", minDatasetSimilarity);
        return map;
    }

    private static double weight(Double value, double fallback) {
        return value == null || value < 0 ? fallback : value;
    }
}
