package com.easybi.query;

import com.easybi.SemanticTestSupport;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Measure modifiers, HAVING, top N and calculated fields against real PostgreSQL, with real row and column policies.
 * Fixture {@code analytics.kpi_fact}: units per segment and day; monthly A 2023-01 10, 2023-02 20, 2024-01 40,
 * 2024-03 60 (no 2024-02); B 2023-01 5, 2024-01 15, 2024-02 25; C 2024-02 100; no segment 2024-03 7.
 */
class AnalyticQueryIT extends SemanticTestSupport {

    private static final Map<String, Object> MONTH = Map.of("field", "day", "timeGrain", "MONTH");
    private static final Map<String, Object> YEAR = Map.of("field", "day", "timeGrain", "YEAR");
    private static final Map<String, Object> SEGMENT = Map.of("field", "segment");
    private static final Map<String, Object> UNITS = Map.of("field", "units");

    private long dataset(List<Map<String, Object>> calculated) {
        Map<String, Object> body = new HashMap<>(Map.of("workspaceId", workspace, "name", unique("Kpi"), "tables",
                List.of(Map.of("alias", "fact", "tableId", tableId("analytics", "kpi_fact")))));
        if (calculated != null) {
            body.put("calculatedFields", calculated);
        }
        long id = createDataset(admin, body);
        assertThat(post(admin, "/api/datasets/" + id + "/publish", Map.of())).hasStatus(204);
        return id;
    }

    private long dataset() {
        return dataset(null);
    }

    private static Map<String, Object> q(long dataset, List<?> dimensions, List<?> measures) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("datasetId", dataset);
        q.put("dimensions", dimensions);
        q.put("measures", measures);
        return q;
    }

    private static Map<String, Object> units(Map<String, Object> modifier) {
        return Map.of("field", "units", "modifier", modifier);
    }

    private static Map<String, Object> calc(String name, String expression) {
        return Map.of("name", name, "expression", expression);
    }

    /** Rows with numbers as plain decimals rounded to 4 places, for exact comparisons. */
    private static List<List<String>> plain(JsonNode result) {
        List<List<String>> out = new ArrayList<>();
        result.get("rows").forEach(row -> {
            List<String> cells = new ArrayList<>();
            row.forEach(cell -> cells.add(cell.isNull() ? null : cell.isNumber()
                    ? cell.decimalValue().setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros()
                    .toPlainString() : cell.asString()));
            out.add(cells);
        });
        return out;
    }

    private static List<String> row(String... cells) {
        return Arrays.asList(cells);
    }

    private JsonNode error(MockHttpSession session, Map<String, Object> query, int status) {
        JsonNode problem = body(post(session, "/api/query", query), status);
        assertThat(problem.get("errors")).as(problem.toString()).hasSize(1);
        return problem.get("errors").get(0);
    }

    // ---- modifiers ----------------------------------------------------------------------------------------------

    @Test
    void runningTotalsAndMovingAveragesRunAlongEachSegment() {
        long ds = dataset();
        JsonNode result = query(admin, q(ds, List.of(SEGMENT, MONTH), List.of(
                units(Map.of("type", "RUNNING_TOTAL", "along", "day")),
                units(Map.of("type", "MOVING_AVERAGE", "periods", 2)))));
        assertThat(plain(result)).containsExactly(
                row("A", "2023-01-01", "10", "10"), row("A", "2023-02-01", "30", "15"),
                row("A", "2024-01-01", "70", "30"), row("A", "2024-03-01", "130", "50"),
                row("B", "2023-01-01", "5", "5"), row("B", "2024-01-01", "20", "10"),
                row("B", "2024-02-01", "45", "20"), row("C", "2024-02-01", "100", "100"),
                row(null, "2024-03-01", "7", "7"));
        JsonNode running = result.get("columns").get(2);
        assertThat(running.get("name").asString()).isEqualTo("units__sum__running_total");
        assertThat(running.get("modifier").asString()).isEqualTo("RUNNING_TOTAL");
        assertThat(running.get("label").asString()).isEqualTo("Units (running total)");
        assertThat(result.get("columns").get(3).get("label").asString()).contains("2-period moving average");
        assertThat(result.get("sql").asString()).startsWith("with \"q1\" as (select");
    }

    @Test
    void periodComparisonsFindTheRightPeriodDespiteGaps() {
        long ds = dataset();
        JsonNode result = query(admin, q(ds, List.of(SEGMENT, MONTH), List.of(UNITS,
                units(Map.of("type", "PREVIOUS_PERIOD_VALUE")),
                units(Map.of("type", "PREVIOUS_PERIOD_DIFFERENCE")),
                units(Map.of("type", "LAST_YEAR_VALUE")),
                units(Map.of("type", "LAST_YEAR_PERCENT_CHANGE")))));
        assertThat(plain(result)).containsExactly(
                row("A", "2023-01-01", "10", null, null, null, null),
                row("A", "2023-02-01", "20", "10", "10", null, null),
                row("A", "2024-01-01", "40", null, null, "10", "3"),
                row("A", "2024-03-01", "60", null, null, null, null),
                row("B", "2023-01-01", "5", null, null, null, null),
                row("B", "2024-01-01", "15", null, null, "5", "2"),
                row("B", "2024-02-01", "25", "15", "10", null, null),
                row("C", "2024-02-01", "100", null, null, null, null),
                row(null, "2024-03-01", "7", null, null, null, null));
        assertThat(result.get("columns").get(6).get("format").asString()).isEqualTo("PERCENT");

        JsonNode yearly = query(admin, q(ds, List.of(YEAR), List.of(UNITS,
                units(Map.of("type", "PREVIOUS_PERIOD_PERCENT_CHANGE")),
                units(Map.of("type", "LAST_YEAR_DIFFERENCE")))));
        assertThat(plain(yearly)).containsExactly(row("2023-01-01", "35", null, null),
                row("2024-01-01", "247", "6.0571", "212"));

        JsonNode daily = query(admin, q(ds, List.of(Map.of("field", "day")), List.of(
                units(Map.of("type", "PREVIOUS_PERIOD_VALUE")))));
        assertThat(plain(daily).get(1)).as("a date without grain compares days").containsExactly("2023-01-15", null);
    }

    @Test
    void percentOfTotalAndRanksOverallAndWithinADimension() {
        long ds = dataset();
        Map<String, Object> query = q(ds, List.of(SEGMENT), List.of(UNITS,
                units(Map.of("type", "PERCENT_OF_TOTAL")), units(Map.of("type", "RANK")),
                units(Map.of("type", "DENSE_RANK", "direction", "ASC"))));
        query.put("sort", List.of(Map.of("field", "units__sum", "direction", "DESC")));
        assertThat(plain(query(admin, query))).containsExactly(row("A", "130", "0.461", "1", "4"),
                row("C", "100", "0.3546", "2", "3"), row("B", "45", "0.1596", "3", "2"),
                row(null, "7", "0.0248", "4", "1"));

        JsonNode within = query(admin, q(ds, List.of(SEGMENT, YEAR), List.of(UNITS,
                units(Map.of("type", "PERCENT_OF_TOTAL", "partitionBy", List.of("segment"))),
                units(Map.of("type", "RANK", "partitionBy", List.of("segment"))))));
        assertThat(plain(within)).containsExactly(row("A", "2023-01-01", "30", "0.2308", "2"),
                row("A", "2024-01-01", "100", "0.7692", "1"), row("B", "2023-01-01", "5", "0.1111", "2"),
                row("B", "2024-01-01", "40", "0.8889", "1"), row("C", "2024-01-01", "100", "1", "1"),
                row(null, "2024-01-01", "7", "1", "1"));
    }

    @Test
    void modifiersAreValidatedWithPathsAndCodes() {
        long ds = dataset();
        JsonNode along = error(admin, q(ds, List.of(SEGMENT, MONTH, Map.of("field", "id")), List.of(
                units(Map.of("type", "RUNNING_TOTAL", "along", "nope")))), 400);
        assertThat(along.get("code").asString()).isEqualTo("NOT_A_DIMENSION");
        assertThat(along.get("path").asString()).isEqualTo("measures[0].modifier");
        assertThat(error(admin, q(ds, List.of(SEGMENT), List.of(units(Map.of("type", "LAST_YEAR_VALUE")))), 400)
                .get("code").asString()).isEqualTo("MODIFIER_NEEDS_TIME_GRAIN");
        assertThat(error(admin, q(ds, List.of(SEGMENT, Map.of("field", "id")), List.of(
                units(Map.of("type", "RUNNING_TOTAL")))), 400).get("code").asString())
                .isEqualTo("MODIFIER_NEEDS_ALONG");
        assertThat(error(admin, q(ds, List.of(MONTH), List.of(units(Map.of("type", "MOVING_AVERAGE")))), 400)
                .get("message").asString()).contains("periods");
        assertThat(error(admin, q(ds, List.of(MONTH), List.of(Map.of("field", "segment", "aggregation", "MAX",
                "modifier", Map.of("type", "RUNNING_TOTAL")))), 400).get("message").asString())
                .contains("numeric measure");
        assertThat(detail(post(admin, "/api/query", q(ds, List.of(MONTH), List.of(units(Map.of("type",
                "SOMETHING"))))), 400)).contains("SOMETHING").contains("PERCENT_OF_TOTAL");
    }

    // ---- HAVING and top N ---------------------------------------------------------------------------------------

    @Test
    void havingFiltersAggregatedValuesBeforeAndAfterModifiers() {
        long ds = dataset();
        Map<String, Object> query = q(ds, List.of(SEGMENT), List.of(UNITS));
        query.put("having", List.of(Map.of("field", "units__sum", "operator", "GT", "values", List.of(50))));
        assertThat(plain(query(admin, query))).containsExactly(row("A", "130"), row("C", "100"));

        query.put("having", List.of(Map.of("field", "id", "aggregation", "COUNT", "operator", "GTE",
                "values", List.of(3))));
        assertThat(plain(query(admin, query))).as("a measure the query does not show")
                .containsExactly(row("A", "130"), row("B", "45"));

        query.put("having", List.of(Map.of("field", "units", "operator", "BETWEEN", "values", List.of(40, "100"))));
        assertThat(plain(query(admin, query))).containsExactly(row("B", "45"), row("C", "100"));

        Map<String, Object> share = q(ds, List.of(SEGMENT), List.of(UNITS, units(Map.of("type",
                "PERCENT_OF_TOTAL"))));
        share.put("having", List.of(Map.of("field", "units__sum__percent_of_total", "operator", "GT",
                "values", List.of(0.3))));
        assertThat(plain(query(admin, share))).as("shares of the grand total, then filtered")
                .containsExactly(row("A", "130", "0.461"), row("C", "100", "0.3546"));

        query.put("having", List.of(Map.of("field", "segment", "operator", "EQ", "values", List.of("A"))));
        JsonNode dimension = error(admin, query, 400);
        assertThat(dimension.get("code").asString()).isEqualTo("NOT_A_MEASURE");
        assertThat(dimension.get("path").asString()).isEqualTo("having[0]");
        query.put("having", List.of(Map.of("field", "units__sum", "operator", "CONTAINS", "values", List.of("1"))));
        assertThat(error(admin, query, 400).get("code").asString()).isEqualTo("OPERATOR_NOT_ALLOWED");
    }

    @Test
    void topAndBottomNOverallPerGroupAndWithOthers() {
        long ds = dataset();
        Map<String, Object> top = q(ds, List.of(SEGMENT), List.of(UNITS));
        top.put("topN", Map.of("field", "units", "n", 2));
        assertThat(plain(query(admin, top))).containsExactly(row("A", "130"), row("C", "100"));

        top.put("topN", Map.of("field", "units__sum", "n", 1, "direction", "BOTTOM"));
        assertThat(plain(query(admin, top))).containsExactly(row(null, "7"));

        Map<String, Object> perSegment = q(ds, List.of(SEGMENT, YEAR), List.of(UNITS));
        perSegment.put("topN", Map.of("field", "units", "n", 1, "partitionBy", List.of("segment")));
        assertThat(plain(query(admin, perSegment))).containsExactly(row("A", "2024-01-01", "100"),
                row("B", "2024-01-01", "40"), row("C", "2024-01-01", "100"), row(null, "2024-01-01", "7"));

        Map<String, Object> others = q(ds, List.of(SEGMENT), List.of(UNITS, Map.of("aggregation", "COUNT"),
                Map.of("field", "units", "aggregation", "AVG")));
        others.put("topN", Map.of("field", "units", "n", 2, "others", true));
        JsonNode withOthers = query(admin, others);
        assertThat(plain(withOthers)).containsExactly(row("A", "130", "5", "26"), row("C", "100", "1", "100"),
                row("Others", "52", "4", null));
        assertThat(withOthers.get("warnings").toString()).contains("Avg of Units").contains("Others");

        others.put("sort", List.of(Map.of("field", "units__sum", "direction", "ASC")));
        assertThat(plain(query(admin, others))).as("Others stays last").extracting(r -> r.get(0))
                .containsExactly("C", "A", "Others");

        Map<String, Object> ranked = q(ds, List.of(SEGMENT), List.of(units(Map.of("type", "PERCENT_OF_TOTAL"))));
        ranked.put("topN", Map.of("field", "units__sum__percent_of_total", "n", 1));
        assertThat(plain(query(admin, ranked))).as("rank by a modified measure").containsExactly(row("A", "0.461"));

        top.put("topN", Map.of("field", "units", "n", 0));
        assertThat(error(admin, top, 400).get("path").asString()).isEqualTo("topN");
        perSegment.put("topN", Map.of("field", "units", "n", 2, "others", true));
        assertThat(error(admin, perSegment, 400).get("code").asString()).isEqualTo("INVALID_TOP_N");
    }

    // ---- calculated fields --------------------------------------------------------------------------------------

    @Test
    void calculatedFieldsOfTheDatasetAndOfTheQuery() {
        long ds = dataset(List.of(
                calc("double_units", "[units] * 2"),
                calc("avg_units", "SUM([units]) / COUNT()"),
                calc("size_band", "CASE WHEN [units] >= 30 THEN 'big' ELSE 'small' END"),
                calc("seg_label", "CONCAT(COALESCE([segment], 'none'), '-', YEAR([day]))")));
        JsonNode bands = query(admin, q(ds, List.of(Map.of("field", "size_band")), List.of(
                Map.of("field", "double_units"), Map.of("field", "avg_units"), UNITS)));
        assertThat(plain(bands)).containsExactly(row("big", "380", "63.3333", "190"),
                row("small", "184", "13.1429", "92"));
        assertThat(bands.get("columns").get(1).get("name").asString()).isEqualTo("double_units__sum");
        assertThat(bands.get("columns").get(2).get("name").asString()).isEqualTo("avg_units");

        assertThat(plain(query(admin, q(ds, List.of(Map.of("field", "seg_label")), List.of(UNITS)))))
                .containsExactly(row("A-2023", "30"), row("A-2024", "100"), row("B-2023", "5"), row("B-2024", "40"),
                        row("C-2024", "100"), row("none-2024", "7"));

        Map<String, Object> adHoc = q(ds, List.of(Map.of("field", "quarter")), List.of(UNITS));
        adHoc.put("calculatedFields", List.of(calc("quarter", "DATE_TRUNC('quarter', [day])"),
                calc("recent", "[day] >= '2024-01-01' AND DATEDIFF('day', [day], TODAY()) > 0")));
        adHoc.put("filters", List.of(Map.of("field", "recent", "operator", "EQ", "values", List.of(true)),
                Map.of("field", "seg_label", "operator", "STARTS_WITH", "values", List.of("a"))));
        assertThat(plain(query(admin, adHoc))).containsExactly(row("2024-01-01", "100"));

        Map<String, Object> functions = q(ds, List.of(), List.of(Map.of("field", "e1"), Map.of("field", "e2"),
                Map.of("field", "e3"), Map.of("field", "e4"), Map.of("field", "e5"), Map.of("field", "e6"),
                Map.of("field", "e7"), Map.of("field", "e8"), Map.of("field", "e9")));
        functions.put("calculatedFields", List.of(
                calc("e1", "LENGTH(CONCAT([segment], 'xyz'))"),
                calc("e2", "ROUND([units] / 7, 2)"),
                calc("e3", "ABS(-[units]) + FLOOR(2.7) + CEIL(2.1)"),
                calc("e4", "MONTH([day]) * 100 + DAY([day])"),
                calc("e5", "COALESCE(NULLIF([units], 30), 0)"),
                calc("e6", "IF(LOWER([segment]) = 'a' AND LEFT('abc', 2) = 'ab' AND RIGHT('abc', 1) IN ('c', 'd'), "
                        + "1, 0)"),
                calc("e7", "DATEDIFF('month', '2023-11-30', [day]) + DATEDIFF('year', '2020-06-01', [day]) * 100"),
                calc("e8", "QUARTER([day]) + DATEDIFF('week', '2023-12-20', [day]) * 10"),
                calc("e9", "LENGTH(TRIM('  ab  ')) + LENGTH(UPPER([segment])) + [units] * 0")));
        functions.put("filters", List.of(Map.of("field", "id", "operator", "EQ", "values", List.of(4))));
        assertThat(plain(query(admin, functions))).containsExactly(
                row("4", "4.29", "35", "105", "0", "1", "402", "21", "3"));
    }

    @Test
    void formulaErrorsComeBackWithCodePathFieldAndPosition() {
        long ds = dataset(List.of(calc("ratio", "SUM([units]) / COUNT()")));
        Map<String, Object> query = q(ds, List.of(SEGMENT), List.of(Map.of("field", "bad")));
        query.put("calculatedFields", List.of(calc("bad", "SUM([units]) + [nope]")));
        JsonNode unknown = error(admin, query, 400);
        assertThat(unknown.get("code").asString()).isEqualTo("UNKNOWN_FIELD");
        assertThat(unknown.get("path").asString()).isEqualTo("calculatedFields[0].expression");
        assertThat(unknown.get("field").asString()).isEqualTo("bad");
        assertThat(unknown.get("position").asInt()).isEqualTo(15);
        assertThat(unknown.get("length").asInt()).isEqualTo(6);

        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("[segment] + 1", "TYPE_MISMATCH");
        cases.put("SUM([units]) + [units]", "MIXED_AGGREGATION");
        cases.put("SUM(COUNT([units]))", "NESTED_AGGREGATE");
        cases.put("[units] +", "SYNTAX_ERROR");
        cases.put("FOO([units])", "UNKNOWN_FUNCTION");
        cases.put("1 + 2", "CONSTANT_FORMULA");
        cases.put("[segment] = NULL", "USE_IS_NULL");
        cases.put("[day] > 'soon'", "TYPE_MISMATCH");
        cases.forEach((expression, code) -> {
            query.put("calculatedFields", List.of(calc("bad", expression)));
            assertThat(error(admin, query, 400).get("code").asString()).as(expression).isEqualTo(code);
        });

        Map<String, Object> asDimension = q(ds, List.of(Map.of("field", "ratio")), List.of());
        JsonNode dimension = error(admin, asDimension, 400);
        assertThat(dimension.get("code").asString()).isEqualTo("AGGREGATE_AS_DIMENSION");
        assertThat(dimension.get("path").asString()).isEqualTo("dimensions[0]");
        Map<String, Object> filtered = q(ds, List.of(SEGMENT), List.of(UNITS));
        filtered.put("filters", List.of(Map.of("field", "ratio", "operator", "GT", "values", List.of(1))));
        assertThat(error(admin, filtered, 400).get("code").asString()).isEqualTo("AGGREGATE_IN_FILTER");
        Map<String, Object> clash = q(ds, List.of(SEGMENT), List.of(UNITS));
        clash.put("calculatedFields", List.of(calc("units", "[units] + 1")));
        assertThat(error(admin, clash, 400).get("code").asString()).isEqualTo("NAME_CONFLICT");
    }

    @Test
    void datasetCalculatedFieldsAreCheckedSavedKeptAndRemoved() {
        Map<String, Object> body = new HashMap<>(Map.of("workspaceId", workspace, "name", unique("Calc"), "tables",
                List.of(Map.of("alias", "fact", "tableId", tableId("analytics", "kpi_fact"))),
                "calculatedFields", List.of(calc("x", "[units] * 2"), calc("y", "[nope]"))));
        JsonNode bad = body(post(admin, "/api/datasets", body), 400).get("errors").get(0);
        assertThat(bad.get("code").asString()).isEqualTo("UNKNOWN_FIELD");
        assertThat(bad.get("path").asString()).isEqualTo("calculatedFields[1].expression");
        assertThat(bad.get("field").asString()).isEqualTo("y");

        body.put("calculatedFields", List.of(calc("a", "[b] + 1"), calc("b", "[a] * 2")));
        assertThat(body(post(admin, "/api/datasets", body), 400).get("errors").get(0).get("code").asString())
                .isEqualTo("CIRCULAR_REFERENCE");
        body.put("calculatedFields", List.of(calc("segment", "[units]")));
        assertThat(body(post(admin, "/api/datasets", body), 400).get("errors").get(0).get("code").asString())
                .isEqualTo("NAME_CONFLICT");
        body.put("calculatedFields", List.of(Map.of("name", "t", "expression", "SUM([units])", "role",
                "DIMENSION")));
        assertThat(body(post(admin, "/api/datasets", body), 400).get("errors").get(0).get("code").asString())
                .isEqualTo("AGGREGATE_AS_DIMENSION");

        body.put("calculatedFields", List.of(calc("double_units", "[units] * 2"),
                Map.of("name", "share", "label", "Share", "expression", "SUM([units]) / NULLIF(SUM([units]), 0)",
                        "format", "PERCENT"),
                calc("band", "IF([units] > 20, 'high', 'low')"), calc("double_band", "CONCAT([band], [band])")));
        JsonNode validation = body(post(admin, "/api/datasets/validate", body), 200);
        assertThat(validation.get("calculatedFields")).hasSize(4);
        long id = createDataset(admin, body);
        JsonNode detail = body(get(admin, "/api/datasets/" + id), 200);
        JsonNode calculated = detail.get("calculatedFields");
        assertThat(calculated.get(0).get("dataType").asString()).isEqualTo("NUMBER");
        assertThat(calculated.get(0).get("kind").asString()).isEqualTo("ROW");
        assertThat(calculated.get(0).get("role").asString()).isEqualTo("MEASURE");
        assertThat(calculated.get(0).get("aggregation").asString()).isEqualTo("SUM");
        assertThat(calculated.get(0).get("label").asString()).isEqualTo("Double Units");
        assertThat(calculated.get(1).get("kind").asString()).isEqualTo("AGGREGATE");
        assertThat(calculated.get(1).get("aggregation").asString()).isEqualTo("NONE");
        assertThat(calculated.get(1).get("format").asString()).isEqualTo("PERCENT");
        assertThat(calculated.get(2).get("role").asString()).isEqualTo("DIMENSION");
        assertThat(calculated.get(3).get("references").toString()).isEqualTo("[\"band\"]");
        assertThat(calculated.get(3).get("access").asString()).isEqualTo("VISIBLE");
        assertThat(plain(query(admin, q(id, List.of(Map.of("field", "double_band")), List.of(Map.of("field",
                "share")))))).containsExactly(row("highhigh", "1"), row("lowlow", "1"));

        Map<String, Object> update = new HashMap<>(body);
        update.remove("calculatedFields");
        assertThat(put(admin, "/api/datasets/" + id, update)).hasStatus(204);
        assertThat(body(get(admin, "/api/datasets/" + id), 200).get("calculatedFields")).as("kept").hasSize(4);

        update.put("fields", List.of(Map.of("tableAlias", "fact", "column", "segment")));
        JsonNode removed = body(put(admin, "/api/datasets/" + id, update), 400).get("errors").get(0);
        assertThat(removed.get("code").asString()).isEqualTo("UNKNOWN_FIELD");
        assertThat(removed.get("path").asString()).isEqualTo("calculatedFields[0].expression");

        update.put("calculatedFields", List.of());
        assertThat(put(admin, "/api/datasets/" + id, update)).hasStatus(204);
        assertThat(body(get(admin, "/api/datasets/" + id), 200).get("calculatedFields")).isEmpty();
    }

    // ---- security -----------------------------------------------------------------------------------------------

    @Test
    void rowSecurityHoldsUnderModifiersTopNAndFormulas() {
        long attribute = attribute("segment");
        rowPolicy("analytics", "kpi_fact", "segment", attribute);
        String name = unique("seg");
        long userId = createUser(admin, name, "ANALYST");
        put(admin, "/api/workspaces/" + workspace + "/members/" + userId, Map.of("role", "VIEWER"));
        setValues(userId, attribute, List.of("A", "B"));
        MockHttpSession analyst = login(name, TEST_PASSWORD);
        long ds = dataset(List.of(calc("c_units", "IF([segment] = 'C', [units], 0)"), calc("rows", "COUNT()")));

        JsonNode share = query(analyst, q(ds, List.of(SEGMENT), List.of(UNITS, units(Map.of("type",
                "PERCENT_OF_TOTAL")), units(Map.of("type", "RANK")), Map.of("field", "c_units"),
                Map.of("field", "rows"))));
        assertThat(plain(share)).containsExactly(row("A", "130", "0.7429", "1", "0", "5"),
                row("B", "45", "0.2571", "2", "0", "3"));
        assertThat(share.get("appliedSecurity").get("rowFilters")).hasSize(1);

        Map<String, Object> others = q(ds, List.of(SEGMENT), List.of(UNITS));
        others.put("topN", Map.of("field", "units", "n", 1, "others", true));
        assertThat(plain(query(analyst, others))).containsExactly(row("A", "130"), row("Others", "45"));

        JsonNode running = query(analyst, q(ds, List.of(YEAR), List.of(UNITS, units(Map.of("type",
                "RUNNING_TOTAL")), units(Map.of("type", "LAST_YEAR_VALUE")))));
        assertThat(plain(running)).containsExactly(row("2023-01-01", "35", "35", null),
                row("2024-01-01", "140", "175", "35"));

        Map<String, Object> having = q(ds, List.of(SEGMENT), List.of(UNITS));
        having.put("having", List.of(Map.of("field", "units", "operator", "GT", "values", List.of(0))));
        assertThat(plain(query(analyst, having))).extracting(r -> r.get(0)).containsExactly("A", "B");
        assertThat(plain(query(admin, having))).as("the exempt administrator sees every segment")
                .extracting(r -> r.get(0)).containsExactly("A", "B", "C", null);
    }

    @Test
    void maskedAndHiddenColumnsCannotLeakThroughFormulasOrWindows() {
        columnPolicy("analytics", "kpi_fact", "units", "MASK_FULL");
        columnPolicy("analytics", "kpi_fact", "segment", "HIDE");
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        long ds = dataset(List.of(calc("double_units", "[units] * 2"), calc("counted", "COUNT([units])")));

        Map<String, Object> sum = q(ds, List.of(YEAR), List.of(Map.of("field", "x")));
        sum.put("calculatedFields", List.of(calc("x", "SUM([units])")));
        JsonNode masked = error(analyst, sum, 403);
        assertThat(masked.get("code").asString()).isEqualTo("FIELD_MASKED");
        assertThat(masked.get("field").asString()).isEqualTo("x");
        assertThat(masked.get("position").asInt()).isEqualTo(4);

        sum.put("calculatedFields", List.of(calc("x", "[units] > 50")));
        sum.put("measures", List.of(Map.of("aggregation", "COUNT")));
        sum.put("filters", List.of(Map.of("field", "x", "operator", "EQ", "values", List.of(true))));
        assertThat(error(analyst, sum, 403).get("code").asString()).as("nor probed in a filter")
                .isEqualTo("FIELD_MASKED");

        assertThat(error(analyst, q(ds, List.of(YEAR), List.of(Map.of("field", "double_units"))), 403)
                .get("field").asString()).isEqualTo("double_units");
        JsonNode views = body(get(analyst, "/api/datasets/" + ds), 200).get("calculatedFields");
        assertThat(views.get(0).get("access").asString()).isEqualTo("HIDDEN");
        assertThat(views.get(1).get("access").asString()).isEqualTo("VISIBLE");

        JsonNode counted = query(analyst, q(ds, List.of(YEAR), List.of(Map.of("field", "counted"),
                Map.of("field", "units", "aggregation", "COUNT", "modifier", Map.of("type", "RUNNING_TOTAL")))));
        assertThat(plain(counted)).as("masked values can still be counted, with modifiers too")
                .containsExactly(row("2023-01-01", "3", "3"), row("2024-01-01", "7", "10"));

        Map<String, Object> hidden = q(ds, List.of(YEAR), List.of(Map.of("aggregation", "COUNT")));
        hidden.put("calculatedFields", List.of(calc("h", "UPPER([Segment])")));
        JsonNode denied = error(analyst, hidden, 403);
        assertThat(denied.get("code").asString()).as("by label too").isEqualTo("FIELD_HIDDEN");
        assertThat(denied.get("path").asString()).isEqualTo("calculatedFields[0].expression");

        Map<String, Object> rank = q(ds, List.of(YEAR), List.of(Map.of("aggregation", "COUNT")));
        rank.put("topN", Map.of("field", "units", "n", 1));
        assertThat(error(analyst, rank, 403).get("code").asString()).as("top N by a masked sum")
                .isEqualTo("FIELD_MASKED");
    }

    // ---- endpoints ----------------------------------------------------------------------------------------------

    @Test
    void explainIsForDevelopersAndValidateForEveryReader() {
        long ds = dataset();
        Map<String, Object> query = q(ds, List.of(SEGMENT), List.of(units(Map.of("type", "RANK"))));
        query.put("calculatedFields", List.of(calc("big", "[units] > 20")));
        query.put("filters", List.of(Map.of("field", "big", "operator", "EQ", "values", List.of(true))));

        JsonNode explained = body(post(admin, "/api/query/explain", query), 200);
        assertThat(explained.get("dialect").asString()).isEqualTo("PostgreSQL");
        assertThat(explained.get("sql").asString()).startsWith("with \"q1\" as (").contains("rank() over");
        assertThat(explained.get("params").get("limit").asInt()).isEqualTo(501);
        assertThat(explained.get("params").get("p0").asInt()).isEqualTo(20);
        assertThat(explained.get("columns").get(1).get("name").asString()).isEqualTo("units__sum__rank");
        assertThat(countAudit("QUERY_EXPLAINED", ds)).isEqualTo(1);

        assertThat(post(member("VIEWER", "BI_DEVELOPER"), "/api/query/explain", query)).hasStatus(200);
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        assertThat(detail(post(analyst, "/api/query/explain", query), 403)).contains("developers");

        JsonNode checked = body(post(analyst, "/api/query/validate", query), 200);
        assertThat(checked.get("columns").get(1).get("modifier").asString()).isEqualTo("RANK");
        assertThat(checked.has("sql")).isFalse();
        query.put("calculatedFields", List.of(calc("big", "[units] >")));
        JsonNode problem = body(post(analyst, "/api/query/validate", query), 400);
        assertThat(problem.get("detail").asString()).contains("Expected");
        assertThat(problem.get("errors").get(0).get("code").asString()).isEqualTo("SYNTAX_ERROR");
        assertThat(post(member(null, "ANALYST"), "/api/query/validate", query)).hasStatus(404);
    }

    @Test
    void reportsSaveAndRunAdvancedQueries() {
        long ds = dataset();
        Map<String, Object> body = report(workspace, ds, unique("Top segments"), "BAR");
        Map<String, Object> query = new HashMap<>(q(ds, List.of(Map.of("field", "band")), List.of(UNITS,
                units(Map.of("type", "PERCENT_OF_TOTAL")))));
        query.put("calculatedFields", List.of(calc("band", "IF([units] >= 30, 'big', 'small')")));
        query.put("topN", Map.of("field", "units", "n", 1, "others", true));
        body.put("query", query);
        long report = publishedReport(body);
        JsonNode result = body(post(admin, "/api/reports/" + report + "/run", Map.of()), 200);
        assertThat(plain(result)).containsExactly(row("big", "190", "0.6738"), row("Others", "92", null));

        query.put("calculatedFields", List.of(calc("band", "IF([units] >= 30, 'big')) ")));
        assertThat(body(put(admin, "/api/reports/" + report, body), 400).get("errors").get(0).get("code")
                .asString()).isEqualTo("SYNTAX_ERROR");
        assertThat(new BigDecimal("190").divide(new BigDecimal("282"), 4, java.math.RoundingMode.HALF_UP))
                .isCloseTo(new BigDecimal("0.6738"), within(new BigDecimal("0.0001")));
    }
}
