package com.easybi.glossary;

import com.easybi.common.ApiException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/** Validation and normalisation of glossary text: keys, names, definitions, synonyms. */
final class GlossaryText {

    static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_.-]{0,79}");
    static final int MAX_NAME = 200;
    static final int MAX_DOMAIN_NAME = 120;
    static final int MAX_DEFINITION = 10_000;
    static final int MAX_DESCRIPTION = 2000;
    static final int MAX_COMMENT = 2000;
    static final int MAX_SYNONYM = 200;
    static final int MAX_SYNONYMS = 50;

    private GlossaryText() {
    }

    /** The given key (checked), or one derived from the name: "Net Revenue (EUR)" → "net_revenue_eur". */
    static String key(String given, String name) {
        if (given != null && !given.isBlank()) {
            String key = given.trim();
            if (!KEY.matcher(key).matches()) {
                throw bad("key must start with a lower-case letter and use only a-z, 0-9, '_', '.' and '-' "
                        + "(at most 80 characters)");
            }
            return key;
        }
        String ascii = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String derived = ascii.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (derived.isEmpty() || !Character.isLetter(derived.charAt(0))) {
            derived = "t_" + derived;
        }
        derived = derived.length() > 80 ? derived.substring(0, 80) : derived;
        return derived.replaceAll("_+$", "");
    }

    /** Trimmed, required text of at most {@code max} characters. */
    static String required(String value, String field, int max) {
        if (value == null || value.isBlank()) {
            throw bad(field + " is required");
        }
        return optional(value, field, max);
    }

    /** Trimmed text of at most {@code max} characters, or null when blank. */
    static String optional(String value, String field, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw bad(field + " must be at most " + max + " characters");
        }
        return trimmed;
    }

    /** Lower-case words separated by single spaces, for phrase matching ("Net-Revenue" → "net revenue"). */
    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
