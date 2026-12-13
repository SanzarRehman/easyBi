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

/**
 * Drill-through: a report marked as a target (visual option {@code drillThrough}) is offered from points of other
 * reports of the workspace whose dataset has its fields, but only to callers who may open it and use those fields.
 */
class DrillThroughIT extends SemanticTestSupport {

    private long orders;
    private long withCustomer;
    private long source;

    private void datasets() {
        orders = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Orders"),
                "tables", List.of(Map.of("tableId", tableId("sales", "sales_order")))));
        withCustomer = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Customers"),
                "tables", List.of(Map.of("alias", "orders", "tableId", tableId("sales", "sales_order")),
                        Map.of("alias", "customer", "tableId", tableId("sales", "customer"),
                                "parentAlias", "orders")),
                "fields", List.of(Map.of("name", "status", "tableAlias", "orders", "column", "status"),
                        Map.of("name", "total_amount", "tableAlias", "orders", "column", "total_amount"),
                        Map.of("name", "region", "tableAlias", "customer", "column", "region"))));
        source = publishedReport(report(workspace, orders, unique("Revenue"), "BAR"));
    }

    /** A table report marked as a drill-through target on {@code fields}. */
    private Map<String, Object> target(long dataset, String name, List<String> fields) {
        Map<String, Object> body = report(workspace, dataset, name, "TABLE");
        body.put("visual", Map.of("type", "TABLE", "options", Map.of("drillThrough", Map.of("fields", fields,
                "keepAllFilters", false))));
        body.put("query", Map.of("dimensions", List.of(Map.of("field", "status")),
                "measures", List.of(Map.of("field", "total_amount", "aggregation", "SUM"))));
        return body;
    }

    private static List<String> names(JsonNode targets) {
        List<String> names = new ArrayList<>();
        targets.forEach(t -> names.add(t.get("name").asString()));
        return names;
    }

    private String targets(long reportId) {
        return "/api/reports/" + reportId + "/drillthrough-targets";
    }

    @Test
    void targetsAreListedOnlyWhenTheCallerMayOpenThemAndTheFieldsMatch() {
        datasets();
        long byStatus = publishedReport(target(orders, "Orders by status", List.of("status")));
        publishedReport(target(withCustomer, "Customers by region", List.of("region")));
        long sameFields = publishedReport(target(withCustomer, "Status on customers", List.of("status")));
        long draft = id(post(admin, "/api/reports", target(orders, "Draft target", List.of("status"))), 201);
        long byCustomer = publishedReport(target(orders, "By customer", List.of("customer_id")));
        publishedReport(report(workspace, orders, unique("Not a target"), "BAR"));
        long elsewhere = id(post(admin, "/api/workspaces", Map.of("name", unique("other"))), 201);
        long otherDataset = createDataset(admin, Map.of("workspaceId", elsewhere, "name", unique("Orders"),
                "tables", List.of(Map.of("tableId", tableId("sales", "sales_order")))));
        Map<String, Object> foreign = report(elsewhere, otherDataset, "Foreign target", "TABLE");
        foreign.put("visual", Map.of("type", "TABLE", "options", Map.of("drillThrough",
                Map.of("fields", List.of("status")))));
        publishedReport(foreign);

        JsonNode forAdmin = body(get(admin, targets(source)), 200);
        assertThat(names(forAdmin)).as("other workspaces, non-targets and mismatched fields are left out")
                .containsExactlyInAnyOrder("Orders by status", "Status on customers", "Draft target", "By customer");
        JsonNode first = null;
        for (JsonNode t : forAdmin) {
            first = t.get("reportId").asLong() == byStatus ? t : first;
        }
        assertThat(first.get("fields").toString()).isEqualTo("[\"status\"]");
        assertThat(first.get("keepAllFilters").asBoolean()).isFalse();
        assertThat(first.get("visualType").asString()).isEqualTo("TABLE");

        columnPolicy("sales", "sales_order", "customer_id", "HIDE");
        MockHttpSession viewer = member("VIEWER", "ANALYST");
        assertThat(names(body(get(viewer, targets(source)), 200))).as("viewers: published only, usable fields only")
                .containsExactlyInAnyOrder("Orders by status", "Status on customers");
        assertThat(names(body(get(admin, targets(byStatus)), 200))).as("never the report itself")
                .doesNotContain("Orders by status");
        assertThat(sameFields).isPositive();
        assertThat(draft).isPositive();
        assertThat(byCustomer).isPositive();

        MockHttpSession outsider = member(null, "ANALYST");
        long outsiderId = userId(outsider);
        assertThat(get(outsider, targets(source))).as("the source must be open to the caller").hasStatus(404);
        assertThat(put(admin, "/api/shares/reports/" + source + "/users/" + outsiderId, Map.of("level", "VIEW")))
                .hasStatus(204);
        assertThat(body(get(outsider, targets(source)), 200)).as("a share of the source alone opens no target")
                .isEmpty();
        assertThat(put(admin, "/api/shares/reports/" + byStatus + "/users/" + outsiderId, Map.of("level", "VIEW")))
                .hasStatus(204);
        assertThat(names(body(get(outsider, targets(source)), 200))).containsExactly("Orders by status");
        JsonNode opened = body(post(outsider, "/api/reports/" + byStatus + "/run", Map.of("filters",
                List.of(Map.of("field", "status", "operator", "EQ", "values", List.of("OPEN"))))), 200);
        assertThat(rows(opened)).as("the clicked value is an ordinary filter").extracting(List::getFirst)
                .containsOnly("OPEN");
    }

    @Test
    void aDashboardShareReachesTargetsOnlyThroughReportsTheCallerMayOpen() {
        datasets();
        long byStatus = publishedReport(target(orders, "Orders by status", List.of("status")));
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Board"));
        body.put("layout", Map.of("pages", List.of(Map.of("id", "p1", "name", "One", "tiles", List.of()),
                Map.of("id", "p2", "name", "Two", "tiles", List.of(Map.of("id", "a", "type", "REPORT",
                        "reportId", source, "x", 0, "y", 0, "w", 6, "h", 4))))));
        body.put("filters", List.of());
        long dashboard = id(post(admin, "/api/dashboards", body), 201);
        assertThat(post(admin, "/api/dashboards/" + dashboard + "/publish", Map.of())).hasStatus(204);

        MockHttpSession outsider = member(null, "ANALYST");
        long outsiderId = userId(outsider);
        assertThat(put(admin, "/api/shares/dashboards/" + dashboard + "/users/" + outsiderId,
                Map.of("level", "VIEW"))).hasStatus(204);
        String onBoard = targets(source) + "?dashboardId=" + dashboard;
        assertThat(get(outsider, targets(source))).as("not open on its own").hasStatus(404);
        assertThat(body(get(outsider, onBoard), 200)).as("the target is not shared with them").isEmpty();
        assertThat(put(admin, "/api/shares/reports/" + byStatus + "/users/" + outsiderId, Map.of("level", "VIEW")))
                .hasStatus(204);
        assertThat(names(body(get(outsider, onBoard), 200))).containsExactly("Orders by status");
        assertThat(get(outsider, targets(byStatus) + "?dashboardId=" + dashboard)).as("not a tile of the board")
                .hasStatus(404);
    }

    @Test
    void drillThroughSettingsAreCheckedOnSave() {
        datasets();
        assertThat(detail(post(admin, "/api/reports", target(orders, unique("Bad"), List.of("region"))), 400))
                .contains("'region' is not a field");
        assertThat(detail(post(admin, "/api/reports", target(orders, unique("Bad"), List.of())), 400))
                .contains("1 to 10 fields");
    }
}
