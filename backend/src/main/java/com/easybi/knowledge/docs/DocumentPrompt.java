package com.easybi.knowledge.docs;

import com.easybi.ai.PromptData;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.knowledge.docs.DocumentApi.FactKind;
import com.easybi.knowledge.docs.DocumentText.Chunk;
import com.easybi.knowledge.docs.FactModel.Clean;
import com.easybi.knowledge.docs.SchemaNames.Table;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The prompt that reads document chunks into facts, and the parsing of the answer. A fact is kept only when its
 * quote really occurs in the chunk it cites (or another chunk of the same call, which then becomes its chunk):
 * the citation is what lets a steward trust it.
 */
final class DocumentPrompt {

    static final String VERSION = "doc-1";
    static final int MAX_FACTS_PER_CALL = 25;
    static final int MAX_CATALOG_CHARS = 15_000;
    static final int MAX_TABLE_DESCRIPTION = 150;
    static final int MAX_TERMS = 200;

    /** A fact with its cited chunk and quote. */
    record Found(FactKind kind, Clean fact, int chunk, Integer page, String quote) {
    }

    record Parsed(List<Found> facts, int dropped) {
    }

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of("facts", Map.of("type", "array", "items", Map.of("type", "object",
                    "properties", Map.of(
                            "kind", Map.of("type", "string",
                                    "enum", List.of("TERM", "METRIC", "TABLE", "COLUMN", "JOIN", "CHANGE")),
                            "chunk", Map.of("type", "integer"),
                            "quote", Map.of("type", "string")),
                    "required", List.of("kind", "chunk", "quote")))),
            "required", List.of("facts"));

    static final String SYSTEM = """
            You read business documents (specifications, change requests, policies, glossaries) for a BI \
            platform and pull out facts that help answer questions about the data. Take only what the document \
            states; never guess or add knowledge of your own. Kinds of fact and their fields:
            - TERM: a business term the document defines. {"name", "definition", "synonyms": [...]}
            - METRIC: a number the business measures, with how it is computed. {"name", "definition", "table", \
            "expression", "filter", "unit"}. "expression" aggregates the columns of ONE table in this formula \
            language: columns as [column_name]; numbers; 'text' in single quotes; + - * /; = <> < <= > >=; AND OR \
            NOT; IS NULL; IN (...); CASE WHEN ... THEN ... ELSE ... END; IF(cond, a, b), COALESCE, NULLIF, \
            DATEDIFF('day', [start], [end]), DATE_TRUNC('month', [date]); aggregates SUM, AVG, MIN, MAX, \
            COUNT([x]), COUNT(), COUNT_DISTINCT([x]). Example: SUM([amount]) / NULLIF(COUNT(), 0). "filter" \
            (optional) is a condition on each row, e.g. [status] = 'DONE'. Leave the metric out when the \
            document does not say how to compute it (a TERM may still fit).
            - TABLE: what a database table holds. {"table", "description"}
            - COLUMN: what a column means, and what its codes mean. {"table", "column", "description", \
            "values": [{"value", "meaning"}]}
            - JOIN: how two tables connect. {"fromTable", "fromColumns": [...], "toTable", "toColumns": [...]}
            - CHANGE (change requests): a change to the data: a new, changed or removed table, column, code or \
            rule. {"action": "ADD|CHANGE|REMOVE|OTHER", "summary", "tables": [...]}
            Every fact also has "chunk" (the number of the chunk it comes from) and "quote": the exact words of the \
            document that state it, copied character for character, at most 300 characters. A fact whose quote \
            is not in the document is thrown away.
            Write table and column names as the catalog block has them when the document means one of them; \
            keep the document's own name for a table the catalog does not have. Write descriptions and \
            definitions for business users, in one to three sentences. Skip terms the glossary already has \
            unless the document defines them differently.
            Answer with only this JSON object, at most 25 facts, the most useful first:
            {"facts": [{"kind": "...", "chunk": 0, "quote": "...", <the kind's fields>}]}
            """;

    private DocumentPrompt() {
    }

    static AiPrompt prompt(String title, DocumentApi.Kind kind, SchemaNames names, List<String> terms,
                           List<Chunk> chunks, JsonMapper json) {
        Map<String, Object> catalog = new LinkedHashMap<>();
        catalog.put("schema", names.schema());
        List<Map<String, String>> tables = new ArrayList<>();
        int chars = 0;
        for (Table t : names.tables()) {
            Map<String, String> entry = new LinkedHashMap<>();
            entry.put("table", t.name());
            if (t.description() != null && !t.description().isBlank()) {
                entry.put("about", PromptData.cap(t.description(), MAX_TABLE_DESCRIPTION));
            }
            chars += t.name().length() + entry.getOrDefault("about", "").length() + 24;
            if (chars > MAX_CATALOG_CHARS) {
                break;
            }
            tables.add(entry);
        }
        catalog.put("tables", tables);
        if (!terms.isEmpty()) {
            catalog.put("glossaryTerms", terms.stream().limit(MAX_TERMS).toList());
        }
        List<Map<String, Object>> parts = chunks.stream().map(c -> {
            Map<String, Object> part = new LinkedHashMap<>();
            part.put("chunk", c.idx());
            if (c.page() != null) {
                part.put("page", c.page());
            }
            part.put("text", c.text());
            return part;
        }).toList();
        String message = "Document “" + title + "” (" + label(kind) + "). Pull out the facts of these chunks.\n\n"
                + PromptData.block("catalog", catalog, json) + "\n\n"
                + PromptData.block("document", Map.of("chunks", parts), json);
        return new AiPrompt(SYSTEM + "\n" + PromptData.RULES, List.of(AiPrompt.AiMessage.user(message)),
                "document_facts", SCHEMA);
    }

    private static String label(DocumentApi.Kind kind) {
        return switch (kind) {
            case CR -> "a change request";
            case SPEC -> "a specification";
            case POLICY -> "a policy";
            case GLOSSARY -> "a glossary";
            case OTHER -> "a document";
        };
    }

    /** The facts of an answer whose quotes are found; the rest count as dropped. */
    static Parsed parse(JsonNode answer, List<Chunk> chunks) {
        List<Found> found = new ArrayList<>();
        int dropped = 0;
        if (answer == null || !answer.path("facts").isArray()) {
            return new Parsed(found, 0);
        }
        for (JsonNode item : answer.path("facts")) {
            if (found.size() >= MAX_FACTS_PER_CALL) {
                dropped++;
                continue;
            }
            FactKind kind = kind(item.path("kind").asString(""));
            String quote = item.path("quote").isString() ? item.path("quote").asString().strip() : "";
            Chunk chunk = kind == null || quote.length() < 8 ? null : cited(chunks, item.path("chunk").asInt(-1), quote);
            if (chunk == null) {
                dropped++;
                continue;
            }
            try {
                found.add(new Found(kind, FactModel.clean(kind, item), chunk.idx(), chunk.page(),
                        FactModel.cap(quote, FactModel.MAX_QUOTE)));
            } catch (RuntimeException e) {
                dropped++;
            }
        }
        return new Parsed(found, dropped);
    }

    private static FactKind kind(String value) {
        try {
            return FactKind.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The chunk that holds the quote: the cited one first, else any other of the call. */
    static Chunk cited(List<Chunk> chunks, int idx, String quote) {
        String needle = FactModel.loose(quote);
        if (needle.length() < 8) {
            return null;
        }
        Chunk named = chunks.stream().filter(c -> c.idx() == idx).findFirst().orElse(null);
        if (named != null && FactModel.loose(named.text()).contains(needle)) {
            return named;
        }
        return chunks.stream().filter(c -> c != named && FactModel.loose(c.text()).contains(needle)).findFirst()
                .orElse(null);
    }
}
