package com.easybi.ai;

import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.common.ApiException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the model is told when EasyBi rejects its answer: the message, and for compiler and resolver errors the
 * machine-readable {@code errors[]} list ({@code code}, {@code message}, {@code path} into the answer's query or
 * dataset, {@code field}, and for formulas {@code position}, {@code length} and the {@code excerpt} they point at),
 * so the model can fix exactly the part that is wrong.
 */
public final class RepairFeedback {

    static final int MAX_ERRORS = 10;
    static final int MAX_EXCERPT = 80;
    private static final Pattern STEP = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)(?:\\[(\\d+)])?");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private RepairFeedback() {
    }

    /** The error as the model reads it. */
    public static String describe(ApiException error, JsonNode answer) {
        if (!(error instanceof ApiErrorsException withErrors) || withErrors.errors().isEmpty()) {
            return error.getMessage();
        }
        List<Map<String, Object>> errors = new ArrayList<>();
        for (ApiError e : withErrors.errors().stream().limit(MAX_ERRORS).toList()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", e.code());
            item.put("message", e.message());
            putIfPresent(item, "path", e.path());
            putIfPresent(item, "field", e.field());
            putIfPresent(item, "position", e.position());
            putIfPresent(item, "length", e.length());
            String excerpt = excerpt(answer, e);
            putIfPresent(item, "excerpt", excerpt);
            errors.add(item);
        }
        return error.getMessage() + "\nerrors (path is inside your \"query\", or your \"dataset\" for dataset "
                + "problems; position and length are 0-based character offsets in that formula): "
                + PromptData.escape(JSON.writeValueAsString(errors));
    }

    /**
     * The text of a formula error: the expression at {@code path} (looked up in the answer's query, then its
     * dataset, then the answer itself), cut at {@code position} and {@code length}. Null when it cannot be found.
     */
    static String excerpt(JsonNode answer, ApiError error) {
        if (answer == null || error.path() == null || error.position() == null) {
            return null;
        }
        for (JsonNode root : List.of(answer.path("query"), answer.path("dataset"), answer)) {
            JsonNode node = at(root, error.path());
            if (node != null && node.isString()) {
                String text = node.asString();
                int start = Math.clamp(error.position(), 0, text.length());
                int length = error.length() == null || error.length() < 1 ? 1 : error.length();
                int end = Math.min(text.length(), start + Math.min(length, MAX_EXCERPT));
                return text.substring(start, end);
            }
        }
        return null;
    }

    /** The node at a path such as {@code calculatedFields[1].expression}, or null. */
    static JsonNode at(JsonNode root, String path) {
        JsonNode node = root;
        for (String part : path.split("\\.")) {
            Matcher m = STEP.matcher(part);
            if (node == null || !m.matches()) {
                return null;
            }
            node = node.get(m.group(1));
            if (node != null && m.group(2) != null) {
                node = node.get(Integer.parseInt(m.group(2)));
            }
        }
        return node;
    }

    private static void putIfPresent(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
