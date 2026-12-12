package com.easybi.ai.settings;

import com.easybi.ai.AiChannel.Kind;
import com.easybi.ai.provider.AiProviderType;
import com.easybi.ai.provider.AiSettings;
import com.easybi.ai.provider.ResponseFormatMode;
import com.easybi.ai.provider.TokenLimitParam;
import com.easybi.ai.settings.AiChannelOverride.EnabledMode;
import com.easybi.ai.settings.AiChannelOverride.KeyMode;
import com.easybi.ai.settings.AiSettingsApi.UpdateRequest;
import com.easybi.common.ApiException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;

/**
 * Checks a settings update field by field and turns it into an {@link AiChannelOverride}; 400 with every problem
 * found. Problem messages never repeat the API key.
 */
public final class AiSettingsValidator {

    static final int MAX_URL = 500;
    static final int MAX_KEY = 500;
    static final int MAX_MODEL = 200;
    private static final Set<String> OMIT = Set.of("omit", "none", "off", "null");

    private AiSettingsValidator() {
    }

    /** {@code current}: what is saved now (its key is kept when the update gives none). */
    public static AiChannelOverride validate(Kind kind, UpdateRequest r, AiChannelOverride current) {
        List<String> problems = new ArrayList<>();
        EnabledMode enabled = enumValue(r.enabled(), EnabledMode.class, "enabled", problems);
        if (enabled == EnabledMode.SHARED && kind != Kind.METADATA) {
            problems.add("enabled SHARED is only for the metadata channel");
        }
        AiProviderType provider = enumValue(r.provider(), AiProviderType.class, "provider", problems);
        String baseUrl = baseUrl(r.baseUrl(), problems);
        String model = text(r.model(), "model", MAX_MODEL, problems);
        String embeddingModel = text(r.embeddingModel(), "embeddingModel", MAX_MODEL, problems);
        Integer timeout = range(r.timeoutSeconds(), "timeoutSeconds", 1, 600, problems);
        Integer maxTokens = range(r.maxOutputTokens(), "maxOutputTokens", 1, 200_000, problems);
        Integer rate = range(r.rateLimitPerMinute(), "rateLimitPerMinute", 1, 10_000, problems);
        String temperature = temperature(r.temperature(), problems);
        TokenLimitParam tokenLimit = enumValue(r.tokenLimitParam(), TokenLimitParam.class, "tokenLimitParam",
                problems);
        ResponseFormatMode format = enumValue(r.responseFormat(), ResponseFormatMode.class, "responseFormat",
                problems);
        String version = pattern(r.geminiApiVersion(), "geminiApiVersion", "v[0-9a-z]{1,20}", "like v1 or v1beta",
                problems);
        String revision = pattern(r.geminiApiRevision(), "geminiApiRevision", "[0-9A-Za-z._-]{1,40}",
                "letters, digits, dot, dash or underscore (at most 40)", problems);
        String thinking = blank(r.geminiThinkingLevel()) ? null : r.geminiThinkingLevel().trim()
                .toLowerCase(Locale.ROOT);
        if (thinking != null && !AiSettings.GEMINI_THINKING_LEVELS.contains(thinking)) {
            problems.add("geminiThinkingLevel must be one of " + AiSettings.GEMINI_THINKING_LEVELS.stream().sorted()
                    .toList());
        }

        KeyMode keyMode = current == null ? null : current.keyMode();
        String key = current == null ? null : current.apiKey();
        String action = blank(r.keyAction()) ? "KEEP" : r.keyAction().trim().toUpperCase(Locale.ROOT);
        if (!blank(r.apiKey())) {
            String k = r.apiKey().trim();
            if (k.length() > MAX_KEY) {
                problems.add("apiKey is longer than " + MAX_KEY + " characters");
            } else if (!k.chars().allMatch(c -> c > 0x20 && c < 0x7f)) {
                problems.add("apiKey must be printable ASCII without spaces");
            } else if (!action.equals("KEEP") && !action.equals("REPLACE")) {
                problems.add("give either a new apiKey or keyAction " + action + ", not both");
            } else {
                keyMode = KeyMode.STORED;
                key = k;
            }
        } else {
            switch (action) {
                case "KEEP" -> { }
                case "CLEAR" -> {
                    keyMode = KeyMode.NONE;
                    key = null;
                }
                case "ENVIRONMENT" -> {
                    keyMode = null;
                    key = null;
                }
                default -> problems.add("keyAction must be one of [KEEP, CLEAR, ENVIRONMENT]");
            }
        }
        if (!problems.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid AI settings: " + String.join("; ", problems));
        }
        return new AiChannelOverride(enabled, provider, baseUrl, keyMode, key, model, embeddingModel, timeout,
                maxTokens, temperature, tokenLimit, format, rate, version, revision, thinking);
    }

    /** http or https, a host, and no user name, password, query or fragment (keys never go in the URL). */
    static String baseUrl(String value, List<String> problems) {
        if (blank(value)) {
            return null;
        }
        String url = value.trim();
        if (url.length() > MAX_URL) {
            problems.add("baseUrl is longer than " + MAX_URL + " characters");
            return null;
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                problems.add("baseUrl must start with http:// or https://");
            } else if (uri.getHost() == null || uri.getHost().isBlank()) {
                problems.add("baseUrl must name a host");
            } else if (uri.getRawUserInfo() != null) {
                problems.add("baseUrl must not contain a user name or password; use the API key field");
            } else if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
                problems.add("baseUrl must not have a query or fragment");
            }
        } catch (URISyntaxException e) {
            problems.add("baseUrl is not a valid URL");
        }
        return url;
    }

    /** The base URL to show: credentials, if the environment put any in it, replaced by ***. */
    public static String displayUrl(String url) {
        if (url == null) {
            return null;
        }
        try {
            URI uri = new URI(url);
            if (uri.getRawUserInfo() != null) {
                return new URI(uri.getScheme(), "***", uri.getHost(), uri.getPort(), uri.getPath(), null, null)
                        .toString();
            }
            return uri.getRawQuery() == null ? url : url.substring(0, url.indexOf('?'));
        } catch (URISyntaxException e) {
            return "(invalid URL)";
        }
    }

    private static String temperature(String value, List<String> problems) {
        if (blank(value)) {
            return null;
        }
        String t = value.trim().toLowerCase(Locale.ROOT);
        if (OMIT.contains(t)) {
            return "omit";
        }
        try {
            double d = Double.parseDouble(t);
            if (Double.isNaN(d) || d < 0 || d > 2 || t.length() > 10) {
                problems.add("temperature must be between 0 and 2, or 'omit'");
            }
        } catch (NumberFormatException e) {
            problems.add("temperature must be a number or 'omit'");
        }
        return t;
    }

    private static String text(String value, String field, int max, List<String> problems) {
        if (blank(value)) {
            return null;
        }
        String t = value.trim();
        if (t.length() > max) {
            problems.add(field + " is longer than " + max + " characters");
        } else if (t.chars().anyMatch(c -> c < 0x20 || c == 0x7f)) {
            problems.add(field + " must not contain control characters");
        }
        return t;
    }

    private static String pattern(String value, String field, String regex, String hint, List<String> problems) {
        if (blank(value)) {
            return null;
        }
        String t = value.trim();
        if (!t.matches(regex)) {
            problems.add(field + " must be " + hint);
        }
        return t;
    }

    private static Integer range(Integer value, String field, int min, int max, List<String> problems) {
        if (value != null && (value < min || value > max)) {
            problems.add(field + " must be between " + min + " and " + max);
        }
        return value;
    }

    private static <E extends Enum<E>> E enumValue(String value, Class<E> type, String field, List<String> problems) {
        if (blank(value)) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            problems.add(field + " must be one of " + Arrays.toString(type.getEnumConstants()));
            return null;
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
