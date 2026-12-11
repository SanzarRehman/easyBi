package com.easybi.ai.provider;

import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Finds the JSON object in a model's answer, whatever surrounds it: reasoning blocks ({@code <think>...</think>}),
 * Markdown code fences, or prose before and after. Only an object is accepted, never an array or scalar.
 */
public final class AiJson {

    private static final Pattern THINK = Pattern.compile("(?is)<think>.*?</think>");
    private static final Pattern FENCE = Pattern.compile("(?s)```(?:json|JSON)?\\s*(.*?)```");

    private AiJson() {
    }

    public static Optional<JsonNode> firstObject(String text, JsonMapper json) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        String cleaned = THINK.matcher(text).replaceAll(" ");
        var fence = FENCE.matcher(cleaned);
        if (fence.find()) {
            Optional<JsonNode> inFence = scan(fence.group(1), json);
            if (inFence.isPresent()) {
                return inFence;
            }
        }
        return scan(cleaned, json);
    }

    /** Tries each '{' in turn, taking the balanced object that starts there (string-aware). */
    private static Optional<JsonNode> scan(String text, JsonMapper json) {
        int from = text.indexOf('{');
        while (from >= 0) {
            int end = balancedEnd(text, from);
            if (end > from) {
                try {
                    JsonNode node = json.readTree(text.substring(from, end + 1));
                    if (node != null && node.isObject()) {
                        return Optional.of(node);
                    }
                } catch (JacksonException e) {
                    // not an object here; try the next opening brace
                }
            }
            from = text.indexOf('{', from + 1);
        }
        return Optional.empty();
    }

    private static int balancedEnd(String text, int start) {
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }
}
