package com.easybi.ai.provider;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The effective AI provider settings: configured values over the provider's defaults. {@link #problems()} lists
 * what is missing or wrong; an enabled assistant with problems refuses to start. Never prints the API key.
 *
 * @param temperature null means "send no temperature"
 */
public record AiSettings(boolean enabled, AiProviderType provider, String baseUrl, String apiKey, String model,
                         String embeddingModel, Duration timeout, int maxOutputTokens, Double temperature,
                         TokenLimitParam tokenLimitParam, ResponseFormatMode responseFormat,
                         String geminiApiVersion, String geminiApiRevision, String geminiThinkingLevel,
                         List<String> problems) {

    public static final Set<String> GEMINI_THINKING_LEVELS = Set.of("minimal", "low", "medium", "high", "xhigh");
    private static final Set<String> OMIT = Set.of("omit", "none", "off", "null");

    public AiSettings {
        problems = List.copyOf(problems);
    }

    /** Resolves configured values (null or blank = provider default) and checks them. */
    public static AiSettings resolve(boolean enabled, AiProviderType provider, String baseUrl, String apiKey,
                                     String model, String embeddingModel, Integer timeoutSeconds,
                                     Integer maxOutputTokens, String temperature, TokenLimitParam tokenLimitParam,
                                     ResponseFormatMode responseFormat, String geminiApiVersion,
                                     String geminiApiRevision, String geminiThinkingLevel) {
        AiProviderType type = provider == null ? AiProviderType.OPENAI_COMPATIBLE : provider;
        List<String> problems = new ArrayList<>();
        String url = blank(baseUrl) ? type.defaultBaseUrl() : baseUrl.trim();
        if (url == null) {
            problems.add("easybi.ai.base-url is required for provider " + type);
        } else if (!url.startsWith("http://") && !url.startsWith("https://")) {
            problems.add("easybi.ai.base-url must start with http:// or https://");
        } else {
            while (url.endsWith("/")) {
                url = url.substring(0, url.length() - 1);
            }
        }
        if (type.keyRequired() && blank(apiKey)) {
            problems.add("easybi.ai.api-key is required for provider " + type);
        }
        if (blank(model)) {
            problems.add("easybi.ai.model is required (EasyBi has no built-in default model)");
        }
        int seconds = timeoutSeconds == null || timeoutSeconds < 1 ? 60 : timeoutSeconds;
        int tokens = maxOutputTokens == null || maxOutputTokens < 1 ? 2048 : maxOutputTokens;

        Double temp = type.defaultTemperature();
        if (!blank(temperature)) {
            String t = temperature.trim().toLowerCase(Locale.ROOT);
            if (OMIT.contains(t)) {
                temp = null;
            } else {
                try {
                    temp = Double.valueOf(t);
                    if (temp < 0 || temp > 2) {
                        problems.add("easybi.ai.temperature must be between 0 and 2, or 'omit'");
                    }
                } catch (NumberFormatException e) {
                    problems.add("easybi.ai.temperature must be a number or 'omit'");
                }
            }
        }
        String version = blank(geminiApiVersion) ? "v1" : geminiApiVersion.trim();
        if (!version.matches("v[0-9a-z]{1,20}")) {
            problems.add("easybi.ai.gemini.api-version must look like v1 or v1beta");
        }
        String thinking = blank(geminiThinkingLevel) ? null : geminiThinkingLevel.trim().toLowerCase(Locale.ROOT);
        if (thinking != null && !GEMINI_THINKING_LEVELS.contains(thinking)) {
            problems.add("easybi.ai.gemini.thinking-level must be one of " + GEMINI_THINKING_LEVELS.stream().sorted()
                    .toList());
        }
        String revision = blank(geminiApiRevision) ? null : geminiApiRevision.trim();
        if (revision != null && !revision.matches("[0-9A-Za-z._-]{1,40}")) {
            problems.add("easybi.ai.gemini.api-revision has an invalid format");
        }
        return new AiSettings(enabled, type, url, blank(apiKey) ? null : apiKey.trim(),
                blank(model) ? null : model.trim(), blank(embeddingModel) ? null : embeddingModel.trim(),
                Duration.ofSeconds(seconds), tokens, temp,
                tokenLimitParam == null ? type.defaultTokenLimitParam() : tokenLimitParam,
                responseFormat == null ? type.defaultResponseFormat() : responseFormat,
                version, revision, thinking, problems);
    }

    /** Never prints the API key. */
    @Override
    public String toString() {
        return "AiSettings[enabled=" + enabled + ", provider=" + provider + ", baseUrl=" + baseUrl + ", model=" + model
                + ", apiKey=" + (apiKey == null ? "none" : "***") + ", problems=" + problems + "]";
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
