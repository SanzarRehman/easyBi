package com.easybi.report;

import com.easybi.SemanticTestSupport;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Power BI-style interactions: drill on a date hierarchy, the rows behind a point, and dashboard cross-filters. */
class DrillAndDetailsIT extends SemanticTestSupport {

    private long ordersOnly() {
        return createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Orders"),
                "tables", List.of(Map.of("tableId", tableId("sales", "sales_order")))));
    }

    private static Map<String, Object> filter(String field, String operator, Object... values) {
        return Map.of("field", field, "operator", operator, "values", List.of(values));
    }

    private static List<String> firstColumn(JsonNode result) {
        List<String> values = new ArrayList<>();
        rows(result).forEach(r -> values.add(r.getFirst()));
        return values;
    }

    @Test
    void aReportDrillsIntoAPeriodAtTheNextGrain() {
        long ds = ordersOnly();
        long report = id(post(admin, "/api/reports", monthlyOrders(ds, unique("Monthly"))), 201);
        String run = "/api/reports/" + report + "/run";
        assertThat(firstColumn(body(post(admin, run, Map.of()), 200)))
                .containsExactly("2024-01-01", "2024-02-01", "2024-05-01", "2024-11-01");

        JsonNode days = body(post(admin, run, Map.of("drill", Map.of("field", "order_date", "timeGrain", "DAY"),
                "filters", List.of(filter("order_date", "GTE", "2024-01-01"),
                        filter("order_date", "LT", "2024-02-01")))), 200);
        assertThat(firstColumn(days)).containsExactly("2024-01-15", "2024-01-20");
        assertThat(days.get("columns").get(0).get("name").asString()).isEqualTo("order_date__day");
        assertThat(days.get("columns").get(0).get("timeGrain").asString()).isEqualTo("DAY");

        JsonNode years = body(post(admin, run, Map.of("drill", Map.of("field", "order_date", "timeGrain", "YEAR"))),
                200);
        assertThat(firstColumn(years)).containsExactly("2024-01-01");

        assertThat(detail(post(admin, run, Map.of("drill", Map.of("field", "status", "timeGrain", "DAY"))), 400))
                .contains("not a date dimension");
        assertThat(detail(post(admin, run, Map.of("drill", Map.of("field", "order_date"))), 400))
                .contains("needs a field and a time grain");
    }

    @Test
    void detailsListTheRowsBehindAPointWithTheCallersSecurity() {
        long ds = ordersOnly();
        long report = id(post(admin, "/api/reports", report(workspace, ds, unique("Revenue"), "BAR")), 201);
        String details = "/api/reports/" + report + "/details";

        JsonNode completed = body(post(admin, details, Map.of("filters", List.of(filter("status", "IN", "COMPLETED"),
                filter("no_such_field", "EQ", "x")))), 200);
        List<String> names = new ArrayList<>();
        completed.get("columns").forEach(c -> names.add(c.get("name").asString()));
        assertThat(names).containsExactly("id", "customer_id", "order_date", "total_amount", "status");
        assertThat(firstColumn(completed)).as("the report's own 2024 filter applies too")
                .containsExactlyInAnyOrder("10", "11", "13");
        assertThat(completed.get("truncated").asBoolean()).isFalse();

        JsonNode limited = body(post(admin, details, Map.of("limit", 2)), 200);
        assertThat(limited.get("rows")).hasSize(2);
        assertThat(limited.get("truncated").asBoolean()).isTrue();
        assertThat(body(post(admin, details, Map.of("limit", 100_000)), 200).get("rows")).as("capped at 500")
                .hasSize(5);

        columnPolicy("sales", "sales_order", "status", "MASK_LAST4");
        columnPolicy("sales", "sales_order", "total_amount", "HIDE");
        MockHttpSession viewer = member("VIEWER", "ANALYST");
        assertThat(post(viewer, details, Map.of())).as("viewers only see published reports").hasStatus(404);
        assertThat(post(admin, "/api/reports/" + report + "/publish", Map.of())).hasStatus(204);
        JsonNode secured = body(post(viewer, details, Map.of("filters", List.of(filter("id", "EQ", 13)))), 200);
        List<String> visible = new ArrayList<>();
        secured.get("columns").forEach(c -> visible.add(c.get("name").asString()));
        assertThat(visible).as("hidden fields are left out").containsExactly("id", "customer_id", "order_date",
                "status");
        assertThat(secured.get("columns").get(3).get("masked").asBoolean()).isTrue();
        assertThat(rows(secured)).containsExactly(List.of("13", "2", "2024-05-10", "•••••ETED"));
    }

    @Test
    void aFilterOnAFieldHiddenFromTheCallerIsSkippedNotRefused() {
        long ds = ordersOnly();
        Map<String, Object> body = report(workspace, ds, unique("Orders"), "BAR");
        body.put("query", Map.of("dimensions", List.of(Map.of("field", "status")),
                "measures", List.of(Map.of("aggregation", "COUNT"))));
        long report = id(post(admin, "/api/reports", body), 201);
        assertThat(post(admin, "/api/reports/" + report + "/publish", Map.of())).hasStatus(204);
        String run = "/api/reports/" + report + "/run";
        Map<String, Object> byCustomer = Map.of("filters", List.of(filter("customer_id", "EQ", 2)));
        int filtered = rows(body(post(admin, run, byCustomer), 200)).size();

        columnPolicy("sales", "sales_order", "customer_id", "HIDE");
        MockHttpSession viewer = member("VIEWER", "ANALYST");
        JsonNode skipped = body(post(viewer, run, byCustomer), 200);
        assertThat(skipped.get("warnings").toString()).contains("'customer_id' was not applied: you cannot use");
        assertThat(rows(skipped).size()).as("the hidden field does not narrow the result")
                .isEqualTo(rows(body(post(viewer, run, Map.of()), 200)).size()).isGreaterThanOrEqualTo(filtered);
    }

    @Test
    void dashboardSelectionsFilterOtherTilesAndDrillsChangeOneTile() {
        long ds = ordersOnly();
        long byStatus = id(post(admin, "/api/reports", report(workspace, ds, unique("Revenue"), "BAR")), 201);
        long monthly = id(post(admin, "/api/reports", monthlyOrders(ds, unique("Monthly"))), 201);
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Board"));
        body.put("layout", Map.of("tiles", List.of(
                Map.of("id", "a", "type", "REPORT", "reportId", byStatus, "x", 0, "y", 0, "w", 6, "h", 4),
                Map.of("id", "b", "type", "REPORT", "reportId", monthly, "x", 6, "y", 0, "w", 6, "h", 4))));
        body.put("filters", List.of());
        long id = id(post(admin, "/api/dashboards", body), 201);
        String run = "/api/dashboards/" + id + "/run";

        Map<String, Object> completed = Map.of("sourceTileId", "a", "filters",
                List.of(filter("status", "IN", "COMPLETED"), filter("absent_field", "EQ", "x")));
        JsonNode selected = body(post(admin, run, Map.of("crossFilters", List.of(completed))), 200);
        assertThat(rows(selected.get("tiles").get(0).get("result"))).as("the source tile is not filtered")
                .hasSize(3);
        assertThat(firstColumn(selected.get("tiles").get(1).get("result"))).as("the other tile is")
                .containsExactly("2024-01-01", "2024-05-01");
        assertThat(selected.get("tiles").get(1).get("result").get("warnings")).as("missing fields skipped silently")
                .isEmpty();

        Map<String, Object> drill = Map.of("tileId", "b", "field", "order_date", "timeGrain", "DAY", "filters",
                List.of(filter("order_date", "GTE", "2024-01-01"), filter("order_date", "LT", "2024-02-01")));
        JsonNode drilled = body(post(admin, run, Map.of("crossFilters", List.of(completed), "drills",
                List.of(drill, Map.of("tileId", "a", "field", "status", "timeGrain", "DAY")))), 200);
        assertThat(firstColumn(drilled.get("tiles").get(1).get("result"))).containsExactly("2024-01-15",
                "2024-01-20");
        assertThat(drilled.get("tiles").get(0).get("errorStatus").asInt()).as("a tile that cannot drill fails alone")
                .isEqualTo(400);

        assertThat(detail(post(admin, run, Map.of("crossFilters", List.of(Map.of("sourceTileId", "a",
                "filters", List.of())))), 400)).contains("source tile");
        assertThat(detail(post(admin, run, Map.of("crossFilters", List.of(Map.of("sourceTileId", "a",
                "filters", List.of(filter("Bad Field", "EQ", "x")))))), 400)).contains("valid field name");
        assertThat(detail(post(admin, run, Map.of("drills", List.of(Map.of("tileId", "b")))), 400))
                .contains("needs a tile, a field and a time grain");
    }
}
