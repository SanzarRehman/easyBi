package com.easybi.catalog.scan;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Schema inclusion/exclusion (SRC-05). Patterns use SQL LIKE syntax: {@code %} matches any run of characters and
 * {@code _} any single character. Exclusion wins over inclusion; an empty include list means "all schemas".
 */
public final class SchemaFilter {

    private final List<Pattern> include;
    private final List<Pattern> exclude;

    public SchemaFilter(List<String> includePatterns, List<String> excludePatterns) {
        this.include = includePatterns.stream().map(SchemaFilter::likeToRegex).toList();
        this.exclude = excludePatterns.stream().map(SchemaFilter::likeToRegex).toList();
    }

    private SchemaFilter(List<Pattern> include) {
        this.include = include;
        this.exclude = List.of();
    }

    public static SchemaFilter all() {
        return new SchemaFilter(List.of(), List.of());
    }

    /** Exactly this one schema (no wildcards). */
    public static SchemaFilter exactly(String schemaName) {
        return new SchemaFilter(List.of(Pattern.compile(Pattern.quote(schemaName))));
    }

    public boolean accepts(String schemaName) {
        boolean included = include.isEmpty() || include.stream().anyMatch(p -> p.matcher(schemaName).matches());
        return included && exclude.stream().noneMatch(p -> p.matcher(schemaName).matches());
    }

    static Pattern likeToRegex(String like) {
        StringBuilder regex = new StringBuilder();
        for (char ch : like.toCharArray()) {
            switch (ch) {
                case '%' -> regex.append(".*");
                case '_' -> regex.append('.');
                default -> regex.append(Pattern.quote(String.valueOf(ch)));
            }
        }
        return Pattern.compile(regex.toString());
    }
}
