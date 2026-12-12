package com.easybi.ai.settings;

import com.easybi.ai.AiMetadataProperties;
import com.easybi.ai.AiProperties;
import com.easybi.ai.settings.AiChannelOverride.EnabledMode;

/**
 * Precedence: a setting saved in the app overrides the environment; a field left unset falls back to the
 * environment value (and then to the provider's default, as before). The result is fed to the same channel building
 * and checks as the environment alone, so the metadata fallback rules do not change.
 */
public final class AiSettingsMerge {

    private AiSettingsMerge() {
    }

    public static AiProperties interactive(AiProperties p, AiChannelOverride o) {
        if (o == null) {
            return p;
        }
        AiProperties.Gemini g = p.gemini();
        return new AiProperties(o.enabled() == null ? p.enabled() : o.enabled() == EnabledMode.ON,
                or(o.provider(), p.provider()), or(o.baseUrl(), p.baseUrl()), o.apiKeyOver(p.apiKey()),
                or(o.model(), p.model()), or(o.embeddingModel(), p.embeddingModel()),
                or(o.timeoutSeconds(), p.timeoutSeconds()), or(o.maxOutputTokens(), p.maxOutputTokens()),
                or(o.temperature(), p.temperature()), or(o.tokenLimitParam(), p.tokenLimitParam()),
                or(o.responseFormat(), p.responseFormat()), or(o.rateLimitPerMinute(), p.rateLimitPerMinute()),
                new AiProperties.Gemini(or(o.geminiApiVersion(), g.apiVersion()),
                        or(o.geminiApiRevision(), g.apiRevision()), or(o.geminiThinkingLevel(), g.thinkingLevel())),
                p.descriptions(), p.ask(), p.explain());
    }

    public static AiMetadataProperties metadata(AiMetadataProperties m, AiChannelOverride o) {
        AiMetadataProperties env = m == null ? AiMetadataProperties.unset() : m;
        if (o == null) {
            return env;
        }
        AiProperties.Gemini g = env.gemini();
        return new AiMetadataProperties(enabled(o.enabled(), env.enabled()), or(o.provider(), env.provider()),
                or(o.baseUrl(), env.baseUrl()), o.apiKeyOver(env.apiKey()), or(o.model(), env.model()),
                or(o.embeddingModel(), env.embeddingModel()), or(o.timeoutSeconds(), env.timeoutSeconds()),
                or(o.maxOutputTokens(), env.maxOutputTokens()), or(o.temperature(), env.temperature()),
                or(o.tokenLimitParam(), env.tokenLimitParam()), or(o.responseFormat(), env.responseFormat()),
                or(o.rateLimitPerMinute(), env.rateLimitPerMinute()),
                new AiProperties.Gemini(or(o.geminiApiVersion(), g.apiVersion()),
                        or(o.geminiApiRevision(), g.apiRevision()), or(o.geminiThinkingLevel(), g.thinkingLevel())));
    }

    /** Metadata's three states: SHARED is "blank" (use the interactive channel). */
    private static Boolean enabled(EnabledMode mode, Boolean environment) {
        if (mode == null) {
            return environment;
        }
        return switch (mode) {
            case ON -> Boolean.TRUE;
            case OFF -> Boolean.FALSE;
            case SHARED -> null;
        };
    }

    private static <T> T or(T saved, T environment) {
        return saved != null ? saved : environment;
    }
}
