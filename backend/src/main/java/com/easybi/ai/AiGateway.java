package com.easybi.ai;

import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiJson;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiProvider;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.EmbeddingTask;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one way features reach the model: checks the assistant is configured, applies the per-user rate limit, calls
 * the provider, parses JSON defensively, and writes an {@code AI_REQUEST} audit event for every call (feature,
 * provider, model, token counts, time, outcome and a hash of the prompt; never prompt text or data values).
 */
@Service
public class AiGateway {

    public enum Feature { TABLE_DESCRIPTION, ASK, EXPLAIN, GLOSSARY_DRAFT, EMBEDDING }

    public record AiStatus(boolean enabled, String provider, String model, List<String> features) {
    }

    private final AiSettings settings;
    private final AiProvider provider;
    private final AiRateLimiter limiter;
    private final AuditService audit;
    private final JsonMapper json;

    public AiGateway(AiSettings settings, AiProvider provider, AuditService audit, JsonMapper json,
                     AiProperties properties) {
        this.settings = settings;
        this.provider = provider;
        this.limiter = new AiRateLimiter(properties.rateLimitPerMinute() == null ? 30
                : properties.rateLimitPerMinute(), Clock.systemUTC());
        this.audit = audit;
        this.json = json;
    }

    public AiSettings settings() {
        return settings;
    }

    public void requireEnabled() {
        if (!settings.enabled()) {
            throw AiException.notConfigured();
        }
    }

    /** For interactive requests: configured, and within the caller's per-minute allowance. */
    public void admit(AppUser user, Feature feature) {
        requireEnabled();
        if (!limiter.tryAcquire(user.id())) {
            audit.record(user.username(), "AI_REQUEST", "AI_FEATURE", feature.name(), AuditService.Outcome.DENIED,
                    Map.of("feature", feature.name(), "reason", "RATE_LIMITED"));
            throw new AiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many AI requests; wait a minute and try again");
        }
    }

    /**
     * Calls the model. {@code context} adds non-sensitive identifiers to the audit event (table or dataset ids).
     * The completion's {@code json} is the first JSON object in the answer, or null.
     */
    public AiCompletion complete(String actor, Feature feature, AiPrompt prompt, Map<String, ?> context) {
        requireEnabled();
        Instant start = Instant.now();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("feature", feature.name());
        details.put("provider", settings.provider().name());
        details.put("model", settings.model());
        details.put("promptHash", hash(prompt));
        details.put("promptChars", chars(prompt));
        if (context != null) {
            context.forEach((k, v) -> {
                if (v != null) {
                    details.put(k, v);
                }
            });
        }
        try {
            AiCompletion completion = provider.complete(prompt);
            completion = completion.withJson(AiJson.firstObject(completion.text(), json).orElse(null));
            details.put("millis", Duration.between(start, Instant.now()).toMillis());
            putIfPresent(details, "promptTokens", completion.usage().inputTokens());
            putIfPresent(details, "completionTokens", completion.usage().outputTokens());
            putIfPresent(details, "totalTokens", completion.usage().totalTokens());
            putIfPresent(details, "finishReason", completion.finishReason());
            details.put("jsonFound", completion.json() != null);
            audit.record(actor, "AI_REQUEST", "AI_FEATURE", feature.name(), AuditService.Outcome.SUCCESS, details);
            return completion;
        } catch (ApiException e) {
            details.put("millis", Duration.between(start, Instant.now()).toMillis());
            details.put("reason", e instanceof AiException ai ? ai.reason() : e.status().name());
            audit.record(actor, "AI_REQUEST", "AI_FEATURE", feature.name(), AuditService.Outcome.FAILURE, details);
            throw e;
        } catch (RuntimeException e) {
            details.put("millis", Duration.between(start, Instant.now()).toMillis());
            details.put("reason", "UNEXPECTED");
            audit.record(actor, "AI_REQUEST", "AI_FEATURE", feature.name(), AuditService.Outcome.FAILURE, details);
            throw AiException.providerFailed();
        }
    }

    /** True when the assistant is on, an embedding model is configured and the provider can embed. */
    public boolean embeddingsConfigured() {
        return settings.enabled() && settings.embeddingModel() != null && provider.supportsEmbeddings();
    }

    /**
     * Embeds texts with the configured embedding model, audited like every model call ({@code AI_REQUEST}, feature
     * EMBEDDING: provider, model, number of texts, characters, time and outcome; never the texts).
     */
    public List<float[]> embed(String actor, List<String> texts, EmbeddingTask task, Integer dimensions,
                               Map<String, ?> context) {
        if (!embeddingsConfigured()) {
            throw settings.enabled() ? AiException.unsupported("No embedding model is configured "
                    + "(easybi.ai.embedding-model)") : AiException.notConfigured();
        }
        Instant start = Instant.now();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("feature", Feature.EMBEDDING.name());
        details.put("provider", settings.provider().name());
        details.put("model", settings.embeddingModel());
        details.put("task", task.name());
        details.put("texts", texts.size());
        details.put("chars", texts.stream().mapToInt(String::length).sum());
        if (context != null) {
            context.forEach((k, v) -> {
                if (v != null) {
                    details.put(k, v);
                }
            });
        }
        try {
            List<float[]> vectors = provider.embed(texts, task, dimensions);
            details.put("millis", Duration.between(start, Instant.now()).toMillis());
            details.put("dimension", vectors.isEmpty() ? 0 : vectors.getFirst().length);
            audit.record(actor, "AI_REQUEST", "AI_FEATURE", Feature.EMBEDDING.name(), AuditService.Outcome.SUCCESS,
                    details);
            return vectors;
        } catch (ApiException e) {
            details.put("millis", Duration.between(start, Instant.now()).toMillis());
            details.put("reason", e instanceof AiException ai ? ai.reason() : e.status().name());
            audit.record(actor, "AI_REQUEST", "AI_FEATURE", Feature.EMBEDDING.name(), AuditService.Outcome.FAILURE,
                    details);
            throw e;
        } catch (RuntimeException e) {
            details.put("millis", Duration.between(start, Instant.now()).toMillis());
            details.put("reason", "UNEXPECTED");
            audit.record(actor, "AI_REQUEST", "AI_FEATURE", Feature.EMBEDDING.name(), AuditService.Outcome.FAILURE,
                    details);
            throw AiException.providerFailed();
        }
    }

    /** What the caller can use; never the base URL or key. */
    public AiStatus status(AppUser user) {
        if (!settings.enabled()) {
            return new AiStatus(false, null, null, List.of());
        }
        List<String> features = new ArrayList<>(List.of("ASK", "EXPLAIN"));
        if (user.hasRole(Role.PLATFORM_ADMIN) || user.hasRole(Role.DATA_ADMIN)) {
            features.addFirst("TABLE_DESCRIPTIONS");
        }
        return new AiStatus(true, settings.provider().name(), settings.model(), List.copyOf(features));
    }

    private static void putIfPresent(Map<String, Object> details, String key, Object value) {
        if (value != null) {
            details.put(key, value);
        }
    }

    private static int chars(AiPrompt prompt) {
        int n = prompt.system() == null ? 0 : prompt.system().length();
        for (AiPrompt.AiMessage m : prompt.messages()) {
            n += m.text().length();
        }
        return n;
    }

    static String hash(AiPrompt prompt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(String.valueOf(prompt.system()).getBytes(StandardCharsets.UTF_8));
            for (AiPrompt.AiMessage m : prompt.messages()) {
                digest.update((byte) 0);
                digest.update(m.text().getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
