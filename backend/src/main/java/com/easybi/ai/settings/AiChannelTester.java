package com.easybi.ai.settings;

import com.easybi.ai.AiChannel;
import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.AiChannelRegistry;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.EmbeddingTask;
import com.easybi.ai.settings.AiSettingsApi.TestRequest;
import com.easybi.ai.settings.AiSettingsApi.TestResult;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * "Test connection": one tiny request through a channel's provider as it is now (the saved settings), only when an
 * administrator asks. A completion ("ping") or, with kind EMBEDDING, one embedding. Answers ok or a message without
 * secrets; audited as {@code AI_SETTINGS_TEST}.
 */
@Service
public class AiChannelTester {

    static final AiPrompt PING = new AiPrompt(
            "This is a connection test. Reply with the JSON object {\"ok\": true} and nothing else.",
            List.of(AiPrompt.AiMessage.user("ping")), null, null);

    private final AiChannelRegistry registry;
    private final AuditService audit;

    public AiChannelTester(AiChannelRegistry registry, AuditService audit) {
        this.registry = registry;
        this.audit = audit;
    }

    public TestResult test(AppUser user, Kind kind, TestRequest body) {
        String what = body == null || body.kind() == null || body.kind().isBlank() ? "COMPLETION"
                : body.kind().trim().toUpperCase(Locale.ROOT);
        if (!what.equals("COMPLETION") && !what.equals("EMBEDDING")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "kind must be COMPLETION or EMBEDDING");
        }
        AiChannel channel = registry.current().of(kind);
        AiSettings s = channel.settings();
        boolean embedding = what.equals("EMBEDDING");
        String model = embedding ? s.embeddingModel() : s.model();
        Instant start = Instant.now();
        TestResult result;
        if (!channel.enabled()) {
            result = fail(kind, what, null, null, 0, "The " + label(kind) + " channel is off");
        } else if (embedding && !channel.canEmbed()) {
            result = fail(kind, what, s.provider().name(), model, 0,
                    "No embedding model is set for this channel, or its provider cannot embed");
        } else {
            try {
                if (embedding) {
                    channel.provider().embed(List.of("ping"), EmbeddingTask.QUERY, null);
                } else {
                    channel.provider().complete(PING);
                }
                result = new TestResult(true, kind.name(), what, s.provider().name(), model, millis(start),
                        embedding ? "The provider returned an embedding" : "The provider answered");
            } catch (ApiException e) {
                result = fail(kind, what, s.provider().name(), model, millis(start), scrub(e.getMessage(), s));
            } catch (RuntimeException e) {
                result = fail(kind, what, s.provider().name(), model, millis(start),
                        "The AI provider failed to answer");
            }
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("channel", kind.name());
        details.put("kind", what);
        details.put("ok", result.ok());
        if (result.provider() != null) {
            details.put("provider", result.provider());
        }
        if (model != null) {
            details.put("model", model);
        }
        audit.record(user.username(), "AI_SETTINGS_TEST", "AI_CHANNEL", kind.name(),
                result.ok() ? AuditService.Outcome.SUCCESS : AuditService.Outcome.FAILURE, details);
        return result;
    }

    private static TestResult fail(Kind kind, String what, String provider, String model, long millis, String msg) {
        return new TestResult(false, kind.name(), what, provider, model, millis, msg);
    }

    /** Provider messages are already safe; this also removes the key in case one ever slips in. */
    static String scrub(String message, AiSettings settings) {
        if (message == null) {
            return AiException.providerFailed().getMessage();
        }
        String m = message;
        if (settings.apiKey() != null && !settings.apiKey().isBlank()) {
            m = m.replace(settings.apiKey(), "***");
        }
        return m.length() > 300 ? m.substring(0, 300) : m;
    }

    private static long millis(Instant start) {
        return Duration.between(start, Instant.now()).toMillis();
    }

    private static String label(Kind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }
}
