package com.easybi.ai.settings;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** The AI settings API (PLATFORM_ADMIN only). No response ever carries an API key. */
public final class AiSettingsApi {

    private AiSettingsApi() {
    }

    /**
     * The settings to save for one channel, replacing what was saved before. A null or blank field means "use the
     * environment value". {@code apiKey}: a new key; blank or absent keeps the saved one, unless {@code keyAction}
     * is CLEAR (use no key at all) or ENVIRONMENT (forget the saved key and use the environment's).
     *
     * @param enabled ON, OFF, or (metadata only) SHARED: use the interactive channel's settings
     */
    public record UpdateRequest(String enabled, String provider, String baseUrl, String apiKey, String keyAction,
                                String model, String embeddingModel, Integer timeoutSeconds, Integer maxOutputTokens,
                                String temperature, String tokenLimitParam, String responseFormat,
                                Integer rateLimitPerMinute, String geminiApiVersion, String geminiApiRevision,
                                String geminiThinkingLevel) {
    }

    /**
     * One setting: the value saved in the app (null: none), the environment's value, and which applies
     * ({@code UI} or {@code ENVIRONMENT}).
     */
    public record Field(Object value, Object environment, String source) {
    }

    /** Whether a key applies, where it comes from (UI, ENVIRONMENT or NONE: cleared in the app), its last 4. */
    public record KeyView(boolean apiKeySet, String last4, String source, boolean environmentKeySet) {
    }

    /** What the channel runs with now (after precedence and provider defaults); base URL without credentials. */
    public record Effective(boolean enabled, boolean sharedWithInteractive, String provider, String baseUrl,
                            String model, String embeddingModel, int timeoutSeconds, int maxOutputTokens,
                            Double temperature, String tokenLimitParam, String responseFormat, int rateLimitPerMinute,
                            String geminiApiVersion, String geminiApiRevision, String geminiThinkingLevel) {
    }

    public record ChannelView(String channel, Map<String, Field> fields, KeyView apiKey, Effective effective,
                              boolean savedInUi, String updatedBy, Instant updatedAt) {
    }

    /** Both channels, and the choices the form offers. */
    public record SettingsView(List<ChannelView> channels, List<String> providers, List<String> tokenLimitParams,
                               List<String> responseFormats, List<String> thinkingLevels, boolean secretKeyConfigured) {
    }

    /**
     * After a save or reset. {@code embeddingModelChanged}: the metadata channel embeds with another model now;
     * stored vectors of the old one are ignored (REINDEX_REQUIRED) until the embeddings are rebuilt.
     */
    public record SaveResult(SettingsView settings, boolean embeddingModelChanged, String previousEmbeddingModel,
                             String embeddingModel) {
    }

    /** @param kind COMPLETION (default) or EMBEDDING */
    public record TestRequest(String kind) {
    }

    /** {@code message}: what went wrong, without secrets, or a short confirmation. */
    public record TestResult(boolean ok, String channel, String kind, String provider, String model, long millis,
                             String message) {
    }
}
