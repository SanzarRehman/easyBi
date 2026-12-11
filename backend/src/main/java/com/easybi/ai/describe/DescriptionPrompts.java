package com.easybi.ai.describe;

import com.easybi.ai.PromptData;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.catalog.CatalogViews.ColumnView;
import com.easybi.catalog.CatalogViews.ConstraintView;
import com.easybi.catalog.CatalogViews.RelationshipView;
import com.easybi.catalog.CatalogViews.TableDetail;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * The prompt for describing one table: names, types, keys, foreign-key neighbours and existing database comments,
 * all inside a data block. Row data only when sample values are switched on and given.
 */
public final class DescriptionPrompts {

    static final int MAX_COLUMNS = 150;
    static final int MAX_RELATIONS = 20;

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "table", Map.of("type", "string", "description", "Description of the table"),
                    "columns", Map.of("type", "array", "items", Map.of(
                            "type", "object",
                            "properties", Map.of(
                                    "name", Map.of("type", "string"),
                                    "description", Map.of("type", "string")),
                            "required", List.of("name", "description")))),
            "required", List.of("table", "columns"));

    private static final String SYSTEM = """
            You write concise business descriptions for a BI data catalog, for business users who do not read SQL.
            Describe what the table holds and what each column means, based only on the names, types, keys, \
            relationships and comments you are given (and sample values, when present). When the meaning is \
            uncertain, give the most likely meaning briefly; never invent specific facts.
            - Table description: one to three sentences, at most 400 characters.
            - Column descriptions: one short sentence each, at most 200 characters, for every column listed, using \
            the column name exactly as given.
            Answer with only this JSON object:
            {"table": "<table description>", "columns": [{"name": "<column name>", "description": "<description>"}]}
            """;

    private DescriptionPrompts() {
    }

    public static AiPrompt build(TableDetail detail, Map<String, List<String>> samples, JsonMapper json) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("schema", detail.table().schema());
        data.put("table", detail.table().name());
        data.put("objectType", detail.table().objectType());
        put(data, "comment", PromptData.cap(detail.table().comment(), 2000));
        put(data, "rowEstimate", detail.table().rowEstimate());
        List<Map<String, Object>> columns = new ArrayList<>();
        for (ColumnView c : detail.columns().stream().limit(MAX_COLUMNS).toList()) {
            Map<String, Object> column = new LinkedHashMap<>();
            column.put("name", c.name());
            column.put("type", c.dataType());
            column.put("nullable", c.nullable());
            if (c.primaryKey()) {
                column.put("primaryKey", true);
            }
            if (c.foreignKey()) {
                column.put("foreignKey", true);
            }
            put(column, "comment", PromptData.cap(c.comment(), 500));
            List<String> values = samples.get(c.name());
            if (values != null && !values.isEmpty()) {
                column.put("sampleValues", values);
            }
            columns.add(column);
        }
        data.put("columns", columns);
        List<Map<String, Object>> references = new ArrayList<>();
        for (ConstraintView k : detail.constraints()) {
            if ("FOREIGN_KEY".equals(k.type()) && references.size() < MAX_RELATIONS) {
                references.add(Map.of("columns", k.columns(), "referencesTable", readable(k.refTableCanonicalId()),
                        "referencesColumns", k.refColumns()));
            }
        }
        if (!references.isEmpty()) {
            data.put("foreignKeys", references);
        }
        List<Map<String, Object>> referencedBy = new ArrayList<>();
        for (RelationshipView r : detail.referencedBy().stream().limit(MAX_RELATIONS).toList()) {
            referencedBy.add(Map.of("table", r.schema() + "." + r.table(), "columns", r.columns()));
        }
        if (!referencedBy.isEmpty()) {
            data.put("referencedBy", referencedBy);
        }
        put(data, "viewDefinition", PromptData.cap(detail.viewDefinition(), 1500));
        String user = "Describe this table and its columns.\n\n" + PromptData.block("table", data, json);
        return new AiPrompt(SYSTEM + "\n" + PromptData.RULES, List.of(AiPrompt.AiMessage.user(user)),
                "table_description", SCHEMA);
    }

    /** "source/schema/table" becomes "schema.table". */
    static String readable(String canonicalId) {
        if (canonicalId == null) {
            return null;
        }
        int slash = canonicalId.indexOf('/');
        return (slash < 0 ? canonicalId : canonicalId.substring(slash + 1)).replace('/', '.');
    }

    private static void put(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
