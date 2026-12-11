package com.easybi.connector;

import com.easybi.common.ApiException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;

/**
 * Checks settings against a list of {@link FieldDescriptor}s and returns them normalized: defaults filled in, numbers
 * as {@code Long}, booleans as {@code Boolean}, lists and key-value maps of trimmed strings. Unknown settings,
 * missing required ones and values of the wrong kind are rejected with a 400 that names the setting.
 */
public final class ConnectorFields {

    static final int MAX_TEXT = 4000;
    static final int MAX_ENTRIES = 100;

    private ConnectorFields() {
    }

    /** Normalizes the non-secret settings ({@code secret} fields are not allowed here). */
    public static Map<String, Object> normalize(List<FieldDescriptor> fields, Map<String, ?> input) {
        Map<String, ?> values = input == null ? Map.of() : input;
        Map<String, FieldDescriptor> byName = new LinkedHashMap<>();
        for (FieldDescriptor f : fields) {
            if (!f.secret()) {
                byName.put(f.name(), f);
            }
        }
        for (String key : values.keySet()) {
            if (!byName.containsKey(key)) {
                boolean isSecret = fields.stream().anyMatch(f -> f.secret() && f.name().equals(key));
                throw bad(isSecret ? "'" + key + "' is a secret; send it in 'secrets', not in 'config'"
                        : "Unknown setting '" + shorten(key) + "'");
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (FieldDescriptor f : byName.values()) {
            Object raw = values.get(f.name());
            if (isBlank(raw)) {
                raw = f.defaultValue();
            }
            if (!visible(f, result)) {
                continue;
            }
            if (isBlank(raw)) {
                if (f.required()) {
                    throw bad("'" + f.label() + "' is required");
                }
                continue;
            }
            result.put(f.name(), convert(f, raw));
        }
        return result;
    }

    /**
     * Normalizes secrets: only {@code secret} fields, text values. Blank values are left out (on update they keep
     * the stored value). {@code stored} lists secrets already saved, so required secrets are satisfied by them.
     */
    public static Map<String, String> secrets(List<FieldDescriptor> fields, Map<String, ?> config,
                                              Map<String, ?> input, java.util.Set<String> stored) {
        Map<String, ?> values = input == null ? Map.of() : input;
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, ?> e : values.entrySet()) {
            FieldDescriptor f = fields.stream().filter(d -> d.secret() && d.name().equals(e.getKey())).findFirst()
                    .orElseThrow(() -> bad("Unknown secret '" + shorten(e.getKey()) + "'"));
            if (isBlank(e.getValue())) {
                continue;
            }
            if (!(e.getValue() instanceof String text)) {
                throw bad("'" + f.label() + "' must be text");
            }
            if (text.length() > MAX_TEXT) {
                throw bad("'" + f.label() + "' is too long");
            }
            result.put(f.name(), text);
        }
        Map<String, Object> context = new LinkedHashMap<>(config);
        for (FieldDescriptor f : fields) {
            if (f.secret() && f.required() && visible(f, context) && !result.containsKey(f.name())
                    && !stored.contains(f.name())) {
                throw bad("'" + f.label() + "' is required");
            }
        }
        return result;
    }

    /** Whether a field applies, given the settings decided so far (its {@code showWhen} condition). */
    static boolean visible(FieldDescriptor f, Map<String, ?> decided) {
        if (f.showWhen() == null) {
            return true;
        }
        Object other = decided.get(f.showWhen().field());
        return other != null && f.showWhen().equals().contains(String.valueOf(other));
    }

    private static Object convert(FieldDescriptor f, Object raw) {
        return switch (f.kind()) {
            case FieldDescriptor.NUMBER -> number(f, raw);
            case FieldDescriptor.BOOLEAN -> bool(f, raw);
            case FieldDescriptor.SELECT -> {
                String value = text(f, raw);
                if (f.options().stream().noneMatch(o -> o.value().equals(value))) {
                    throw bad("'" + shorten(value) + "' is not a valid value for '" + f.label() + "'. Allowed: "
                            + String.join(", ", f.options().stream().map(FieldDescriptor.Option::value).toList()));
                }
                yield value;
            }
            case FieldDescriptor.LIST -> list(f, raw);
            case FieldDescriptor.KEYVALUE -> keyValue(f, raw);
            default -> text(f, raw);
        };
    }

    private static String text(FieldDescriptor f, Object raw) {
        if (!(raw instanceof String) && !(raw instanceof Number) && !(raw instanceof Boolean)) {
            throw bad("'" + f.label() + "' must be text");
        }
        String text = String.valueOf(raw).trim();
        if (text.length() > MAX_TEXT) {
            throw bad("'" + f.label() + "' is too long");
        }
        return text;
    }

    private static Long number(FieldDescriptor f, Object raw) {
        long value;
        if (raw instanceof Number n && n.doubleValue() == Math.rint(n.doubleValue())) {
            value = n.longValue();
        } else if (raw instanceof String s && s.trim().matches("-?\\d{1,18}")) {
            value = Long.parseLong(s.trim());
        } else {
            throw bad("'" + f.label() + "' must be a whole number");
        }
        if ((f.min() != null && value < f.min()) || (f.max() != null && value > f.max())) {
            throw bad("'" + f.label() + "' must be between " + f.min() + " and " + f.max());
        }
        return value;
    }

    private static Boolean bool(FieldDescriptor f, Object raw) {
        if (raw instanceof Boolean b) {
            return b;
        }
        if (raw instanceof String s && (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("false"))) {
            return Boolean.parseBoolean(s);
        }
        throw bad("'" + f.label() + "' must be true or false");
    }

    private static List<String> list(FieldDescriptor f, Object raw) {
        List<String> result = new ArrayList<>();
        if (raw instanceof String s) {
            for (String part : s.split(",")) {
                if (!part.isBlank()) {
                    result.add(part.trim());
                }
            }
        } else if (raw instanceof List<?> items) {
            for (Object item : items) {
                if (!(item instanceof String s)) {
                    throw bad("'" + f.label() + "' must be a list of text values");
                }
                if (!s.isBlank()) {
                    result.add(s.trim());
                }
            }
        } else {
            throw bad("'" + f.label() + "' must be a list of text values");
        }
        if (result.size() > MAX_ENTRIES || result.stream().anyMatch(s -> s.length() > 200)) {
            throw bad("'" + f.label() + "' has too many or too long values");
        }
        return List.copyOf(result);
    }

    private static Map<String, String> keyValue(FieldDescriptor f, Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            throw bad("'" + f.label() + "' must be an object of text values");
        }
        if (map.size() > MAX_ENTRIES) {
            throw bad("'" + f.label() + "' has too many entries");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            if (!(e.getKey() instanceof String key) || key.isBlank() || key.length() > 200
                    || !(e.getValue() instanceof String || e.getValue() instanceof Number
                    || e.getValue() instanceof Boolean)) {
                throw bad("'" + f.label() + "' must be an object of text values");
            }
            String value = String.valueOf(e.getValue());
            if (value.length() > MAX_TEXT || key.chars().anyMatch(ch -> ch < 0x20) || value.indexOf('\n') >= 0
                    || value.indexOf('\r') >= 0) {
                throw bad("'" + f.label() + "' has an invalid entry '" + shorten(key) + "'");
            }
            result.put(key.trim(), value);
        }
        return result;
    }

    private static boolean isBlank(Object value) {
        return value == null || (value instanceof String s && s.isBlank())
                || (value instanceof List<?> l && l.isEmpty()) || (value instanceof Map<?, ?> m && m.isEmpty());
    }

    // ---- typed reads of normalized settings ---------------------------------------------------------------------

    public static String string(Map<String, ?> config, String name) {
        Object value = config.get(name);
        return value == null ? null : String.valueOf(value);
    }

    public static long number(Map<String, ?> config, String name, long fallback) {
        Object value = config.get(name);
        return value instanceof Number n ? n.longValue() : fallback;
    }

    public static boolean bool(Map<String, ?> config, String name, boolean fallback) {
        Object value = config.get(name);
        return value instanceof Boolean b ? b : fallback;
    }

    @SuppressWarnings("unchecked")
    public static List<String> stringList(Map<String, ?> config, String name) {
        Object value = config.get(name);
        return value instanceof List<?> l ? (List<String>) l : List.of();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, String> stringMap(Map<String, ?> config, String name) {
        Object value = config.get(name);
        if (!(value instanceof Map<?, ?> m)) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        ((Map<Object, Object>) m).forEach((k, v) -> result.put(String.valueOf(k), Objects.toString(v, "")));
        return result;
    }

    public static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }

    public static String shorten(String value) {
        return value == null ? "" : value.length() <= 60 ? value : value.substring(0, 60) + "…";
    }
}
