package com.easybi.ai.settings;

import com.easybi.ai.settings.AiChannelOverride.KeyMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** The audit trail of a settings change: per field, the saved value before and after. The key is never included. */
final class AiSettingsDiff {

    private AiSettingsDiff() {
    }

    static Map<String, Object> changes(AiChannelOverride before, AiChannelOverride after) {
        AiChannelOverride b = before == null ? AiChannelOverride.NONE : before;
        Map<String, Object> changes = new LinkedHashMap<>();
        add(changes, "enabled", b.enabled(), after.enabled());
        add(changes, "provider", b.provider(), after.provider());
        add(changes, "baseUrl", AiSettingsValidator.displayUrl(b.baseUrl()),
                AiSettingsValidator.displayUrl(after.baseUrl()));
        add(changes, "model", b.model(), after.model());
        add(changes, "embeddingModel", b.embeddingModel(), after.embeddingModel());
        add(changes, "timeoutSeconds", b.timeoutSeconds(), after.timeoutSeconds());
        add(changes, "maxOutputTokens", b.maxOutputTokens(), after.maxOutputTokens());
        add(changes, "temperature", b.temperature(), after.temperature());
        add(changes, "tokenLimitParam", b.tokenLimitParam(), after.tokenLimitParam());
        add(changes, "responseFormat", b.responseFormat(), after.responseFormat());
        add(changes, "rateLimitPerMinute", b.rateLimitPerMinute(), after.rateLimitPerMinute());
        add(changes, "geminiApiVersion", b.geminiApiVersion(), after.geminiApiVersion());
        add(changes, "geminiApiRevision", b.geminiApiRevision(), after.geminiApiRevision());
        add(changes, "geminiThinkingLevel", b.geminiThinkingLevel(), after.geminiThinkingLevel());
        String keyBefore = key(b);
        String keyAfter = key(after);
        boolean replaced = after.keyMode() == KeyMode.STORED && !Objects.equals(b.apiKey(), after.apiKey());
        if (!keyBefore.equals(keyAfter) || replaced) {
            changes.put("apiKey", Map.of("from", keyBefore, "to", replaced ? "replaced (saved in the app)" : keyAfter));
        }
        return changes;
    }

    private static String key(AiChannelOverride o) {
        if (o.keyMode() == null) {
            return "environment";
        }
        return o.keyMode() == KeyMode.STORED ? "saved in the app" : "none";
    }

    private static void add(Map<String, Object> changes, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("from", before == null ? "environment" : before.toString());
            change.put("to", after == null ? "environment" : after.toString());
            changes.put(field, change);
        }
    }
}
