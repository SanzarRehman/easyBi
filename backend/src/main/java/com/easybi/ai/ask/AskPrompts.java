package com.easybi.ai.ask;

import com.easybi.ai.PromptData;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.query.QueryDefinition.Direction;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.RelativeDates;
import com.easybi.report.ReportApi.VisualType;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * Prompts and JSON schemas for "Ask". The model only ever fills in EasyBi's structured query definition (and, when
 * no dataset fits, a dataset definition over catalog tables); both are validated by the regular query compiler and
 * dataset resolver before anything is returned, and nothing it writes is ever used as SQL.
 */
final class AskPrompts {

    private AskPrompts() {
    }

    static final Map<String, Object> QUERY_SCHEMA = object(Map.of(
            "dimensions", array(object(Map.of(
                    "field", string(),
                    "timeGrain", enumOf(names(TimeGrain.values()))), List.of("field"))),
            "measures", array(object(Map.of(
                    "field", string(),
                    "aggregation", enumOf(names(aggregations()))), List.of("aggregation"))),
            "filters", array(object(Map.of(
                    "field", string(),
                    "operator", enumOf(names(Operator.values())),
                    "values", array(string())), List.of("field", "operator", "values"))),
            "sort", array(object(Map.of(
                    "field", string(),
                    "direction", enumOf(names(Direction.values()))), List.of("field"))),
            "limit", Map.of("type", "integer")), List.of("dimensions", "measures", "filters"));

    static final Map<String, Object> VISUAL_SCHEMA = object(Map.of(
            "type", enumOf(names(VisualType.values())),
            "options", object(Map.of(
                    "title", string(),
                    "showLegend", Map.of("type", "boolean"),
                    "stacked", Map.of("type", "boolean")), List.of())), List.of("type"));

    private static final Map<String, Object> DRAFT_PROPERTIES = Map.of(
            "query", QUERY_SCHEMA,
            "visual", VISUAL_SCHEMA,
            "title", string(),
            "explanation", string(),
            "assumptions", array(string()));

    static final Map<String, Object> DATASET_ANSWER_SCHEMA = object(merge(DRAFT_PROPERTIES,
            Map.of("datasetId", Map.of("type", "integer"))),
            List.of("datasetId", "query", "visual", "title", "explanation", "assumptions"));

    static final Map<String, Object> PROPOSAL_SCHEMA = object(merge(DRAFT_PROPERTIES, Map.of(
            "dataset", object(Map.of(
                    "name", string(),
                    "description", string(),
                    "tables", array(object(Map.of(
                            "alias", string(),
                            "tableId", Map.of("type", "integer"),
                            "parentAlias", string(),
                            "joinColumns", array(object(Map.of(
                                    "parentColumn", string(),
                                    "childColumn", string()), List.of("parentColumn", "childColumn")))),
                            List.of("alias", "tableId"))),
                    "fields", array(object(Map.of(
                            "name", string(),
                            "tableAlias", string(),
                            "column", string(),
                            "label", string(),
                            "role", enumOf(names(FieldRole.values())),
                            "aggregation", enumOf(names(Aggregation.values()))),
                            List.of("name", "tableAlias", "column", "label", "role", "aggregation")))),
                    List.of("name", "tables", "fields")))),
            List.of("dataset", "query", "visual", "title", "explanation", "assumptions"));

    private static final String QUERY_RULES = """
            Query JSON ("query"):
            - "dimensions": fields to group by, {"field": "<field name>"}; add "timeGrain" (DAY, WEEK, MONTH, \
            QUARTER or YEAR) only on date or timestamp fields to group by period.
            - "measures": {"field": "<field name>", "aggregation": "SUM|AVG|MIN|MAX|COUNT|COUNT_DISTINCT"}. \
            {"aggregation": "COUNT"} without a field counts rows. SUM and AVG need number fields.
            - "filters" (all must hold): {"field", "operator", "values": [...]}. Operators: EQ, NEQ, GT, GTE, LT, LTE \
            (one value); IN, NOT_IN (one or more values); BETWEEN (two values, inclusive); CONTAINS, STARTS_WITH \
            (one text value); IS_NULL, IS_NOT_NULL (no values); RELATIVE_DATE on date fields with one of %s. \
            Values are strings; dates as YYYY-MM-DD.
            - "sort": {"field": "<field name>", "direction": "ASC|DESC"}; "limit": number of rows (default 500, \
            at most 10000). Use a sort and a limit for "top N" questions.
            - At least one dimension or measure. Use field names exactly as listed in the data; never invent one.
            - Fields marked "masked" can only be counted (COUNT or COUNT_DISTINCT), never grouped by period or \
            filtered by RELATIVE_DATE.
            Visual ("visual"): {"type": "<%s>", "options": {"title": "..."}}. LINE or AREA for trends over time, \
            BAR or COLUMN to compare categories, PIE or DONUT only for a few parts of a whole, KPI for one number, \
            TABLE for detailed lists.
            Also give "title" (a short chart title), "explanation" (one or two sentences: what the chart shows and \
            how it answers the question) and "assumptions" (how you interpreted anything ambiguous; empty if none).
            """.formatted(Arrays.toString(RelativeDates.Period.values()), String.join("|", names(VisualType.values())));

    static String datasetSystem(LocalDate today) {
        return """
                You turn a business question into a chart for EasyBi, a BI tool. You never write SQL: you pick one \
                of the datasets given and fill in a structured query over its fields.
                Answer with only this JSON object:
                {"datasetId": <id of the dataset you use, or 0 when none of them can answer the question>, \
                "query": {...}, "visual": {...}, "title": "...", "explanation": "...", "assumptions": [...]}
                When datasetId is 0, explain in "explanation" what data is missing and leave the query minimal.
                """ + QUERY_RULES + "Today is " + today + ".\n\n" + PromptData.RULES;
    }

    static String proposalSystem(LocalDate today) {
        return """
                You turn a business question into a chart for EasyBi, a BI tool. No existing dataset fits, so you \
                also propose a dataset: a base table plus joined tables from the candidate tables given, and the \
                fields (business names for columns) the chart needs. You never write SQL.
                Dataset JSON ("dataset"): {"name": "...", "description": "...", "tables": [{"alias": "<a-z0-9_>", \
                "tableId": <id>}, {"alias": "...", "tableId": <id>, "parentAlias": "<alias of a table listed before>"}], \
                "fields": [{"name": "<a-z0-9_ field name>", "tableAlias": "...", "column": "<column exactly as \
                given>", "label": "<business label>", "role": "DIMENSION|MEASURE", "aggregation": \
                "NONE for dimensions, SUM|AVG|MIN|MAX|COUNT|COUNT_DISTINCT for measures"}]}
                - The first table is the base table and has no parentAlias. Join a table only to a table it has a \
                foreign key with (listed under foreignKeys); EasyBi finds the join columns itself. Give \
                "joinColumns" only to choose between several foreign keys.
                - Use only the tables and columns listed. Include every field the query uses, and the query must \
                refer to the dataset's field names.
                Answer with only this JSON object:
                {"dataset": {...}, "query": {...}, "visual": {...}, "title": "...", "explanation": "...", \
                "assumptions": [...]}
                """ + QUERY_RULES + "Today is " + today + ".\n\n" + PromptData.RULES;
    }

    /** Step one with a large catalog: pick tables from a compact list. */
    static String selectionSystem(int max) {
        return """
                You help EasyBi, a BI tool, answer a business question from its data catalog. The table_list block \
                lists candidate tables by name and a short description. Choose the tables needed to answer the \
                question: at most %d, the main table (what is counted or summed) first. Leave out tables that only \
                link others: EasyBi finds the tables between them itself. You never write SQL.
                Answer with only this JSON object: {"tableIds": [<tableId>, ...]}
                """.formatted(max) + "\n" + PromptData.RULES;
    }

    /** Step two: the chosen tables in full; the model names tables and fields, EasyBi builds the joins. */
    static final Map<String, Object> PATH_PROPOSAL_SCHEMA = object(merge(DRAFT_PROPERTIES, Map.of(
            "dataset", object(Map.of(
                    "name", string(),
                    "description", string(),
                    "tables", array(object(Map.of(
                            "alias", string(),
                            "tableId", Map.of("type", "integer")), List.of("alias", "tableId"))),
                    "fields", array(object(Map.of(
                            "name", string(),
                            "tableAlias", string(),
                            "column", string(),
                            "label", string(),
                            "role", enumOf(names(FieldRole.values())),
                            "aggregation", enumOf(names(Aggregation.values()))),
                            List.of("name", "tableAlias", "column", "label", "role", "aggregation")))),
                    List.of("name", "tables", "fields")))),
            List.of("dataset", "query", "visual", "title", "explanation", "assumptions"));

    static String pathProposalSystem(LocalDate today) {
        return """
                You turn a business question into a chart for EasyBi, a BI tool. No existing dataset fits, so you \
                also propose a dataset: the tables it needs (from the candidate tables given) and the fields \
                (business names for columns) the chart needs. You never write SQL and never give joins: EasyBi \
                joins the tables along verified relationships, adding tables between them when needed.
                Dataset JSON ("dataset"): {"name": "...", "description": "...", "tables": [{"alias": "<a-z0-9_>", \
                "tableId": <id>}, ...], "fields": [{"name": "<a-z0-9_ field name>", "tableAlias": "...", "column": \
                "<column exactly as given>", "label": "<business label>", "role": "DIMENSION|MEASURE", \
                "aggregation": "NONE for dimensions, SUM|AVG|MIN|MAX|COUNT|COUNT_DISTINCT for measures"}]}
                - The first table is the base table: the one whose rows are counted or summed. Name each table once.
                - Use only the tables and columns listed. Include every field the query uses, and the query must \
                refer to the dataset's field names.
                Answer with only this JSON object:
                {"dataset": {...}, "query": {...}, "visual": {...}, "title": "...", "explanation": "...", \
                "assumptions": [...]}
                """ + QUERY_RULES + "Today is " + today + ".\n\n" + PromptData.RULES;
    }

    /**
     * Approved glossary definitions of terms that occur in the question, as a data block with a short instruction;
     * "" when there are none (the prompt is then exactly as without a glossary).
     */
    static String glossary(List<Map<String, Object>> terms, JsonMapper json) {
        if (terms.isEmpty()) {
            return "";
        }
        return "The glossary block has the approved business definitions of terms used in the question. Read the "
                + "question with these meanings; the tables, columns and datasets a term is mapped to (mappedTo) "
                + "are the preferred source for it; candidate columns mapped to one are marked glossaryTerm.\n" + PromptData.block("glossary", terms, json) + "\n\n";
    }

    // ---- schema helpers ---------------------------------------------------------------------------------------

    static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (!required.isEmpty()) {
            schema.put("required", required);
        }
        return schema;
    }

    static Map<String, Object> array(Map<String, Object> items) {
        return Map.of("type", "array", "items", items);
    }

    static Map<String, Object> string() {
        return Map.of("type", "string");
    }

    static Map<String, Object> enumOf(List<String> values) {
        return Map.of("type", "string", "enum", values);
    }

    static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }

    private static Aggregation[] aggregations() {
        return Arrays.stream(Aggregation.values()).filter(a -> a != Aggregation.NONE).toArray(Aggregation[]::new);
    }

    private static Map<String, Object> merge(Map<String, Object> a, Map<String, Object> b) {
        Map<String, Object> merged = new LinkedHashMap<>(a);
        merged.putAll(b);
        return merged;
    }
}
