package com.easybi.embed;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Web origins that may frame an embed ({@code Content-Security-Policy: frame-ancestors}). Only
 * {@code http(s)://host[:port]} with an optional leading {@code *.} wildcard label is accepted, lower-cased and without
 * a trailing slash, so nothing else can reach the header (no paths, quotes, spaces or semicolons).
 */
public final class Origins {

    public static final int MAX_ORIGINS = 20;
    private static final String LABEL = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?";
    private static final Pattern ORIGIN = Pattern.compile(
            "https?://(?:\\*\\.)?" + LABEL + "(?:\\." + LABEL + ")*(?::\\d{1,5})?");

    private Origins() {
    }

    /**
     * The normalised origins, without duplicates.
     *
     * @throws IllegalArgumentException naming the first value that is not a valid origin, or when there are more
     *                                  than {@value #MAX_ORIGINS}
     */
    public static List<String> normalize(Collection<String> raw) {
        Set<String> result = new LinkedHashSet<>();
        if (raw != null) {
            for (String value : raw) {
                if (value == null || value.isBlank()) {
                    continue;
                }
                String origin = value.trim().toLowerCase(Locale.ROOT);
                if (origin.endsWith("/")) {
                    origin = origin.substring(0, origin.length() - 1);
                }
                if (origin.length() > 255 || !ORIGIN.matcher(origin).matches()) {
                    throw new IllegalArgumentException("'" + abbreviate(value.trim()) + "' is not a web origin such "
                            + "as https://intranet.example.com");
                }
                result.add(origin);
            }
        }
        if (result.size() > MAX_ORIGINS) {
            throw new IllegalArgumentException("At most " + MAX_ORIGINS + " origins can be allowed");
        }
        return new ArrayList<>(result);
    }

    /** Splits a stored or configured list (spaces, commas or new lines). */
    public static List<String> split(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return List.of(value.trim().split("[\\s,]+"));
    }

    private static String abbreviate(String value) {
        return value.length() > 60 ? value.substring(0, 60) + "…" : value;
    }
}
