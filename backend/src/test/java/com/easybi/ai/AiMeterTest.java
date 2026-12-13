package com.easybi.ai;

import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiPrompt.AiMessage;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.audit.AuditService;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** The token meter of background builds and the non-failing rate-limit admission. */
class AiMeterTest {

    private final AuditService audit = mock(AuditService.class);
    private final Deque<AiCompletion.Usage> usages = new ArrayDeque<>();

    private AiGateway gateway(boolean enabled, int perMinute) {
        AiSettings settings = AiSettings.resolve(enabled, AiProviderType.OPENAI_COMPATIBLE, "http://stub", null,
                "m", null, null, null, null, null, null, null, null, null);
        return new AiGateway(AiChannels.shared(settings, prompt -> new AiCompletion("{\"a\": 1}", null,
                usages.removeFirst(), "stop", "m"), perMinute), audit, JsonMapper.builder().build());
    }

    private static AiPrompt prompt(String text) {
        return new AiPrompt("sys", List.of(AiMessage.user(text)), null, null);
    }

    @Test
    void theMeterCountsReportedOrEstimatedTokensOnThisThreadUntilClosed() {
        AiGateway ai = gateway(true, 30);
        usages.add(new AiCompletion.Usage(5, 3, 8));
        usages.add(new AiCompletion.Usage(10, 2, null));
        usages.add(new AiCompletion.Usage(null, null, null));
        usages.add(new AiCompletion.Usage(1, 1, 2));
        try (AiGateway.Meter meter = AiGateway.meter()) {
            ai.complete("alice", Feature.ASK, prompt("q"), Map.of());
            ai.complete("alice", Feature.ASK, prompt("q"), Map.of());
            // Nothing reported: (3 system + 40 message + 8 answer characters) / 4.
            ai.complete("alice", Feature.ASK, prompt("x".repeat(40)), Map.of());
            assertThat(meter.calls()).isEqualTo(3);
            assertThat(meter.tokens()).isEqualTo(8 + 12 + 12);
        }
        AiGateway.Meter after = AiGateway.meter();
        after.close();
        ai.complete("alice", Feature.ASK, prompt("q"), Map.of());
        assertThat(after.calls()).isZero();
    }

    @Test
    void tryAdmitAnswersFalseWithoutAuditingAndFailsWhenOff() {
        AiGateway ai = gateway(true, 1);
        AppUser user = new AppUser(7, "bob", "Bob", "", true, Set.of(Role.ANALYST));
        assertThat(ai.tryAdmit(user, Feature.ASK)).isTrue();
        assertThat(ai.tryAdmit(user, Feature.ASK)).isFalse();
        verify(audit, never()).record(eq("bob"), eq("AI_REQUEST"), any(), any(), any(), anyMap());
        assertThatThrownBy(() -> gateway(false, 1).tryAdmit(user, Feature.ASK)).isInstanceOf(AiException.class);
    }
}
