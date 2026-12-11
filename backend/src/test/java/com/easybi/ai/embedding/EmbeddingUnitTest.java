package com.easybi.ai.embedding;

import com.easybi.ai.embedding.EmbeddingProperties.IndexType;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmbeddingUnitTest {

    @Test
    void vectorsAreWrittenAsPgvectorText() {
        assertThat(VectorSupport.literal(new float[] {0.5f, -1f, Float.NaN, Float.POSITIVE_INFINITY}))
                .isEqualTo("[0.5,-1.0,0,0]");
        assertThat(VectorSupport.literal(new float[0])).isEqualTo("[]");
    }

    @Test
    void largeVectorsUseHalfPrecisionOrExactSearch() {
        assertThat(VectorSupport.type(1536)).isEqualTo("vector(1536)");
        assertThat(VectorSupport.type(3072)).isEqualTo("halfvec(3072)");
        assertThat(VectorSupport.type(8000)).isEqualTo("vector");
        assertThat(VectorSupport.distance("e.embedding", 64))
                .isEqualTo("(e.embedding)::vector(64) <=> cast(:q as vector(64))");
        assertThat(VectorSupport.indexName(768)).isEqualTo("ix_ai_embedding_vec_d768");
    }

    @Test
    void embeddingSettingsHaveSafeDefaultsAndLimits() {
        EmbeddingProperties d = new EmbeddingProperties(null, null, null, null, null, null, " ", null);
        assertThat(d.dimensions()).isNull();
        assertThat(d.batchSize()).isEqualTo(64);
        assertThat(d.requestsPerMinute()).isEqualTo(60);
        assertThat(d.maxRetries()).isEqualTo(3);
        assertThat(d.scopeSchemas()).isEmpty();
        assertThat(d.indexType()).isEqualTo(IndexType.HNSW);
        assertThat(d.geminiApiVersion()).isEqualTo("v1beta");
        assertThat(d.maxTextChars()).isEqualTo(2000);
        EmbeddingProperties big = new EmbeddingProperties(99_999, 9_999, 0, 99, List.of(" a ", ""),
                IndexType.IVFFLAT, " v1 ", 99_999);
        assertThat(big.dimensions()).isEqualTo(16_000);
        assertThat(big.batchSize()).isEqualTo(256);
        assertThat(big.requestsPerMinute()).isEqualTo(60);
        assertThat(big.maxRetries()).isEqualTo(10);
        assertThat(big.scopeSchemas()).containsExactly("a");
        assertThat(big.geminiApiVersion()).isEqualTo("v1");
        assertThat(big.maxTextChars()).isEqualTo(8000);
        assertThat(new EmbeddingProperties(0, 0, null, -1, null, null, null, 5).maxTextChars()).isEqualTo(2000);
    }

    @Test
    void retrievalSettingsAreClampedAndDescribed() {
        RetrievalProperties r = new RetrievalProperties(0, -1.0, 2.0, null, 9_999, 3.0);
        assertThat(r.rrfK()).isEqualTo(60);
        assertThat(r.keywordWeight()).isEqualTo(1.0);
        assertThat(r.vectorWeight()).isEqualTo(2.0);
        assertThat(r.glossaryWeight()).isEqualTo(3.0);
        assertThat(r.vectorPool()).isEqualTo(500);
        assertThat(r.minDatasetSimilarity()).isEqualTo(0.5);
        assertThat(r.describe()).containsKeys("rrfK", "keywordWeight", "vectorWeight", "glossaryWeight",
                "vectorPool", "minDatasetSimilarity");
    }

    @Test
    void identifiersBecomeWordsAndTextsAreHashed() {
        assertThat(EmbeddingDocuments.words("act_ru_task")).isEqualTo("act ru task");
        assertThat(EmbeddingDocuments.words("orderDate")).isEqualTo("order date");
        assertThat(EmbeddingDocuments.sha256("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
