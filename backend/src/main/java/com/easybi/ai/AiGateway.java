package com.easybi.ai;

import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.provider.AiCompletion;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.AiJson;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.EmbeddingTask;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one way features reach the model: picks the feature's channel ({@link Feature#channel()}), checks it is
 * configured, applies that channel's per-user rate limit, calls its provider, parses JSON defensively, and writes an
 * {@code AI_REQUEST} audit event for every call (feature, channel, provider, model, token counts, time, outcome and
 * a hash of the prompt; never prompt text or data values).
 */
@Service
public class AiGateway {

    /** What a call is for; each feature belongs to one channel. */
    public enum Feature {
        TABLE_DESCRIPTION(Kind.METADATA), ASK(Kind.INTERACTIVE), EXPLAIN(Kind.INTERACTIVE),
        GLOSSARY_DRAFT(Kind.METADATA), EMBEDDING(Kind.METADATA), DOCUMENT_READ(Kind.METADATA);

        private final Kind channel;

        Feature(Kind channel) {
            this.channel = channel;
        }

        public Kind channel() {
            return channel;
        }
    }

    /**
     * {@code enabled}: at least one channel is on. {@code provider} and {@code model}: the interactive channel's
     * (null when it is off). {@code features}: what this user can use. {@code channels}: both channels.
     */
    public record AiStatus(boolean enabled, String provider, String model, List<String> features,
                           List<ChannelStatus> channels) {
    }

    /**
     * One channel, never its base URL or key. {@code features} are the {@link Feature}s routed to it;
     * {@code sharedWithInteractive}: the metadata channel is not configured and uses the interactive settings.
     */
    public record ChannelStatus(String name, boolean enabled, String provider, String model, String embeddingModel,
                                boolean sharedWithInteractive, List<String> features) {
    }

    private final AiChannelRegistry channels;
    private final AuditService audit;
    private final JsonMapper json;

    @Autowired
    public AiGateway(AiChannelRegistry channels, AuditService audit, JsonMapper json) {
        this.channels = channels;
        this.audit = audit;
        this.json = json;
    }

    /** Fixed channels (tests). */
    public AiGateway(AiChannels channels, AuditService audit, JsonMapper json) {
        this(new AiChannelRegistry(channels), audit, json);
    }

    /** The channel a feature runs on now (the AI settings can change at runtime; keep the result for one call). */
    public AiChannel channel(Feature feature) {
        return channels.current().of(feature.channel());
    }

    /** The settings of the feature's channel. */
    public AiSettings settings(Feature feature) {
        return channel(feature).settings();
    }

    public boolean enabled(Feature feature) {
        return channel(feature).enabled();
    }

    /** The feature's channel is configured, else 503 NOT_CONFIGURED. */
    public void requireEnabled(Feature feature) {
        if (!enabled(feature)) {
            throw AiException.notConfigured();
        }
    }

    /** For interactive requests: configured, and within the caller's per-minute allowance on that channel. */
    public void admit(AppUser user, Feature feature) {
        AiChannel channel = channel(feature);
        if (!channel.enabled()) {
            throw AiException.notConfigured();
        }
        if (!channel.limiter().tryAcquire(user.id())) {
            audit.record(user.username(), "AI_REQUEST", "AI_FEATURE", feature.name(), AuditService.Outcome.DENIED,
                    Map.of("feature", feature.name(), "channel", feature.channel().name(), "reason", "RATE_LIMITED"));
            throw new AiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                    "Too many AI requests; wait a minute and try again");
        }
    }

    /**
     * For background jobs that act for a user (building a dashboard): like {@link #admit}, but answers false instead
     * of failing when the caller's per-minute allowance is used up, so the job can wait. Not audited when refused.
     */
    public boolean tryAdmit(AppUser user, Feature feature) {
        AiChannel channel = channel(feature);
        if (!channel.enabled()) {
            throw AiException.notConfigured();
        }
        return channel.limiter().tryAcquire(user.id());
    }

    /**
     * Counts the tokens of every model call this thread makes until the meter is closed (reported by the provider,
     * else estimated at four characters a token). For budgets across several Ask questions, such as a dashboard
     * build. Meters do not nest: a new one replaces the thread's current one.
     */
    public static Meter meter() {
        Meter meter = new Meter();
        METER.set(meter);
        return meter;
    }

    private static final ThreadLocal<Meter> METER = new ThreadLocal<>();

    /** Tokens and model calls counted on one thread; see {@link #meter()}. */
    public static final class Meter implements AutoCloseable {
        private long tokens;
        private int calls;

        public long tokens() {
            return tokens;
        }

        public int calls() {
            return calls;
        }

        void add(AiPrompt prompt, AiCompletion completion) {
            calls++;
            Integer total = completion.usage().totalTokens();
            if (total == null && completion.usage().inputTokens() != null) {
                total = completion.usage().inputTokens()
                        + (completion.usage().outputTokens() == null ? 0 : completion.usage().outputTokens());
            }
            tokens += total != null ? total
                    : (chars(prompt) + (completion.text() == null ? 0 : completion.text().length())) / 4;
        }

        @Override
        public void close() {
            if (METER.get() == this) {
                METER.remove();
            }
        }
    }

    /**
     * Calls the model. {@code context} adds non-sensitive identifiers to the audit event (table or dataset ids).
     * The completion's {@code json} is the first JSON object in the answer, or null.
     */
    public AiCompletion complete(String actor, Feature feature, AiPrompt prompt, Map<String, ?> context) {
        if (feature == Feature.EMBEDDING) {
            throw new IllegalArgumentException("Embeddings go through embed()");
        }
        AiChannel channel = channel(feature);
        if (!channel.enabled()) {
            throw AiException.notConfigured();
        }
        AiSettings settings = channel.settings();
        Instant start = Instant.now();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("feature", feature.name());
        details.put("channel", channel.kind().name());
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
            AiCompletion completion = channel.provider().complete(prompt);
            completion = completion.withJson(AiJson.firstObject(completion.text(), json).orElse(null));
            Meter meter = METER.get();
            if (meter != null) {
                meter.add(prompt, completion);
            }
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

    /** True when the metadata channel is on, has an embedding model and its provider can embed. */
    public boolean embeddingsConfigured() {
        return channel(Feature.EMBEDDING).canEmbed();
    }

    /** The embedding model documents and questions are embedded with, or null when embeddings are off. */
    public String embeddingModel() {
        AiChannel channel = channel(Feature.EMBEDDING);
        return channel.canEmbed() ? channel.settings().embeddingModel() : null;
    }

    /**
     * Embeds texts on the metadata channel: catalog documents and Ask's questions alike, so their vectors are
     * comparable. Audited like every model call ({@code AI_REQUEST}, feature EMBEDDING: channel, provider, model,
     * number of texts, characters, time and outcome; never the texts).
     */
    public List<float[]> embed(String actor, List<String> texts, EmbeddingTask task, Integer dimensions,
                               Map<String, ?> context) {
        AiChannel channel = channel(Feature.EMBEDDING);
        AiSettings settings = channel.settings();
        if (!channel.canEmbed()) {
            throw settings.enabled() ? AiException.unsupported("No embedding model is configured "
                    + "(easybi.ai.metadata.embedding-model or easybi.ai.embedding-model), or the provider cannot "
                    + "embed") : AiException.notConfigured();
        }
        Instant start = Instant.now();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("feature", Feature.EMBEDDING.name());
        details.put("channel", channel.kind().name());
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
            List<float[]> vectors = channel.provider().embed(texts, task, dimensions);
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

    /** What the caller can use, and both channels; never a base URL or key. */
    public AiStatus status(AppUser user) {
        AiChannels channels = this.channels.current();
        AiChannel interactive = channels.interactive();
        AiChannel metadata = channels.metadata();
        List<String> features = new ArrayList<>();
        if (metadata.enabled() && (user.hasRole(Role.PLATFORM_ADMIN) || user.hasRole(Role.DATA_ADMIN))) {
            features.add("TABLE_DESCRIPTIONS");
        }
        if (interactive.enabled()) {
            features.addAll(List.of("ASK", "EXPLAIN"));
        }
        List<ChannelStatus> list = List.of(channelStatus(interactive, false),
                channelStatus(metadata, channels.metadataShared()));
        return new AiStatus(interactive.enabled() || metadata.enabled(),
                interactive.enabled() ? interactive.settings().provider().name() : null,
                interactive.enabled() ? interactive.settings().model() : null, List.copyOf(features), list);
    }

    private static ChannelStatus channelStatus(AiChannel channel, boolean shared) {
        List<String> routed = Arrays.stream(Feature.values()).filter(f -> f.channel() == channel.kind())
                .map(Feature::name).toList();
        AiSettings s = channel.settings();
        if (!s.enabled()) {
            return new ChannelStatus(channel.kind().name(), false, null, null, null, shared, routed);
        }
        return new ChannelStatus(channel.kind().name(), true, s.provider().name(), s.model(),
                channel.canEmbed() ? s.embeddingModel() : null, shared, routed);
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
