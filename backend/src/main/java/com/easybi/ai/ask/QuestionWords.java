package com.easybi.ai.ask;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The content words of a question, lower-case and crudely singularised ("orders" → "order", "categories" →
 * "categor"), used as prefixes for lexical retrieval. Letters and digits only, so they are safe in a tsquery.
 */
public final class QuestionWords {

    static final int MAX_WORDS = 12;

    private static final Set<String> STOP = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "by", "can", "did", "do", "does", "each", "for", "from",
            "get", "give", "how", "i", "in", "into", "is", "it", "its", "list", "me", "much", "many", "my", "of",
            "on", "or", "our", "per", "please", "show", "tell", "than", "that", "the", "their", "there", "these",
            "this", "those", "to", "was", "we", "were", "what", "when", "where", "which", "who", "whose", "why",
            "with", "you", "your", "all", "any", "chart", "graph", "plot", "display", "see", "want", "would",
            "like", "versus", "vs", "over", "between", "about", "had", "has", "have");

    private QuestionWords() {
    }

    public static List<String> of(String question) {
        if (question == null) {
            return List.of();
        }
        Set<String> words = new LinkedHashSet<>();
        for (String w : question.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() < 2 || STOP.contains(w)) {
                continue;
            }
            words.add(stem(w));
            if (words.size() >= MAX_WORDS) {
                break;
            }
        }
        return new ArrayList<>(words);
    }

    static String stem(String word) {
        if (word.length() > 4 && word.endsWith("ies")) {
            return word.substring(0, word.length() - 3);
        }
        if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }

    /** True when some token of {@code text} (split like identifiers) starts with {@code word}. */
    static boolean matches(String text, String word) {
        if (text == null) {
            return false;
        }
        String spaced = text.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        for (String token : spaced.split("[^\\p{L}\\p{N}]+")) {
            if (token.startsWith(word)) {
                return true;
            }
        }
        return false;
    }
}
