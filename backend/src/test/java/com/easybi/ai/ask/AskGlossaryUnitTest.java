package com.easybi.ai.ask;

import com.easybi.ai.embedding.RetrievalProperties;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AskGlossaryUnitTest {

    @Test
    void tablesOfGlossaryTermsComeFirstWithTheDefaultWeights() {
        RetrievalProperties p = RetrievalProperties.defaults();
        double[] weights = {p.keywordWeight(), p.vectorWeight(), p.glossaryWeight()};
        // Pinned table 1 is last by keyword and absent by meaning, but the glossary weight puts it first.
        Map<Long, Double> fused = CatalogRetriever.fuse(List.of(List.of(2L, 3L, 4L, 1L), List.of(3L, 2L),
                List.of(1L)), weights, p.rrfK());
        assertThat(fused.keySet()).containsExactly(1L, 2L, 3L, 4L);
        assertThat(fused.get(2L)).isEqualTo(1.0 / 61 + 1.0 / 62);
    }

    @Test
    void fusionAddsUpRanksAcrossListsAndIgnoresRepeats() {
        Map<Long, Double> fused = CatalogRetriever.fuse(List.of(List.of(1L, 2L, 2L, 3L), List.of(3L, 2L)),
                new double[] {1, 1}, 1);
        // 1: 1/2; 2: 1/3 + 1/3; 3: 1/4 + 1/2
        assertThat(fused.keySet()).containsExactly(3L, 2L, 1L);
        assertThat(CatalogRetriever.fuse(List.of(List.of(), List.of()), new double[] {1, 1}, 60)).isEmpty();
        // A weight of 0 switches a list off.
        assertThat(CatalogRetriever.fuse(List.of(List.of(1L), List.of(2L)), new double[] {0, 1}, 60).keySet())
                .containsExactly(2L, 1L);
    }

    @Test
    void retrievalSettingsHaveSafeDefaults() {
        RetrievalProperties p = RetrievalProperties.defaults();
        assertThat(p.rrfK()).isEqualTo(60);
        assertThat(p.glossaryWeight()).isEqualTo(3.0);
        assertThat(p.vectorPool()).isEqualTo(60);
        assertThat(new RetrievalProperties(-1, -1.0, 2.0, null, 9999, 7.0).describe())
                .containsEntry("rrfK", 60).containsEntry("keywordWeight", 1.0).containsEntry("vectorWeight", 2.0)
                .containsEntry("vectorPool", 500).containsEntry("minDatasetSimilarity", 0.5);
    }

    @Test
    void theGlossaryBlockIsOnlyAddedWhenTermsMatched() {
        JsonMapper json = JsonMapper.builder().build();
        assertThat(AskPrompts.glossary(List.of(), json)).isEmpty();
        String block = AskPrompts.glossary(List.of(Map.of("term", "Revenue", "definition", "Money <in>")), json);
        assertThat(block).startsWith("The glossary block").contains("<data name=\"glossary\">")
                .contains("\\u003cin\\u003e").endsWith("</data>\n\n");
    }
}
