package com.easybi.ai.explain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NarrativeUnitTest {

    @Test
    void narrativesKeepTheFirstSentences() {
        assertThat(ExplainService.firstSentences("One. Two! Three? Four.", 2)).isEqualTo("One. Two!");
        assertThat(ExplainService.firstSentences("  Only one sentence  ", 2)).isEqualTo("Only one sentence");
        assertThat(ExplainService.firstSentences("a".repeat(700), 2)).hasSize(601).endsWith("…");
    }
}
