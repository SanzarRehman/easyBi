package com.easybi.query;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.SemanticTestSupport;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

/**
 * Previous-period, last-year and moving-average values under a filter on their own date, against real PostgreSQL:
 * the earlier periods they compare with are read although the filter leaves them out, the result keeps only the
 * filtered periods, and row policies still hold. Fixture {@code analytics.kpi_fact} (see AnalyticQueryIT): A
 * 2023-01 10, 2023-02 20, 2024-01 40, 2024-03 60; B 2023-01 5, 2024-01 15, 2024-02 25; C 2024-02 100; none 2024-03 7.
 */
class LookBackQueryIT extends SemanticTestSupport {

    private static final Map<String, Object> UNITS = Map.of("field", "units");
    private static final Map<String, Object> FROM_FEBRUARY_2023 = Map.of("field", "day", "operator", "BETWEEN",
            "values", List.of("2023-02-01", "2024-12-31"));

    private long dataset() {
        Map<String, Object> body = new HashMap<>(Map.of("workspaceId", workspace, "name", unique("Kpi"), "tables",
                List.of(Map.of("alias", "fact", "tableId", tableId("analytics", "kpi_fact")))));
        long id = createDataset(admin, body);
        assertThat(post(admin, "/api/datasets/" + id + "/publish", Map.of())).hasStatus(204);
        return id;
    }

    private static Map<String, Object> query(long dataset, List<?> dimensions, Map<String, Object> filter) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("datasetId", dataset);
        q.put("dimensions", dimensions);
        q.put("measures", List.of(UNITS, units("PREVIOUS_PERIOD_VALUE"), units("LAST_YEAR_VALUE"),
                Map.of("field", "units", "modifier", Map.of("type", "MOVING_AVERAGE", "periods", 2))));
        q.put("filters", List.of(filter));
        return q;
    }

    private static Map<String, Object> units(String modifier) {
        return Map.of("field", "units", "modifier", Map.of("type", modifier));
    }

    private static List<List<String>> plain(JsonNode result) {
        List<List<String>> out = new ArrayList<>();
        result.get("rows").forEach(row -> {
            List<String> cells = new ArrayList<>();
            row.forEach(cell -> cells.add(cell.isNull() ? null : cell.isNumber()
                    ? cell.decimalValue().setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
                    : cell.asString()));
            out.add(cells);
        });
        return out;
    }

    private static List<String> row(String... cells) {
        return Arrays.asList(cells);
    }

    @Test
    void theFirstFilteredPeriodComparesWithThePeriodBeforeTheFilter() {
        long ds = dataset();
        JsonNode result = query(admin, query(ds, List.of(Map.of("field", "segment"),
                Map.of("field", "day", "timeGrain", "MONTH")), FROM_FEBRUARY_2023));
        assertThat(plain(result)).as("units, previous month, same month last year, 2-period moving average")
                .containsExactly(
                        row("A", "2023-02-01", "20", "10", null, "15"),
                        row("A", "2024-01-01", "40", null, "10", "30"),
                        row("A", "2024-03-01", "60", null, null, "50"),
                        row("B", "2024-01-01", "15", null, "5", "10"),
                        row("B", "2024-02-01", "25", "15", null, "20"),
                        row("C", "2024-02-01", "100", null, null, "100"),
                        row(null, "2024-03-01", "7", null, null, "7"));

        JsonNode yearly = query(admin, query(ds, List.of(Map.of("field", "day", "timeGrain", "YEAR")),
                Map.of("field", "day", "operator", "GTE", "values", List.of("2024-01-01"))));
        assertThat(plain(yearly)).as("the only year shown still has last year's value")
                .containsExactly(row("2024-01-01", "247", "35", "35", "141"));
    }

    @Test
    void rowPoliciesStillHoldForTheEarlierPeriods() {
        long attribute = attribute("segment");
        rowPolicy("analytics", "kpi_fact", "segment", attribute);
        String name = unique("seg");
        long userId = createUser(admin, name, "ANALYST");
        put(admin, "/api/workspaces/" + workspace + "/members/" + userId, Map.of("role", "VIEWER"));
        setValues(userId, attribute, List.of("A"));
        MockHttpSession analyst = login(name, TEST_PASSWORD);
        long ds = dataset();

        JsonNode monthly = query(analyst, query(ds, List.of(Map.of("field", "day", "timeGrain", "MONTH")),
                FROM_FEBRUARY_2023));
        assertThat(plain(monthly)).as("only segment A, before and inside the filter").containsExactly(
                row("2023-02-01", "20", "10", null, "15"),
                row("2024-01-01", "40", null, "10", "30"),
                row("2024-03-01", "60", null, null, "50"));
        assertThat(monthly.get("appliedSecurity").get("rowFilters")).hasSize(1);
    }
}
