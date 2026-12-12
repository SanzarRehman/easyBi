package com.easybi.ai.describe;

import com.easybi.ai.PromptData;
import com.easybi.ai.describe.DescriptionContext.Link;
import com.easybi.ai.describe.DescriptionContext.ProfileFacts;
import com.easybi.ai.describe.DescriptionContext.Term;
import com.easybi.ai.provider.AiPrompt;
import com.easybi.catalog.CatalogViews.ColumnView;
import com.easybi.catalog.CatalogViews.ConstraintView;
import com.easybi.catalog.CatalogViews.RelationshipView;
import com.easybi.catalog.CatalogViews.TableDetail;
import com.easybi.profile.ColumnProfiler.TopValue;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * The prompt for describing one table and preparing it for questions: names, types, keys, joins and what is on the
 * other side of them, database comments, profile statistics, reviewed descriptions of same-named columns and
 * glossary terms, all inside a data block. Row values only when sample values are switched on.
 */
public final class DescriptionPrompts {

    public static final String VERSION = "describe-2";
    static final int MAX_COLUMNS = 150;
    static final int MAX_RELATIONS = 20;
    static final int MAX_VALUE_MEANINGS = 15;

    private static final Map<String, Object> VALUE = Map.of("type", "object", "properties", Map.of(
            "value", Map.of("type", "string"), "meaning", Map.of("type", "string")),
            "required", List.of("value", "meaning"));

    static final Map<String, Object> SCHEMA = Map.of(
            "type", "object",
            "properties", Map.of(
                    "table", Map.of("type", "string", "description", "Description of the table"),
                    "kind", Map.of("type", "string"),
                    "grain", Map.of("type", "string"),
                    "columns", Map.of("type", "array", "items", Map.of(
                            "type", "object",
                            "properties", Map.of(
                                    "name", Map.of("type", "string"),
                                    "description", Map.of("type", "string"),
                                    "role", Map.of("type", "string"),
                                    "unit", Map.of("type", "string"),
                                    "values", Map.of("type", "array", "items", VALUE)),
                            "required", List.of("name", "description", "role")))),
            "required", List.of("table", "kind", "grain", "columns"));

    private static final String SYSTEM = """
            You prepare a BI data catalog so that business questions can be answered from it correctly. For one \
            table you write what it holds and what each column means, for business users who do not read SQL, and \
            you classify the table and its columns. Base everything only on what you are given: names, types, keys, \
            joins and the tables on their other side, comments, profile statistics, sample values, descriptions of \
            same-named columns and glossary terms. When the meaning is uncertain, give the most likely meaning \
            briefly; never invent specific facts.

            Write:
            - "table": one to three sentences, at most 400 characters: what one row is about, and the business \
            questions the table helps answer.
            - "kind": one of FACT (events or transactions: one row per thing that happened), ENTITY (things the \
            business talks about, with their attributes), LOOKUP (a short list of codes and labels), BRIDGE (links \
            rows of two other tables), HISTORY (past states, an audit trail or an archive), CONFIG (settings or \
            definitions of the system), TECHNICAL (internal plumbing such as locks, queues, schema versions), OTHER.
            - "grain": what one row is, as "One row per ...", at most 150 characters.
            - "columns": for every column listed, using the column name exactly as given:
              - "description": one short sentence, at most 200 characters. For a column that points to another \
            table, say what it points to.
              - "role": one of IDENTIFIER (this table's own row id), REFERENCE (points to a row of another table), \
            CODE (a category, status or type with few values), NAME (a human-readable name or label), TEXT (free \
            text), MEASURE (an amount or quantity to sum or average), DATE, TIMESTAMP, FLAG (yes or no), VERSION (a \
            revision or lock counter), TECHNICAL (internal plumbing, rarely useful in an answer), OTHER.
              - "unit": only for a MEASURE (or a duration, size or amount) whose unit is clear, for example \
            "milliseconds", "bytes", "USD"; otherwise leave it out.
              - "values": only for CODE and FLAG columns, and only values that appear in the column's topValues or \
            sampleValues: each value exactly as given, with its meaning. Leave out values whose meaning you cannot \
            tell. At most 15.
            When a same-named column has a reviewed description (knownColumns) and means the same here, reuse it. \
            Use glossary term names where they apply. A table that was empty when profiled is still described by \
            its purpose.
            Answer with only this JSON object:
            {"table": "...", "kind": "...", "grain": "One row per ...", "columns": [{"name": "...", \
            "description": "...", "role": "...", "unit": "...", "values": [{"value": "...", "meaning": "..."}]}]}
            """;

    private DescriptionPrompts() {
    }

    /** The prompt with sample values only (no profile, joins or glossary). */
    public static AiPrompt build(TableDetail detail, Map<String, List<String>> samples, JsonMapper json) {
        return build(detail, DescriptionContext.samplesOnly(samples), json);
    }

    public static AiPrompt build(TableDetail detail, DescriptionContext context, JsonMapper json) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("schema", detail.table().schema());
        data.put("table", detail.table().name());
        data.put("objectType", detail.table().objectType());
        put(data, "comment", PromptData.cap(detail.table().comment(), 2000));
        put(data, "rowEstimate", detail.table().rowEstimate());
        if (Boolean.TRUE.equals(context.emptyWhenProfiled())) {
            data.put("emptyWhenProfiled", true);
        }
        List<Map<String, Object>> columns = new ArrayList<>();
        for (ColumnView c : detail.columns().stream().limit(MAX_COLUMNS).toList()) {
            columns.add(column(c, context));
        }
        data.put("columns", columns);
        List<Map<String, Object>> joins = joins(detail, context);
        if (!joins.isEmpty()) {
            data.put("joins", joins);
        }
        List<Map<String, Object>> referencedBy = new ArrayList<>();
        if (context.links().isEmpty()) {
            for (RelationshipView r : detail.referencedBy().stream().limit(MAX_RELATIONS).toList()) {
                referencedBy.add(Map.of("table", r.schema() + "." + r.table(), "columns", r.columns()));
            }
        }
        if (!referencedBy.isEmpty()) {
            data.put("referencedBy", referencedBy);
        }
        if (!context.knownColumns().isEmpty()) {
            data.put("knownColumns", context.knownColumns());
        }
        if (!context.terms().isEmpty()) {
            List<Map<String, Object>> terms = new ArrayList<>();
            for (Term t : context.terms()) {
                Map<String, Object> term = new LinkedHashMap<>();
                term.put("term", t.name());
                put(term, "definition", t.definition());
                put(term, "column", t.column());
                terms.add(term);
            }
            data.put("glossaryTerms", terms);
        }
        put(data, "viewDefinition", PromptData.cap(detail.viewDefinition(), 1500));
        String user = "Describe and classify this table and its columns.\n\n" + PromptData.block("table", data, json);
        return new AiPrompt(SYSTEM + "\n" + PromptData.RULES, List.of(AiPrompt.AiMessage.user(user)),
                "table_description", SCHEMA);
    }

    private static Map<String, Object> column(ColumnView c, DescriptionContext context) {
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
        List<String> values = context.samples().get(c.name());
        if (values != null && !values.isEmpty()) {
            column.put("sampleValues", values);
        }
        ProfileFacts p = context.profiles().get(c.name());
        if (p != null) {
            Map<String, Object> profile = new LinkedHashMap<>();
            if (p.nullPct() != null) {
                profile.put("nullPct", BigDecimal.valueOf(p.nullPct()).setScale(1, RoundingMode.HALF_UP));
            }
            put(profile, "distinct", p.distinct());
            put(profile, "min", p.min());
            put(profile, "max", p.max());
            if (p.topValues() != null && !p.topValues().isEmpty()) {
                List<Map<String, Object>> top = new ArrayList<>();
                for (TopValue v : p.topValues()) {
                    top.add(Map.of("value", v.value() == null ? "(null)" : v.value(), "count", v.count()));
                }
                profile.put("topValues", top);
            }
            column.put("profile", profile);
        }
        return column;
    }

    /** Registry joins when known (verified or awaiting review, with the other table's kind and description). */
    private static List<Map<String, Object>> joins(TableDetail detail, DescriptionContext context) {
        List<Map<String, Object>> joins = new ArrayList<>();
        if (!context.links().isEmpty()) {
            for (Link l : context.links()) {
                Map<String, Object> join = new LinkedHashMap<>();
                join.put("table", l.table());
                join.put("on", l.on());
                if (!l.verified()) {
                    join.put("unreviewed", true);
                }
                put(join, "kind", l.kind());
                put(join, "about", l.description());
                joins.add(join);
            }
            return joins;
        }
        for (ConstraintView k : detail.constraints()) {
            if ("FOREIGN_KEY".equals(k.type()) && joins.size() < MAX_RELATIONS) {
                joins.add(Map.of("columns", k.columns(), "referencesTable", readable(k.refTableCanonicalId()),
                        "referencesColumns", k.refColumns()));
            }
        }
        return joins;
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
