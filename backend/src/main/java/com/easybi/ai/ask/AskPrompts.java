package com.easybi.ai.ask;

import com.easybi.ai.PromptData;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.query.QueryDefinition.Direction;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryDefinition.TopDirection;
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

    /**
     * Version of the Ask prompts and answer schemas, recorded with every eval run. Change it whenever a prompt or
     * schema changes. 2: calculated fields, measure modifiers, HAVING and top N; repairs quote the errors[] list.
     * 3: catalog notes (kinds, roles, code meanings). 4: glossary kinds, metric and filter rules, term relations.
     */
    static final String VERSION = "ask-5";

    /** Operators a HAVING condition accepts. */
    static final List<String> HAVING_OPERATORS = List.of("EQ", "NEQ", "GT", "GTE", "LT", "LTE", "BETWEEN", "IN",
            "NOT_IN", "IS_NULL", "IS_NOT_NULL");

    static final Map<String, Object> MODIFIER_SCHEMA = object(Map.of(
            "type", enumOf(names(ModifierType.values())),
            "along", string(),
            "partitionBy", array(string()),
            "periods", Map.of("type", "integer"),
            "direction", enumOf(names(Direction.values()))), List.of("type"));

    static final Map<String, Object> QUERY_SCHEMA = object(Map.of(
            "dimensions", array(object(Map.of(
                    "field", string(),
                    "timeGrain", enumOf(names(TimeGrain.values()))), List.of("field"))),
            "measures", array(object(Map.of(
                    "field", string(),
                    "aggregation", enumOf(names(Aggregation.values())),
                    "modifier", MODIFIER_SCHEMA), List.of())),
            "filters", array(object(Map.of(
                    "field", string(),
                    "operator", enumOf(names(Operator.values())),
                    "values", array(string())), List.of("field", "operator", "values"))),
            "sort", array(object(Map.of(
                    "field", string(),
                    "direction", enumOf(names(Direction.values()))), List.of("field"))),
            "limit", Map.of("type", "integer"),
            "calculatedFields", array(object(Map.of(
                    "name", string(),
                    "expression", string(),
                    "label", string()), List.of("name", "expression"))),
            "having", array(object(Map.of(
                    "field", string(),
                    "aggregation", enumOf(names(Aggregation.values())),
                    "operator", enumOf(HAVING_OPERATORS),
                    "values", array(string())), List.of("field", "operator", "values"))),
            "topN", object(Map.of(
                    "field", string(),
                    "aggregation", enumOf(names(Aggregation.values())),
                    "n", Map.of("type", "integer"),
                    "direction", enumOf(names(TopDirection.values())),
                    "partitionBy", array(string()),
                    "others", Map.of("type", "boolean")), List.of("field", "n"))),
            List.of("dimensions", "measures", "filters"));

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

    /** How to read the prepared knowledge on candidate tables and columns (see KnowledgeData). */
    static final String CATALOG_NOTES = """
            Catalog tables may carry a kind (FACT: events to count or sum; ENTITY: things to group by; LOOKUP: code \
            labels; HISTORY: past or finished records; CONFIG and TECHNICAL rarely answer business questions) and a \
            grain (what one row is). Columns may carry "about" (their meaning), a role (NAME and CODE to group and \
            label by, MEASURE to sum or average, CODE and FLAG to filter on, DATE and TIMESTAMP for time; avoid \
            TECHNICAL and VERSION) and "values" (code meanings: use those exact values in filters). Prefer tables \
            not marked emptyWhenProfiled. draftDescriptions marks AI text nobody reviewed yet.
            """;

    static final String QUERY_RULES = """
            Query JSON ("query"):
            - "dimensions": fields to group by, {"field": "<field name>"}; add "timeGrain" (DAY, WEEK, MONTH, \
            QUARTER or YEAR) only on date or timestamp fields to group by period.
            - "measures": {"field": "<field name>", "aggregation": "SUM|AVG|MIN|MAX|COUNT|COUNT_DISTINCT"}. \
            {"aggregation": "COUNT"} without a field counts rows. SUM and AVG need number fields.
            - "filters" (all must hold): {"field", "operator", "values": [...]}. Operators: EQ, NEQ, GT, GTE, LT, LTE \
            (one value); IN, NOT_IN (one or more values); BETWEEN (two values, inclusive); CONTAINS, STARTS_WITH \
            (one text value); IS_NULL, IS_NOT_NULL (no values); RELATIVE_DATE on date fields with one of %s. \
            Values are strings; dates as YYYY-MM-DD.
            - "sort": {"field": "<field name or result column>", "direction": "ASC|DESC"}; "limit": number of rows \
            (default 500, at most 10000).
            - At least one dimension or measure. Use field names exactly as listed in the data; never invent one.
            - Fields marked "masked" can only be counted (COUNT or COUNT_DISTINCT), never grouped by period or \
            filtered by RELATIVE_DATE, and never used in a formula except as the direct argument of COUNT or \
            COUNT_DISTINCT.
            - Result columns: a dimension is named after its field; a measure "<field>__<aggregation in lower \
            case>" (e.g. "amount__sum"), the row count "row_count"; a measure with a modifier adds \
            "__<modifier in lower case>" (e.g. "amount__sum__running_total"). HAVING, topN and sort may name them.
            Advanced analysis (all optional; leave them out when the question does not need them):
            - "calculatedFields": [{"name": "<a-z0-9_ name>", "expression": "<formula>", "label": "..."}], for \
            values no field holds (ratios, differences, durations, conditional counts). Use the name like a field. \
            Formula language: fields as [field name]; numbers; 'text' in single quotes; + - * / (dividing by zero \
            gives empty); = <> < <= > >=; AND OR NOT; IS NULL, IS NOT NULL; IN (...); CASE WHEN ... THEN ... ELSE \
            ... END; functions IF(cond, a, b), COALESCE, NULLIF, CONCAT, UPPER, LOWER, TRIM, LENGTH, LEFT, RIGHT, \
            YEAR, QUARTER, MONTH, DAY, DATE_TRUNC('month', [date]), DATEDIFF('day', [start], [end]), TODAY(), \
            ROUND(x, digits), ABS, FLOOR, CEIL, and the aggregates SUM, AVG, MIN, MAX, COUNT([x]), COUNT(), \
            COUNT_DISTINCT. Units: 'day', 'week', 'month', 'quarter', 'year'. A formula is either row-level (no \
            aggregate: use it as a dimension, or as a measure with an aggregation) or aggregate (e.g. \
            SUM([profit]) / NULLIF(SUM([revenue]), 0): only as a measure, with "aggregation": "NONE"). Never nest \
            an aggregate inside another, never mix aggregated and plain fields outside an aggregate.
            - "modifier" on a measure turns the aggregated value into: PERCENT_OF_TOTAL (share of the total; \
            "partitionBy": [dimension fields] for the share within each group), RUNNING_TOTAL (cumulative, \
            "along" a dimension, by default the date dimension), RANK or DENSE_RANK ("direction" DESC ranks the \
            largest 1; "partitionBy" ranks within groups), MOVING_AVERAGE ("periods": 2-366), \
            PREVIOUS_PERIOD_VALUE, PREVIOUS_PERIOD_DIFFERENCE, PREVIOUS_PERIOD_PERCENT_CHANGE (against the previous \
            period: needs a date dimension with a timeGrain), LAST_YEAR_VALUE, LAST_YEAR_DIFFERENCE, \
            LAST_YEAR_PERCENT_CHANGE (against the same period a year earlier). Add the same measure without a \
            modifier too when the question wants the value as well as its change or share.
            - "having": conditions on aggregated values, e.g. "customers with more than 5 orders": \
            [{"field": "<result column of a measure, or a field>", "aggregation": "<when naming a field>", \
            "operator": "%s", "values": [...]}].
            - "topN": {"field": "<result column of a measure, or a field>", "aggregation": "<when naming a \
            field>", "n": 1-1000, "direction": "TOP|BOTTOM", "partitionBy": [dimension fields, for the top N \
            within each group], "others": true to add one "Others" row for the rest (one dimension only)}. Use \
            topN for "top/bottom N" and "best/worst N" questions.
            Visual ("visual"): {"type": "<%s>", "options": {"title": "..."}}. LINE or AREA for trends over time, \
            BAR or COLUMN to compare categories, PIE or DONUT only for a few parts of a whole, KPI for one number, \
            TABLE for detailed lists.
            Also give "title" (a short chart title), "explanation" (one or two sentences: what the chart shows and \
            how it answers the question) and "assumptions" (how you interpreted anything ambiguous; empty if none).
            """.formatted(Arrays.toString(RelativeDates.Period.values()), String.join("|", HAVING_OPERATORS),
            String.join("|", names(VisualType.values())));

    static String datasetSystem(LocalDate today) {
        return """
                You turn a business question into a chart for EasyBi, a BI tool. You never write SQL: you pick one \
                of the datasets given and fill in a structured query over its fields.
                Answer with only this JSON object:
                {"datasetId": <id of the dataset you use, or 0 when none of them can answer the question>, \
                "query": {...}, "visual": {...}, "title": "...", "explanation": "...", "assumptions": [...]}
                When datasetId is 0, explain in "explanation" what data is missing and leave the query minimal.
                """ + CATALOG_NOTES + QUERY_RULES + "Today is " + today + ".\n\n" + PromptData.RULES;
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
                """ + CATALOG_NOTES + QUERY_RULES + "Today is " + today + ".\n\n" + PromptData.RULES;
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

    /** The dataset part of a path proposal: tables by id and fields; EasyBi adds the joins. */
    static final String PATH_DATASET_JSON = """
            Dataset JSON ("dataset"): {"name": "...", "description": "...", "tables": [{"alias": "<a-z0-9_>", \
            "tableId": <id>}, ...], "fields": [{"name": "<a-z0-9_ field name>", "tableAlias": "...", "column": \
            "<column exactly as given>", "label": "<business label>", "role": "DIMENSION|MEASURE", \
            "aggregation": "NONE for dimensions, SUM|AVG|MIN|MAX|COUNT|COUNT_DISTINCT for measures"}]}
            - The first table is the base table: the one whose rows are counted or summed. Name each table once, except to join a table to itself along a relationship linking it to itself (an employee's manager, a parent category): name it again with its own alias; that copy is the row the previous copy points to.
            """;

    static String pathProposalSystem(LocalDate today) {
        return """
                You turn a business question into a chart for EasyBi, a BI tool. No existing dataset fits, so you \
                also propose a dataset: the tables it needs (from the candidate tables given) and the fields \
                (business names for columns) the chart needs. You never write SQL and never give joins: EasyBi \
                joins the tables along verified relationships, adding tables between them when needed.
                """ + PATH_DATASET_JSON + """
                - Use only the tables and columns listed. Include every field the query uses, and the query must \
                refer to the dataset's field names.
                Answer with only this JSON object:
                {"dataset": {...}, "query": {...}, "visual": {...}, "title": "...", "explanation": "...", \
                "assumptions": [...]}
                """ + CATALOG_NOTES + QUERY_RULES + "Today is " + today + ".\n\n" + PromptData.RULES;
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
                + "are the preferred source for it; candidate columns mapped to one are marked glossaryTerm. "
                + "A term's \"kind\" says what it names: CONCEPT (a business thing; \"mainTable\" holds one row "
                + "per thing), ATTRIBUTE (a property of a concept), METRIC or FILTER. A METRIC or FILTER with a "
                + "\"rule\" is defined exactly, in the formula language over the columns of rule.table: when the "
                + "question uses the term, compute it that way and no other. For a METRIC use rule.measure as an "
                + "aggregate calculated field (aggregation NONE) and add rule.onlyRowsWhere as a filter (or inside "
                + "the formula with IF/CASE when other measures must not be filtered); for a FILTER add "
                + "rule.condition as a row-level calculated field and filter on it being true. Write the columns "
                + "with the field names of your query. \"related\" lists how the term relates to others "
                + "(HAS, PART_OF, IS_A, ATTRIBUTE_OF, MEASURES, RELATED_TO).\n" + PromptData.block("glossary", terms, json) + "\n\n";
    }

    /** Verified examples close to the question, as a data block with how to use them, or "" without any. */
    static String examples(List<Map<String, Object>> examples, JsonMapper json) {
        if (examples.isEmpty()) {
            return "";
        }
        return "The examples block has earlier questions with answers that data stewards verified (or corrected): "
                + "the dataset (datasetId) or the proposed tables and joins (dataset), and the query. When the new "
                + "question asks the same thing as an example, or a close variant, answer it the same way: the same "
                + "dataset, or the same tables, joins, measures, formulas and filters, changing only what the new "
                + "question changes (another period, value, grouping or limit). Examples guide; the datasets and "
                + "tables offered below are still the only ones you may use, and field names must exist in them.\n"
                + PromptData.block("examples", examples, json) + "\n\n";
    }

    /**
     * For a chart of a dashboard build: which datasets the dashboard's other charts share, and the base table a new
     * proposal should start from so it can be merged into them; "" without any.
     */
    static String shared(List<Dataset> shared) {
        if (shared.isEmpty()) {
            return "";
        }
        String ids = String.join(", ", shared.stream().map(d -> String.valueOf(d.id())).toList());
        return "This question is one chart of a dashboard. The dashboard's other charts share the dataset"
                + (shared.size() == 1 ? " with datasetId " : "s with datasetIds ") + ids + ": when "
                + (shared.size() == 1 ? "it" : "one of them") + " can answer the question, use it. When you propose "
                + "a new dataset instead, start it from the base table "
                + PromptData.cap(shared.getFirst().base().qualifiedName(), 200) + " and join the other tables to "
                + "it, when the question allows, so the dashboard keeps one dataset.\n\n";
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

    private static Map<String, Object> merge(Map<String, Object> a, Map<String, Object> b) {
        Map<String, Object> merged = new LinkedHashMap<>(a);
        merged.putAll(b);
        return merged;
    }
}
