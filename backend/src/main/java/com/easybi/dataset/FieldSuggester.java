package com.easybi.dataset;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Sensible defaults for exposing a column as a field, so a dataset (by hand or by the AI) can be built in seconds:
 * numeric non-key columns become summed measures, everything else (text, dates, booleans, keys) a dimension.
 */
public final class FieldSuggester {

    public static final Pattern FIELD_NAME = Pattern.compile("[a-z][a-z0-9_]{0,62}");
    private static final Pattern MONEY = Pattern.compile(
            ".*(amount|amt|price|cost|revenue|sales|balance|salary|fee|total|value|payment|income|profit).*");
    private static final Pattern RATIO = Pattern.compile(".*(percent|pct|ratio|rate|share)");

    private FieldSuggester() {
    }

    public record Suggestion(FieldRole role, Aggregation aggregation, FieldFormat format) {
    }

    public static Suggestion suggest(String column, String sourceType, Set<String> keyColumns) {
        DataKind kind = DataKind.of(sourceType);
        if (kind.temporal()) {
            return new Suggestion(FieldRole.DIMENSION, Aggregation.NONE, FieldFormat.DATE);
        }
        if (kind != DataKind.NUMBER || isKey(column, keyColumns)) {
            return new Suggestion(FieldRole.DIMENSION, Aggregation.NONE, FieldFormat.TEXT);
        }
        String lower = column.toLowerCase(Locale.ROOT);
        if (RATIO.matcher(lower).matches()) {
            return new Suggestion(FieldRole.MEASURE, Aggregation.AVG, FieldFormat.PERCENT);
        }
        if (MONEY.matcher(lower).matches()) {
            return new Suggestion(FieldRole.MEASURE, Aggregation.SUM, FieldFormat.CURRENCY);
        }
        return new Suggestion(FieldRole.MEASURE, Aggregation.SUM, FieldFormat.NUMBER);
    }

    /** Primary/foreign key columns and anything named like an identifier ({@code id}, {@code *_id}, {@code *Id}). */
    static boolean isKey(String column, Set<String> keyColumns) {
        if (keyColumns.contains(column)) {
            return true;
        }
        String lower = column.toLowerCase(Locale.ROOT);
        return lower.equals("id") || lower.endsWith("_id") || lower.endsWith("_key") || lower.endsWith("_code")
                || column.endsWith("Id") || column.endsWith("ID");
    }

    /** A field name from a column name: lower snake case, starting with a letter, at most 63 characters. */
    public static String fieldName(String column) {
        String snake = column.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (snake.isEmpty()) {
            snake = "field";
        }
        if (!Character.isLetter(snake.charAt(0))) {
            snake = "f_" + snake;
        }
        return snake.length() > 63 ? snake.substring(0, 63) : snake;
    }

    /** "total_amount" and "totalAmount" both become "Total Amount". */
    public static String label(String column) {
        String spaced = column.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("[_\\-./]+", " ").trim();
        if (spaced.isEmpty()) {
            return column;
        }
        StringBuilder label = new StringBuilder();
        for (String word : spaced.split("\\s+")) {
            if (!label.isEmpty()) {
                label.append(' ');
            }
            label.append(word.equalsIgnoreCase("id") ? "ID"
                    : Character.toUpperCase(word.charAt(0)) + word.substring(1));
        }
        return label.length() > 200 ? label.substring(0, 200) : label.toString();
    }

    /** A table alias: like a field name but at most 40 characters. */
    public static String alias(String tableName) {
        String name = fieldName(tableName);
        return name.length() > 40 ? name.substring(0, 40) : name;
    }
}
