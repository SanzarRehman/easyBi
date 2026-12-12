package com.easybi.ai.ask;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiCompletion.Usage;
import com.easybi.ai.provider.AiPrompt.AiMessage;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgentUnitTest {

    @Test
    void limitsHaveCheapDefaultsAndAreClamped() {
        AgentProperties d = AgentProperties.defaults();
        assertThat(d.enabled()).isTrue();
        assertThat(d.maxSteps()).isEqualTo(8);
        assertThat(d.maxPreviews()).isEqualTo(3);
        assertThat(d.tokenBudget()).isEqualTo(150_000);
        AgentProperties wild = new AgentProperties(false, 500, 0, -1, 10_000, 1, 1, 1, 1, -5, 10_000);
        assertThat(wild.enabled()).isFalse();
        assertThat(wild.maxSteps()).isEqualTo(20);
        assertThat(wild.maxActionsPerStep()).isEqualTo(1);
        assertThat(wild.maxPreviews()).isZero();
        assertThat(wild.previewRows()).isEqualTo(100);
        assertThat(wild.tokenBudget()).isEqualTo(150_000);
        assertThat(wild.maxSeconds()).isEqualTo(280);
        assertThat(d.withEnabled(false).enabled()).isFalse();
        assertThat(d.withEnabled(false).maxSteps()).isEqualTo(8);
        assertThat(d.describe()).containsEntry("enabled", true).containsEntry("maxSteps", 8);
    }

    @Test
    void longToolResultsAreCutAndSaySo() {
        assertThat(AskAgent.capped("short", 100)).isEqualTo("short");
        assertThat(AskAgent.capped("x".repeat(50), 10)).startsWith("xxxxxxxxxx\n[cut:");
    }

    @Test
    void tokensAreCountedAsReportedOrEstimated() {
        AskAgent.Usage usage = new AskAgent.Usage();
        usage.add(new AiCompletion("{}", null, new Usage(1000, 200, 1200), "stop", "m"), "sys", List.of());
        assertThat(usage.prompt).isEqualTo(1000);
        assertThat(usage.completion).isEqualTo(200);
        assertThat(usage.spent(1200)).isTrue();
        assertThat(usage.spent(0)).isFalse();
        AskAgent.Usage estimated = new AskAgent.Usage();
        estimated.add(new AiCompletion("x".repeat(40), null, Usage.UNKNOWN, "stop", "m"), "s".repeat(400),
                List.of(AiMessage.user("u".repeat(400))));
        assertThat(estimated.prompt).isNull();
        assertThat(estimated.total).isEqualTo(210);
    }

    @Test
    void theSystemPromptStatesTheLimitsAndKeepsTheSharedRules() {
        String system = AgentPrompts.system(LocalDate.of(2026, 1, 2), AgentProperties.defaults());
        assertThat(system).contains("at most 4 per step").contains("at most 8 steps").contains("at most 3 per question")
                .contains("join_path").contains(AskPrompts.PATH_DATASET_JSON).contains("Today is 2026-01-02");
        assertThat(AgentPrompts.first("ctx\n", "Q?", "[]")).isEqualTo("ctx\nQuestion: Q?\n\nSearch results for the "
                + "question:\n[]");
    }
}
