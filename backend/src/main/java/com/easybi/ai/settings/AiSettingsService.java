package com.easybi.ai.settings;

import com.easybi.ai.AiChannel;
import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.AiChannelRegistry;
import com.easybi.ai.AiChannels;
import com.easybi.ai.AiConfig;
import com.easybi.ai.AiMetadataProperties;
import com.easybi.ai.AiProperties;
import com.easybi.ai.embedding.EmbeddingProperties;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.ResponseFormatMode;
import com.easybi.ai.provider.TokenLimitParam;
import com.easybi.ai.settings.AiChannelOverride.KeyMode;
import com.easybi.ai.settings.AiSettingsApi.ChannelView;
import com.easybi.ai.settings.AiSettingsApi.Effective;
import com.easybi.ai.settings.AiSettingsApi.Field;
import com.easybi.ai.settings.AiSettingsApi.KeyView;
import com.easybi.ai.settings.AiSettingsApi.SaveResult;
import com.easybi.ai.settings.AiSettingsApi.SettingsView;
import com.easybi.ai.settings.AiSettingsApi.UpdateRequest;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.connection.SecretCipher;
import com.easybi.identity.AppUser;
import java.time.Clock;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads and changes the AI channel settings an administrator saves in the app. A save is checked (field by field,
 * then as a whole channel, exactly like the environment at startup), stored, and applied at once by swapping the
 * channels atomically; requests already running finish on the channel they started with. Every change is audited
 * (fields changed, never the key). Saves are serialised, so two administrators cannot interleave.
 */
@Service
public class AiSettingsService {

    private static final Logger log = LoggerFactory.getLogger(AiSettingsService.class);

    private final AiChannelRegistry registry;
    private final AiSettingsStore store;
    private final AiProperties environment;
    private final AiMetadataProperties metadataEnvironment;
    private final JsonMapper json;
    private final String geminiEmbeddingVersion;
    private final SecretCipher cipher;
    private final AuditService audit;

    public AiSettingsService(AiChannelRegistry registry, AiSettingsStore store, AiProperties environment,
                             AiMetadataProperties metadataEnvironment, JsonMapper json, EmbeddingProperties embeddings,
                             SecretCipher cipher, AuditService audit) {
        this.registry = registry;
        this.store = store;
        this.environment = environment;
        this.metadataEnvironment = metadataEnvironment == null ? AiMetadataProperties.unset() : metadataEnvironment;
        this.json = json;
        this.geminiEmbeddingVersion = embeddings.geminiApiVersion();
        this.cipher = cipher;
        this.audit = audit;
    }

    public SettingsView view() {
        Map<Kind, AiSettingsStore.Saved> saved = store.load();
        AiChannels channels = registry.current();
        return new SettingsView(List.of(channelView(Kind.INTERACTIVE, saved, channels),
                channelView(Kind.METADATA, saved, channels)), names(AiProviderType.values()),
                names(TokenLimitParam.values()), names(ResponseFormatMode.values()),
                AiSettings.GEMINI_THINKING_LEVELS.stream().sorted().toList(), cipher.configured());
    }

    public synchronized SaveResult update(AppUser user, Kind kind, UpdateRequest body) {
        if (body == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The settings are missing");
        }
        Map<Kind, AiSettingsStore.Saved> saved = store.load();
        AiChannelOverride before = overrideOf(saved, kind);
        AiChannelOverride after = AiSettingsValidator.validate(kind, body, before);
        Map<Kind, AiChannelOverride> next = overrides(saved);
        next.put(kind, after);
        AiChannels channels = build(next);
        requireKeysStayWithTheirHosts(registry.current(), channels, body.apiKey());
        store.save(kind, after, user.username());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("channel", kind.name());
        details.put("changes", AiSettingsDiff.changes(before, after));
        return apply(user, kind, channels, "AI_SETTINGS_UPDATE", details);
    }

    /** Forgets what was saved in the app for the channel: the environment applies again. */
    public synchronized SaveResult reset(AppUser user, Kind kind) {
        Map<Kind, AiSettingsStore.Saved> saved = store.load();
        Map<Kind, AiChannelOverride> next = overrides(saved);
        AiChannelOverride before = next.remove(kind);
        AiChannels channels;
        try {
            channels = build(next);
        } catch (ApiException e) {
            throw new ApiException(HttpStatus.CONFLICT, "The environment settings of this channel are not valid on "
                    + "their own, so it cannot be reset: " + e.getMessage());
        }
        store.delete(kind);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("channel", kind.name());
        details.put("changes", AiSettingsDiff.changes(before, AiChannelOverride.NONE));
        return apply(user, kind, channels, "AI_SETTINGS_RESET", details);
    }

    private SaveResult apply(AppUser user, Kind kind, AiChannels channels, String action, Map<String, Object> details) {
        String previousEmbedding = embeddingModel(registry.current());
        AiChannels now = registry.replace(channels);
        String embedding = embeddingModel(now);
        boolean embeddingChanged = !Objects.equals(previousEmbedding, embedding);
        details.put("embeddingModelChanged", embeddingChanged);
        audit.record(user.username(), action, "AI_CHANNEL", kind.name(), AuditService.Outcome.SUCCESS, details);
        AiSettings s = now.of(kind).settings();
        log.info("AI {} channel settings changed in the app by {}: {}", kind, user.username(),
                s.enabled() ? "provider " + s.provider() + ", model " + s.model() : "off");
        return new SaveResult(view(), embeddingChanged, previousEmbedding, embedding);
    }

    /**
     * An API key that was not typed in this request may only go where it already went, or (the environment's key)
     * to the environment's own provider and host. Otherwise an administrator, who can never read a key, could
     * still send it to a server of their choosing by changing the base URL or provider and keeping the key.
     */
    void requireKeysStayWithTheirHosts(AiChannels before, AiChannels after, String typedKey) {
        String typed = typedKey == null || typedKey.isBlank() ? null : typedKey.trim();
        AiChannels environmentOnly = environmentChannels();
        for (Kind k : Kind.values()) {
            AiSettings now = after.of(k).settings();
            String key = now.apiKey();
            if (key == null || key.isBlank() || key.equals(typed)) {
                continue;
            }
            if (alreadyGoesThere(before, key, destination(now))) {
                continue;
            }
            if (environmentOnly != null) {
                AiSettings env = environmentOnly.of(k).settings();
                if (key.equals(env.apiKey()) && destination(now).equals(destination(env))) {
                    continue;
                }
            }
            throw new ApiException(HttpStatus.BAD_REQUEST, "Enter the API key again: the " + k.name()
                    .toLowerCase(java.util.Locale.ROOT) + " channel's provider or address changed, and a saved key is "
                    + "only sent to the address it was entered for (or, for the server's key, the server's address)");
        }
    }

    /**
     * Whether some channel already sent {@code key} to {@code destination}. Checking every channel, not only the one
     * being changed, lets the metadata channel share the interactive one again (same key, same address) without the
     * key being typed again; the key still never reaches an address it did not already go to.
     */
    private static boolean alreadyGoesThere(AiChannels before, String key, String destination) {
        for (Kind k : Kind.values()) {
            AiSettings was = before.of(k).settings();
            if (key.equals(was.apiKey()) && destination.equals(destination(was))) {
                return true;
            }
        }
        return false;
    }

    private AiChannels environmentChannels() {
        try {
            return build(new EnumMap<>(Kind.class));
        } catch (ApiException e) {
            return null;
        }
    }

    /** Where a channel's requests go: its provider and the scheme, host and port of its base URL. */
    static String destination(AiSettings s) {
        String url = s.baseUrl();
        String origin = "";
        if (url != null && !url.isBlank()) {
            try {
                java.net.URI uri = java.net.URI.create(url.trim());
                origin = (uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT)) + "://"
                        + (uri.getHost() == null ? "" : uri.getHost().toLowerCase(java.util.Locale.ROOT)) + ":"
                        + uri.getPort();
            } catch (IllegalArgumentException e) {
                origin = url.trim();
            }
        }
        return (s.provider() == null ? "" : s.provider().name()) + " " + origin;
    }

    /** Builds both channels from the environment and the given overrides; 400 with the problems when invalid. */
    AiChannels build(Map<Kind, AiChannelOverride> overrides) {
        try {
            return AiConfig.channels(AiSettingsMerge.interactive(environment, overrides.get(Kind.INTERACTIVE)),
                    AiSettingsMerge.metadata(metadataEnvironment, overrides.get(Kind.METADATA)), json,
                    geminiEmbeddingVersion, Clock.systemUTC());
        } catch (IllegalStateException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private static String embeddingModel(AiChannels channels) {
        AiChannel metadata = channels.metadata();
        return metadata.enabled() ? metadata.settings().embeddingModel() : null;
    }

    private ChannelView channelView(Kind kind, Map<Kind, AiSettingsStore.Saved> saved, AiChannels channels) {
        AiSettingsStore.Saved s = saved.get(kind);
        AiChannelOverride o = s == null ? AiChannelOverride.NONE : s.settings();
        boolean interactive = kind == Kind.INTERACTIVE;
        AiProperties p = environment;
        AiMetadataProperties m = metadataEnvironment;
        Map<String, Field> fields = new LinkedHashMap<>();
        put(fields, "enabled", name(o.enabled()), interactive ? (p.enabled() ? "ON" : "OFF")
                : m.enabled() == null ? "SHARED" : m.enabled() ? "ON" : "OFF");
        put(fields, "provider", name(o.provider()), name(interactive ? p.provider() : m.provider()));
        put(fields, "baseUrl", o.baseUrl(), AiSettingsValidator.displayUrl(interactive ? p.baseUrl() : m.baseUrl()));
        put(fields, "model", o.model(), interactive ? p.model() : m.model());
        put(fields, "embeddingModel", o.embeddingModel(), interactive ? p.embeddingModel() : m.embeddingModel());
        put(fields, "timeoutSeconds", o.timeoutSeconds(), interactive ? p.timeoutSeconds() : m.timeoutSeconds());
        put(fields, "maxOutputTokens", o.maxOutputTokens(), interactive ? p.maxOutputTokens() : m.maxOutputTokens());
        put(fields, "temperature", o.temperature(), interactive ? p.temperature() : m.temperature());
        put(fields, "tokenLimitParam", name(o.tokenLimitParam()),
                name(interactive ? p.tokenLimitParam() : m.tokenLimitParam()));
        put(fields, "responseFormat", name(o.responseFormat()),
                name(interactive ? p.responseFormat() : m.responseFormat()));
        put(fields, "rateLimitPerMinute", o.rateLimitPerMinute(),
                interactive ? p.rateLimitPerMinute() : m.rateLimitPerMinute());
        AiProperties.Gemini g = interactive ? p.gemini() : m.gemini();
        put(fields, "geminiApiVersion", o.geminiApiVersion(), g.apiVersion());
        put(fields, "geminiApiRevision", o.geminiApiRevision(), g.apiRevision());
        put(fields, "geminiThinkingLevel", o.geminiThinkingLevel(), g.thinkingLevel());

        String envKey = interactive ? p.apiKey() : m.apiKey();
        String key = o.apiKeyOver(envKey);
        String source = o.keyMode() == null ? "ENVIRONMENT" : o.keyMode() == KeyMode.STORED ? "UI" : "NONE";
        KeyView keyView = new KeyView(key != null, last4(key), source, envKey != null);

        AiChannel channel = channels.of(kind);
        boolean shared = kind == Kind.METADATA && channels.metadataShared();
        return new ChannelView(kind.name(), fields, keyView, effective(channel, shared), s != null,
                s == null ? null : s.updatedBy(), s == null ? null : s.updatedAt());
    }

    private static Effective effective(AiChannel channel, boolean shared) {
        AiSettings s = channel.settings();
        return new Effective(s.enabled(), shared, s.provider().name(), AiSettingsValidator.displayUrl(s.baseUrl()),
                s.model(), s.embeddingModel(), (int) s.timeout().toSeconds(), s.maxOutputTokens(), s.temperature(),
                s.tokenLimitParam().name(), s.responseFormat().name(), channel.limiter().perMinute(),
                s.geminiApiVersion(), s.geminiApiRevision(), s.geminiThinkingLevel());
    }

    private static void put(Map<String, Field> fields, String name, Object value, Object environment) {
        fields.put(name, new Field(value, environment, value != null ? "UI" : "ENVIRONMENT"));
    }

    /** The last 4 characters, only for keys long enough that they reveal little. */
    static String last4(String key) {
        return key == null || key.length() < 16 ? null : key.substring(key.length() - 4);
    }

    private static AiChannelOverride overrideOf(Map<Kind, AiSettingsStore.Saved> saved, Kind kind) {
        AiSettingsStore.Saved s = saved.get(kind);
        return s == null ? null : s.settings();
    }

    private static Map<Kind, AiChannelOverride> overrides(Map<Kind, AiSettingsStore.Saved> saved) {
        Map<Kind, AiChannelOverride> map = new EnumMap<>(Kind.class);
        saved.forEach((k, v) -> map.put(k, v.settings()));
        return map;
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }
}
