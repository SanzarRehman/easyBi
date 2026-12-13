package com.easybi.query;

import com.easybi.SemanticTestSupport;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Matrix subtotals and grand totals against real PostgreSQL: non-additive measures (an average, a distinct count, a
 * percent of total) must equal SQL run directly on the source at each level, never sums of the rows, and totals obey
 * row policies, filters and drills like the rows. Fixture {@code analytics.kpi_fact} (see AnalyticQueryIT).
 */
class MatrixTotalsIT extends SemanticTestSupport {

    private static final Map<String, Object> SEGMENT = Map.of("field", "segment");
    private static final Map<String, Object> YEAR = Map.of("field", "day", "timeGrain", "YEAR");
    private static final List<Map<String, Object>> MEASURES = List.of(
            Map.of("field", "units", "aggregation", "AVG"),
            Map.of("field", "segment", "aggregation", "COUNT_DISTINCT"));
    /** The groupings of a matrix with rows segment and columns year (the web app's matrixGroupings). */
    private static final List<List<String>> GROUPINGS = List.of(List.of(), List.of("day__year"), List.of("segment"));

    private JdbcClient source;
    private long dataset;

    @BeforeEach
    void datasetAndSource() {
        source = JdbcClient.create(new DriverManagerDataSource(sourceFixture.jdbcUrl(), sourceFixture.username(),
                sourceFixture.password()));
        dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Kpi"), "tables",
                List.of(Map.of("alias", "fact", "tableId", tableId("analytics", "kpi_fact")))));
        assertThat(post(admin, "/api/datasets/" + dataset + "/publish", Map.of())).hasStatus(204);
    }

    private Map<String, Object> matrixQuery(List<?> measures, List<List<String>> groupings) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("datasetId", dataset);
        q.put("dimensions", List.of(SEGMENT, YEAR));
        q.put("measures", measures);
        if (groupings != null) {
            q.put("totals", Map.of("groupings", groupings));
        }
        return q;
    }

    /** A number cell as a plain decimal with 4 places (null stays null). */
    private static String num(JsonNode cell) {
        return cell == null || cell.isNull() ? null
                : cell.decimalValue().setScale(4, RoundingMode.HALF_UP).toPlainString();
    }

    private static String num(Object value) {
        return value == null ? null
                : new BigDecimal(value.toString()).setScale(4, RoundingMode.HALF_UP).toPlainString();
    }

    /** The rows of one grouping as "key|avg|count", keys from the grouped columns. */
    private static List<String> totalsOf(JsonNode result, List<String> groupedBy) {
        for (JsonNode t : result.get("totals")) {
            List<String> names = new ArrayList<>();
            t.get("groupedBy").forEach(n -> names.add(n.asString()));
            if (names.equals(groupedBy)) {
                List<String> rows = new ArrayList<>();
                for (JsonNode row : t.get("rows")) {
                    String key = (row.get(0).isNull() ? "-" : row.get(0).asString()) + "/"
                            + (row.get(1).isNull() ? "-" : row.get(1).asString());
                    rows.add(key + "|" + num(row.get(2)) + "|" + num(row.get(3)));
                }
                return rows;
            }
        }
        throw new AssertionError("No totals by " + groupedBy + " in " + result.get("totals"));
    }

    /** The same levels computed directly on the source, as "key|avg|count". */
    private List<String> direct(String keys, String groupBy, String where) {
        String sql = "select " + keys + " as k, avg(units) as a, count(distinct segment) as c from analytics.kpi_fact "
                + where + (groupBy.isEmpty() ? "" : " group by " + groupBy + " order by " + groupBy
                + " nulls last");
        return source.sql(sql).query((rs, i) -> rs.getString("k") + "|" + num(rs.getBigDecimal("a")) + "|"
                + num(rs.getBigDecimal("c"))).list();
    }

    private List<String> expectedLevels(String where, List<String> actualGrand, List<String> actualYear,
                                        List<String> actualSegment) {
        assertThat(actualGrand).containsExactlyElementsOf(direct("'-/-'", "", where));
        assertThat(actualYear).containsExactlyElementsOf(
                direct("'-/' || to_char(date_trunc('year', day), 'YYYY-MM-DD')", "date_trunc('year', day)", where));
        assertThat(actualSegment).containsExactlyElementsOf(
                direct("coalesce(segment, '-') || '/-'", "segment", where));
        return actualGrand;
    }

    @Test
    void averagesAndDistinctCountsAtEveryLevelEqualSqlOnTheSource() {
        JsonNode result = query(admin, matrixQuery(MEASURES, GROUPINGS));
        assertThat(result.get("totals")).hasSize(3);
        List<String> grand = totalsOf(result, List.of());
        expectedLevels("", grand, totalsOf(result, List.of("day__year")), totalsOf(result, List.of("segment")));
        assertThat(grand).containsExactly("-/-|28.2000|3.0000");
        int rowsSum = 0;
        for (JsonNode row : result.get("rows")) {
            rowsSum += row.get(3).asInt();
        }
        assertThat(rowsSum).as("summing the rows' distinct counts would be wrong").isEqualTo(5);
        assertThat(totalsOf(result, List.of("day__year"))).containsExactly("-/2023-01-01|11.6667|2.0000",
                "-/2024-01-01|35.2857|3.0000");
        assertThat(result.get("warnings")).isEmpty();
    }

    @Test
    void percentOfTotalAndRanksAtCoarserLevels() {
        List<Map<String, Object>> measures = List.of(Map.of("field", "units", "aggregation", "SUM"),
                Map.of("field", "units", "aggregation", "SUM", "modifier", Map.of("type", "PERCENT_OF_TOTAL")),
                Map.of("field", "units", "aggregation", "SUM", "modifier", Map.of("type", "RANK")));
        JsonNode result = query(admin, matrixQuery(measures, List.of(List.of(), List.of("segment"))));
        JsonNode grand = result.get("totals").get(0).get("rows").get(0);
        assertThat(num(grand.get(2))).isEqualTo("282.0000");
        assertThat(num(grand.get(3))).as("the grand total is the whole").isEqualTo("1.0000");
        assertThat(grand.get(4).isNull()).as("a rank has no total").isTrue();
        JsonNode bySegment = result.get("totals").get(1).get("rows");
        assertThat(bySegment.get(0).get(0).asString()).isEqualTo("A");
        assertThat(num(bySegment.get(0).get(3))).isEqualTo(num(new BigDecimal("130").divide(new BigDecimal("282"),
                10, RoundingMode.HALF_UP)));
    }

    @Test
    void totalsOfASavedMatrixHonourRowPoliciesAndFilters() {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Matrix"));
        body.put("datasetId", dataset);
        body.put("visual", Map.of("type", "MATRIX", "options", Map.of("v", 1)));
        // Saved without totals (as the AI saves it): the server adds the matrix defaults.
        body.put("query", Map.of("dimensions", List.of(SEGMENT, YEAR), "measures", MEASURES));
        long report = publishedReport(body);

        long attribute = attribute("segment");
        rowPolicy("analytics", "kpi_fact", "segment", attribute);
        String name = unique("seg");
        long userId = createUser(admin, name, "ANALYST");
        put(admin, "/api/workspaces/" + workspace + "/members/" + userId, Map.of("role", "VIEWER"));
        setValues(userId, attribute, List.of("A", "B"));
        MockHttpSession analyst = login(name, TEST_PASSWORD);

        JsonNode result = body(post(analyst, "/api/reports/" + report + "/run", Map.of()), 200);
        assertThat(result.get("totals")).hasSize(3);
        List<String> grand = totalsOf(result, List.of());
        expectedLevels("where segment in ('A', 'B')", grand, totalsOf(result, List.of("day__year")),
                totalsOf(result, List.of("segment")));
        assertThat(grand).containsExactly("-/-|21.8750|2.0000");
        assertThat(totalsOf(result, List.of("segment"))).extracting(r -> r.substring(0, 1)).containsExactly("A", "B");

        JsonNode filtered = body(post(analyst, "/api/reports/" + report + "/run", Map.of("filters", List.of(
                Map.of("field", "day", "operator", "GTE", "values", List.of("2024-01-01"))))), 200);
        expectedLevels("where segment in ('A', 'B') and day >= date '2024-01-01'", totalsOf(filtered, List.of()),
                totalsOf(filtered, List.of("day__year")), totalsOf(filtered, List.of("segment")));

        JsonNode drilled = body(post(analyst, "/api/reports/" + report + "/run", Map.of("drill",
                Map.of("field", "day", "timeGrain", "QUARTER"))), 200);
        List<String> groupedBy = new ArrayList<>();
        drilled.get("totals").forEach(t -> groupedBy.add(t.get("groupedBy").toString()));
        assertThat(groupedBy).containsExactly("[]", "[\"day__quarter\"]", "[\"segment\"]");
        assertThat(totalsOf(drilled, List.of())).isEqualTo(grand);

        JsonNode nobody = body(post(sessionWithout(attribute), "/api/reports/" + report + "/run", Map.of()), 200);
        assertThat(nobody.get("rows")).isEmpty();
        assertThat(nobody.get("totals")).allSatisfy(t -> assertThat(t.get("rows")).isEmpty());
    }

    private MockHttpSession sessionWithout(long attribute) {
        String name = unique("none");
        long userId = createUser(admin, name, "ANALYST");
        put(admin, "/api/workspaces/" + workspace + "/members/" + userId, Map.of("role", "VIEWER"));
        setValues(userId, attribute, List.of());
        return login(name, TEST_PASSWORD);
    }

    @Test
    void tableTotalsWarnWhenHavingCutsTheRowsAndBadGroupingsAreRejected() {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("datasetId", dataset);
        q.put("dimensions", List.of(SEGMENT));
        q.put("measures", List.of(Map.of("field", "units", "aggregation", "AVG")));
        q.put("having", List.of(Map.of("field", "units__avg", "operator", "GT", "values", List.of(20))));
        q.put("totals", Map.of("groupings", List.of(List.of())));
        JsonNode result = query(admin, q);
        assertThat(result.get("rows")).hasSize(2);
        assertThat(num(result.get("totals").get(0).get("rows").get(0).get(1))).isEqualTo("28.2000");
        assertThat(result.get("warnings").toString()).contains("Totals include every group");

        JsonNode problem = body(post(admin, "/api/query", matrixQuery(MEASURES, List.of(List.of("units")))), 400);
        assertThat(problem.get("errors").get(0).get("code").asString()).isEqualTo("NOT_A_DIMENSION");
        assertThat(problem.get("errors").get(0).get("path").asString()).isEqualTo("totals.groupings[0]");

        Map<String, Object> report = new HashMap<>();
        report.put("workspaceId", workspace);
        report.put("name", unique("Bad totals"));
        report.put("datasetId", dataset);
        report.put("visual", Map.of("type", "TABLE", "options", Map.of("v", 1)));
        report.put("query", Map.of("dimensions", List.of(SEGMENT), "measures", MEASURES,
                "totals", Map.of("groupings", List.of(List.of("nope")))));
        assertThat(post(admin, "/api/reports", report)).hasStatus(400);
    }
}
