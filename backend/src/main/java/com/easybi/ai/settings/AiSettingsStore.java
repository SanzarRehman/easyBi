package com.easybi.ai.settings;

import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.ResponseFormatMode;
import com.easybi.ai.provider.TokenLimitParam;
import com.easybi.ai.settings.AiChannelOverride.EnabledMode;
import com.easybi.ai.settings.AiChannelOverride.KeyMode;
import com.easybi.common.ApiException;
import com.easybi.connection.SecretCipher;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The AI channel settings saved in the app ({@code ai_channel_setting}). API keys are encrypted with
 * {@link SecretCipher} (bound to the channel) and decrypted only into memory. A key that cannot be decrypted (the
 * secret key changed) is treated as not saved: the environment key applies, and a warning is logged.
 */
@Component
public class AiSettingsStore {

    private static final Logger log = LoggerFactory.getLogger(AiSettingsStore.class);

    /** A saved channel: its overrides, and who saved them when. */
    public record Saved(AiChannelOverride settings, String updatedBy, Instant updatedAt) {
    }

    private final JdbcClient jdbc;
    private final SecretCipher cipher;

    public AiSettingsStore(JdbcClient jdbc, SecretCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    public Map<Kind, Saved> load() {
        Map<Kind, Saved> saved = new EnumMap<>(Kind.class);
        jdbc.sql("select * from ai_channel_setting").query((rs, n) -> {
            Kind kind = Kind.valueOf(rs.getString("channel"));
            saved.put(kind, read(kind, rs));
            return kind;
        }).list();
        return saved;
    }

    /** Inserts or replaces a channel's saved settings. 409 when a key is given but no secret key is configured. */
    public void save(Kind kind, AiChannelOverride o, String actor) {
        String secret = null;
        String keyId = null;
        if (o.keyMode() == KeyMode.STORED) {
            if (!cipher.configured()) {
                throw new ApiException(HttpStatus.CONFLICT, "EasyBI cannot store an API key: the server has no "
                        + "secret key. Set EASYBI_SECRET_KEY (base64 of 32 random bytes) and restart, or put the "
                        + "key in the environment instead.");
            }
            secret = cipher.encrypt(o.apiKey(), aad(kind));
            keyId = cipher.keyId();
        }
        jdbc.sql("""
                        insert into ai_channel_setting (channel, enabled, provider, base_url, api_key_mode,
                            api_key_secret, api_key_key_id, model, embedding_model, timeout_seconds, max_output_tokens,
                            temperature, token_limit_param, response_format, rate_limit_per_minute,
                            gemini_api_version, gemini_api_revision, gemini_thinking_level, updated_by, updated_at)
                        values (:channel, :enabled, :provider, :baseUrl, :keyMode, :secret, :keyId, :model,
                            :embeddingModel, :timeout, :maxTokens, :temperature, :tokenLimit, :responseFormat, :rate,
                            :geminiVersion, :geminiRevision, :geminiThinking, :actor, now())
                        on conflict (channel) do update set enabled = excluded.enabled, provider = excluded.provider,
                            base_url = excluded.base_url, api_key_mode = excluded.api_key_mode,
                            api_key_secret = excluded.api_key_secret, api_key_key_id = excluded.api_key_key_id,
                            model = excluded.model, embedding_model = excluded.embedding_model,
                            timeout_seconds = excluded.timeout_seconds, max_output_tokens = excluded.max_output_tokens,
                            temperature = excluded.temperature, token_limit_param = excluded.token_limit_param,
                            response_format = excluded.response_format,
                            rate_limit_per_minute = excluded.rate_limit_per_minute,
                            gemini_api_version = excluded.gemini_api_version,
                            gemini_api_revision = excluded.gemini_api_revision,
                            gemini_thinking_level = excluded.gemini_thinking_level,
                            updated_by = excluded.updated_by, updated_at = now()""")
                .param("channel", kind.name()).param("enabled", name(o.enabled()))
                .param("provider", name(o.provider())).param("baseUrl", o.baseUrl())
                .param("keyMode", name(o.keyMode())).param("secret", secret).param("keyId", keyId)
                .param("model", o.model()).param("embeddingModel", o.embeddingModel())
                .param("timeout", o.timeoutSeconds()).param("maxTokens", o.maxOutputTokens())
                .param("temperature", o.temperature()).param("tokenLimit", name(o.tokenLimitParam()))
                .param("responseFormat", name(o.responseFormat())).param("rate", o.rateLimitPerMinute())
                .param("geminiVersion", o.geminiApiVersion()).param("geminiRevision", o.geminiApiRevision())
                .param("geminiThinking", o.geminiThinkingLevel()).param("actor", actor)
                .update();
    }

    /** Removes a channel's saved settings (back to the environment); true when there were some. */
    public boolean delete(Kind kind) {
        return jdbc.sql("delete from ai_channel_setting where channel = ?").param(kind.name()).update() > 0;
    }

    private Saved read(Kind kind, ResultSet rs) throws SQLException {
        KeyMode keyMode = parse(rs.getString("api_key_mode"), KeyMode::valueOf);
        String key = null;
        if (keyMode == KeyMode.STORED) {
            try {
                key = cipher.decrypt(rs.getString("api_key_secret"), rs.getString("api_key_key_id"), aad(kind));
            } catch (IllegalStateException e) {
                log.warn("The API key saved for the {} AI channel cannot be decrypted ({}); the environment key "
                        + "applies until it is saved again", kind, e.getMessage());
                keyMode = null;
            }
        }
        AiChannelOverride o = new AiChannelOverride(parse(rs.getString("enabled"), EnabledMode::valueOf),
                parse(rs.getString("provider"), AiProviderType::valueOf), rs.getString("base_url"), keyMode, key,
                rs.getString("model"), rs.getString("embedding_model"), integer(rs, "timeout_seconds"),
                integer(rs, "max_output_tokens"), rs.getString("temperature"),
                parse(rs.getString("token_limit_param"), TokenLimitParam::valueOf),
                parse(rs.getString("response_format"), ResponseFormatMode::valueOf),
                integer(rs, "rate_limit_per_minute"), rs.getString("gemini_api_version"),
                rs.getString("gemini_api_revision"), rs.getString("gemini_thinking_level"));
        return new Saved(o, rs.getString("updated_by"), rs.getTimestamp("updated_at").toInstant());
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static <T> T parse(String value, Function<String, T> parser) {
        return value == null ? null : parser.apply(value);
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static String aad(Kind kind) {
        return "easybi-ai-channel:" + kind.name();
    }
}
