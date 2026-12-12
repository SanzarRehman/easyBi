package com.easybi.ai.settings;

import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.ResponseFormatMode;
import com.easybi.ai.provider.TokenLimitParam;

/**
 * The settings of one AI channel saved in the app. Every field is an override: null means "use the environment
 * value". Holds the decrypted API key in memory only; {@link #toString()} never prints it.
 *
 * @param keyMode null: the environment key; STORED: {@code apiKey}; NONE: no key at all
 */
public record AiChannelOverride(EnabledMode enabled, AiProviderType provider, String baseUrl, KeyMode keyMode,
                                String apiKey, String model, String embeddingModel, Integer timeoutSeconds,
                                Integer maxOutputTokens, String temperature, TokenLimitParam tokenLimitParam,
                                ResponseFormatMode responseFormat, Integer rateLimitPerMinute,
                                String geminiApiVersion, String geminiApiRevision, String geminiThinkingLevel) {

    /** ON and OFF switch the channel; SHARED (metadata only) makes it use the interactive channel's settings. */
    public enum EnabledMode { ON, OFF, SHARED }

    public enum KeyMode { STORED, NONE }

    public AiChannelOverride {
        if ((keyMode == KeyMode.STORED) != (apiKey != null)) {
            throw new IllegalArgumentException("A stored key needs keyMode STORED and the other way round");
        }
    }

    public static final AiChannelOverride NONE = new AiChannelOverride(null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null);

    /** The API key to use given the environment's: stored, none, or the environment's. */
    public String apiKeyOver(String environmentKey) {
        if (keyMode == null) {
            return environmentKey;
        }
        return keyMode == KeyMode.STORED ? apiKey : null;
    }

    @Override
    public String toString() {
        return "AiChannelOverride[enabled=" + enabled + ", provider=" + provider + ", model=" + model + ", keyMode="
                + keyMode + "]";
    }
}
