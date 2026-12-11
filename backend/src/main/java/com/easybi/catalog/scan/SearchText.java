package com.easybi.catalog.scan;

import com.easybi.catalog.scan.SourceSnapshot.ColumnMeta;
import com.easybi.catalog.scan.SourceSnapshot.TableMeta;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Builds the words a table is found by. Identifiers are split into words ({@code customer_order_line},
 * {@code CustomerOrderLine} and {@code customerOrderLine} all yield "customer order line") so people can search in
 * plain words, while the raw identifiers stay searchable too.
 */
public final class SearchText {

    private SearchText() {
    }

    public static String forTable(TableMeta table, String aiDescription) {
        Set<String> words = new LinkedHashSet<>();
        addIdentifier(words, table.schema());
        addIdentifier(words, table.name());
        for (ColumnMeta column : table.columns()) {
            addIdentifier(words, column.name());
            addText(words, column.comment());
        }
        addText(words, table.comment());
        addText(words, aiDescription);
        return String.join(" ", words);
    }

    static void addIdentifier(Set<String> words, String identifier) {
        if (identifier == null || identifier.isBlank()) {
            return;
        }
        words.add(identifier.toLowerCase(Locale.ROOT));
        String spaced = identifier
                .replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                .replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2")
                .replaceAll("[^A-Za-z0-9]+", " ");
        addText(words, spaced);
    }

    static void addText(Set<String> words, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!word.isEmpty()) {
                words.add(word);
            }
        }
    }
}
