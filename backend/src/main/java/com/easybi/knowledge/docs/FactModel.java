package com.easybi.knowledge.docs;

import com.easybi.common.ApiException;
import com.easybi.knowledge.docs.DocumentApi.FactKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The payload of each kind of fact, cleaned the same way whether the model wrote it or a reviewer edited it:
 * known fields only, trimmed and capped, required fields present. Also gives the fact's key (one fact per kind and
 * key in a document) and the table and column it names.
 *
 * <ul>
 *   <li>TERM {@code {name, definition, synonyms[]}}</li>
 *   <li>METRIC {@code {name, definition, table, expression, filter?, unit?}}</li>
 *   <li>TABLE {@code {table, description}}</li>
 *   <li>COLUMN {@code {table, column, description, values?: [{value, meaning}]}}</li>
 *   <li>JOIN {@code {fromTable, fromColumns[], toTable, toColumns[]}}</li>
 *   <li>CHANGE {@code {action: ADD|CHANGE|REMOVE|OTHER, summary, tables[]}}</li>
 * </ul>
 */
public final class FactModel {

    static final int MAX_NAME = 200;
    static final int MAX_TEXT = 2000;
    static final int MAX_FORMULA = 4000;
    static final int MAX_QUOTE = 1000;
    static final int MAX_LIST = 20;
    static final int MAX_VALUES = 50;
    private static final Set<String> ACTIONS = Set.of("ADD", "CHANGE", "REMOVE", "OTHER");
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    /** A cleaned payload, its key, and the table (and column) it names, as written. */
    public record Clean(ObjectNode payload, String key, String table, String column) {
    }

    private FactModel() {
    }

    /** Cleans a payload, or 400 with what is missing. */
    public static Clean clean(FactKind kind, JsonNode raw) {
        if (kind == null || raw == null || !raw.isObject()) {
            throw bad("Give the fact's fields");
        }
        ObjectNode out = NODES.objectNode();
        return switch (kind) {
            case TERM -> {
                String name = required(raw, "name", MAX_NAME, out);
                required(raw, "definition", MAX_TEXT, out);
                out.set("synonyms", strings(raw.path("synonyms"), 10, 100));
                yield new Clean(out, "term:" + norm(name), null, null);
            }
            case METRIC -> {
                String name = required(raw, "name", MAX_NAME, out);
                optional(raw, "definition", MAX_TEXT, out);
                String table = required(raw, "table", MAX_NAME, out);
                required(raw, "expression", MAX_FORMULA, out);
                optional(raw, "filter", MAX_FORMULA, out);
                optional(raw, "unit", 40, out);
                yield new Clean(out, "metric:" + norm(name), table, null);
            }
            case TABLE -> {
                String table = required(raw, "table", MAX_NAME, out);
                required(raw, "description", MAX_TEXT, out);
                yield new Clean(out, "table:" + norm(table), table, null);
            }
            case COLUMN -> {
                String table = required(raw, "table", MAX_NAME, out);
                String column = required(raw, "column", MAX_NAME, out);
                required(raw, "description", MAX_TEXT, out);
                out.set("values", values(raw.path("values")));
                yield new Clean(out, "column:" + norm(table) + "." + norm(column), table, column);
            }
            case JOIN -> {
                String from = required(raw, "fromTable", MAX_NAME, out);
                ArrayNode fromColumns = strings(raw.path("fromColumns"), 4, MAX_NAME);
                String to = required(raw, "toTable", MAX_NAME, out);
                ArrayNode toColumns = strings(raw.path("toColumns"), 4, MAX_NAME);
                if (fromColumns.isEmpty() || fromColumns.size() != toColumns.size()) {
                    throw bad("A join needs the same number of columns on both sides (1 to 4)");
                }
                out.set("fromColumns", fromColumns);
                out.set("toColumns", toColumns);
                String a = norm(from) + "(" + norm(join(fromColumns)) + ")";
                String b = norm(to) + "(" + norm(join(toColumns)) + ")";
                yield new Clean(out, "join:" + (a.compareTo(b) <= 0 ? a + "=" + b : b + "=" + a), from, null);
            }
            case CHANGE -> {
                String action = text(raw.path("action"), 20).toUpperCase(Locale.ROOT);
                out.put("action", ACTIONS.contains(action) ? action : "OTHER");
                String summary = required(raw, "summary", MAX_TEXT, out);
                ArrayNode tables = strings(raw.path("tables"), MAX_LIST, MAX_NAME);
                out.set("tables", tables);
                yield new Clean(out, "change:" + cap(norm(summary), 500), tables.isEmpty() ? null
                        : tables.get(0).asString(), null);
            }
        };
    }

    /** Lower case, single spaces: how names and quotes are compared. */
    public static String norm(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[\\s ]+", " ").strip();
    }

    /**
     * Normalizes a quote and the text it cites for comparison: lower case, letters and digits only with single
     * spaces, so line breaks, hyphenation at line ends, curly quotes and bullets do not matter.
     */
    public static String loose(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("-\\s*\n\\s*", "")
                .replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    static String cap(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max).strip();
    }

    /** All table names a fact names (a CHANGE lists several; a JOIN two). */
    public static List<String> tables(FactKind kind, JsonNode payload) {
        List<String> names = new ArrayList<>();
        switch (kind) {
            case METRIC, TABLE, COLUMN -> names.add(payload.path("table").asString(""));
            case JOIN -> {
                names.add(payload.path("fromTable").asString(""));
                names.add(payload.path("toTable").asString(""));
            }
            case CHANGE -> payload.path("tables").forEach(t -> names.add(t.asString("")));
            case TERM -> {
            }
        }
        names.removeIf(String::isBlank);
        return names;
    }

    private static String required(JsonNode raw, String field, int max, ObjectNode out) {
        String value = text(raw.path(field), max);
        if (value.isEmpty()) {
            throw bad("Give the fact's " + field);
        }
        out.put(field, value);
        return value;
    }

    private static void optional(JsonNode raw, String field, int max, ObjectNode out) {
        String value = text(raw.path(field), max);
        if (!value.isEmpty()) {
            out.put(field, value);
        }
    }

    private static String text(JsonNode node, int max) {
        if (node == null || !(node.isString() || node.isNumber())) {
            return "";
        }
        String text = node.asString().replaceAll("[\\p{Cntrl}&&[^\n]]", " ").replaceAll("[ \t]+", " ").strip();
        return cap(text, max);
    }

    private static ArrayNode strings(JsonNode node, int maxItems, int maxChars) {
        ArrayNode out = NODES.arrayNode();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                String value = text(item, maxChars);
                if (!value.isEmpty() && out.size() < maxItems) {
                    out.add(value);
                }
            }
        }
        return out;
    }

    private static ArrayNode values(JsonNode node) {
        ArrayNode out = NODES.arrayNode();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                String value = text(item.path("value"), 200);
                String meaning = text(item.path("meaning"), 500);
                if (!value.isEmpty() && !meaning.isEmpty() && out.size() < MAX_VALUES) {
                    out.addObject().put("value", value).put("meaning", meaning);
                }
            }
        }
        return out;
    }

    private static String join(ArrayNode columns) {
        List<String> names = new ArrayList<>();
        columns.forEach(c -> names.add(c.asString()));
        return String.join(",", names);
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
