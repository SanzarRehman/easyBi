package com.easybi.dashboard;

import com.easybi.SemanticTestSupport;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Dashboards: layout validation, filters across tiles, the batch run, versions and permissions. */
class DashboardIT extends SemanticTestSupport {

    private long ordersReport;
    private long productReport;
    private long ordersDataset;
    private long productDataset;

    private void reports() {
        ordersDataset = createDataset(admin, ordersDataset("LEFT"));
        ordersReport = id(post(admin, "/api/reports", report(workspace, ordersDataset, unique("Orders"), "BAR")), 201);
        productDataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Products"),
                "tables", List.of(Map.of("tableId", tableId("inventory", "product")))));
        Map<String, Object> products = new HashMap<>(report(workspace, productDataset, unique("Products"), "KPI"));
        products.put("query", Map.of("measures", List.of(Map.of("aggregation", "COUNT"))));
        productReport = id(post(admin, "/api/reports", products), 201);
    }

    private Map<String, Object> dashboard(String name, List<Map<String, Object>> filters) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", name);
        body.put("layout", Map.of("tiles", List.of(
                tile("a", ordersReport, 0, 0, 8, 4),
                tile("b", productReport, 8, 0, 4, 4),
                Map.of("id", "note", "type", "TEXT", "markdown", "**Hello**", "x", 0, "y", 4, "w", 12, "h", 1))));
        body.put("filters", filters);
        return body;
    }

    private static Map<String, Object> tile(String id, long reportId, int x, int y, int w, int h) {
        return Map.of("id", id, "type", "REPORT", "reportId", reportId, "x", x, "y", y, "w", w, "h", h,
                "titleOverride", "Tile " + id);
    }

    private static Map<String, Object> statusFilter(Object... values) {
        return Map.of("id", "f1", "label", "Status", "field", "status", "operator", "IN", "values", List.of(values));
    }

    @Test
    void theBatchRunLoadsEveryTileWithDashboardFilters() {
        reports();
        long id = id(post(admin, "/api/dashboards", dashboard(unique("Sales"), List.of(statusFilter("OPEN")))), 201);

        JsonNode detail = body(get(admin, "/api/dashboards/" + id), 200);
        assertThat(detail.get("version").get("layout").get("pages").get(0).get("tiles")).hasSize(3);
        assertThat(detail.get("version").get("filters").get(0).get("field").asString()).isEqualTo("status");
        assertThat(detail.get("reports")).hasSize(2);
        assertThat(detail.get("reports").get(0).get("visual").get("type").asString()).isEqualTo("BAR");
        assertThat(detail.get("reports").get(0).get("available").asBoolean()).isTrue();

        JsonNode run = body(post(admin, "/api/dashboards/" + id + "/run", Map.of()), 200);
        assertThat(run.get("tiles")).hasSize(2);
        JsonNode orders = run.get("tiles").get(0);
        assertThat(orders.get("tileId").asString()).isEqualTo("a");
        assertThat(rows(orders.get("result"))).as("dashboard filter applied").containsExactly(List.of("OPEN", "30.0"));
        JsonNode products = run.get("tiles").get(1);
        assertThat(rows(products.get("result"))).as("no status field: filter skipped silently")
                .containsExactly(List.of("3"));
        assertThat(products.get("result").get("warnings")).isEmpty();

        JsonNode chosen = body(post(admin, "/api/dashboards/" + id + "/run", Map.of("filters", List.of(
                statusFilter("COMPLETED", "CANCELLED")))), 200);
        assertThat(rows(chosen.get("tiles").get(0).get("result"))).containsExactly(List.of("CANCELLED", "50.0"),
                List.of("COMPLETED", "70.0"));
        JsonNode cleared = body(post(admin, "/api/dashboards/" + id + "/run", Map.of("filters", List.of(
                statusFilter()))), 200);
        assertThat(rows(cleared.get("tiles").get(0).get("result"))).as("no selection: not applied").hasSize(3);
        Map<String, Object> elsewhere = new HashMap<>(statusFilter("OPEN"));
        elsewhere.put("appliesTo", List.of(productDataset));
        JsonNode scoped = body(post(admin, "/api/dashboards/" + id + "/run", Map.of("filters", List.of(elsewhere))),
                200);
        assertThat(rows(scoped.get("tiles").get(0).get("result"))).as("filter scoped to another dataset").hasSize(3);

        assertThat(platform.sql("select count(*) from bi_query_history where dashboard_id = ?").param(id)
                .query(Long.class).single()).isEqualTo(8L);
        assertThat(platform.sql("select count(*) from audit_event where action = 'DASHBOARD_RUN' and object_id = ?")
                .param(String.valueOf(id)).query(Long.class).single()).isEqualTo(4L);
    }

    @Test
    void viewersSeePublishedDashboardsAndOnlyPublishedReports() {
        reports();
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        String name = unique("Board");
        long id = id(post(admin, "/api/dashboards", dashboard(name, List.of())), 201);
        assertThat(get(viewer, "/api/dashboards/" + id)).hasStatus(404);
        assertThat(post(viewer, "/api/dashboards/" + id + "/run", Map.of())).hasStatus(404);
        assertThat(post(admin, "/api/dashboards/" + id + "/publish", Map.of())).hasStatus(204);
        String values = "/api/datasets/" + ordersDataset + "/fields/status/values";
        assertThat(get(viewer, values)).as("draft dataset, no published report on it").hasStatus(404);
        post(admin, "/api/reports/" + ordersReport + "/publish", Map.of());
        assertThat(body(get(viewer, values), 200).get("values")).as("filter dropdowns of a published report")
                .hasSize(3);
        assertThat(post(viewer, "/api/query", Map.of("datasetId", ordersDataset, "measures",
                List.of(Map.of("aggregation", "COUNT"))))).as("but no ad-hoc queries on the draft").hasStatus(404);

        JsonNode detail = body(get(viewer, "/api/dashboards/" + id), 200);
        assertThat(detail.get("reports").get(1).get("available").asBoolean()).isFalse();
        assertThat(detail.get("reports").get(1).get("unavailableReason").asString()).contains("not available");
        JsonNode run = body(post(viewer, "/api/dashboards/" + id + "/run", Map.of()), 200);
        assertThat(run.get("tiles").get(0).get("result").get("rowCount").asInt()).isEqualTo(3);
        assertThat(run.get("tiles").get(1).get("errorStatus").asInt()).as("one tile failing spares the others")
                .isEqualTo(404);
        assertThat(body(get(viewer, "/api/dashboards?workspaceId=" + workspace), 200).toString()).contains(name);
        assertThat(get(member(null, "ANALYST"), "/api/dashboards/" + id)).hasStatus(404);
    }

    @Test
    void layoutsAreValidated() {
        reports();
        Map<String, Object> body = dashboard(unique("Bad"), List.of());
        body.put("layout", Map.of("tiles", List.of(tile("a", ordersReport, 6, 0, 7, 2))));
        assertThat(detail(post(admin, "/api/dashboards", body), 400)).contains("12-column grid");
        body.put("layout", Map.of("tiles", List.of(tile("a", ordersReport, 0, 0, 2, 2),
                tile("a", productReport, 2, 0, 2, 2))));
        assertThat(detail(post(admin, "/api/dashboards", body), 400)).contains("Two tiles");
        body.put("layout", Map.of("tiles", List.of(Map.of("id", "t", "type", "TEXT", "x", 0, "y", 0, "w", 1,
                "h", 1))));
        assertThat(detail(post(admin, "/api/dashboards", body), 400)).contains("needs markdown");

        long otherWorkspace = id(post(admin, "/api/workspaces", Map.of("name", unique("other"))), 201);
        body.put("workspaceId", otherWorkspace);
        body.put("layout", Map.of("tiles", List.of(tile("a", ordersReport, 0, 0, 2, 2))));
        assertThat(detail(post(admin, "/api/dashboards", body), 400)).contains("not a report of this workspace");

        body = dashboard(unique("Bad"), List.of(Map.of("field", "bad field", "operator", "EQ")));
        assertThat(detail(post(admin, "/api/dashboards", body), 400)).contains("valid field name");
        body = dashboard(unique("Bad"), List.of(Map.of("field", "status")));
        assertThat(detail(post(admin, "/api/dashboards", body), 400)).contains("operator");
    }

    @Test
    void versionsRestoreDuplicateAndDelete() {
        reports();
        MockHttpSession contributor = member("CONTRIBUTOR", "ANALYST");
        String name = unique("Ops");
        long id = id(post(contributor, "/api/dashboards", dashboard(name, List.of())), 201);
        Map<String, Object> changed = dashboard(name, List.of(statusFilter("OPEN")));
        changed.put("layout", Map.of("tiles", List.of(tile("a", ordersReport, 0, 0, 12, 6))));
        assertThat(body(put(contributor, "/api/dashboards/" + id, changed), 200).get("versionNo").asInt())
                .isEqualTo(2);

        JsonNode versions = body(get(contributor, "/api/dashboards/" + id + "/versions"), 200);
        assertThat(versions).hasSize(2);
        long v1 = versions.get(1).get("id").asLong();
        assertThat(body(post(contributor, "/api/dashboards/" + id + "/versions/" + v1 + "/restore", Map.of()), 200)
                .get("versionNo").asInt()).isEqualTo(3);
        assertThat(body(get(contributor, "/api/dashboards/" + id), 200).get("version").get("layout").get("pages")
                .get(0).get("tiles"))
                .hasSize(3);
        assertThat(post(contributor, "/api/dashboards/" + id + "/publish", Map.of())).hasStatus(403);

        long copy = id(post(contributor, "/api/dashboards/" + id + "/duplicate", Map.of()), 201);
        assertThat(body(get(contributor, "/api/dashboards/" + copy), 200).get("version").get("name").asString())
                .isEqualTo("Copy of " + name);

        assertThat(delete(admin, "/api/reports/" + ordersReport)).as("shown on dashboards").hasStatus(409);
        assertThat(delete(contributor, "/api/dashboards/" + copy)).hasStatus(403);
        assertThat(delete(admin, "/api/dashboards/" + copy)).hasStatus(204);
        assertThat(delete(admin, "/api/dashboards/" + id)).hasStatus(204);
        assertThat(delete(admin, "/api/reports/" + ordersReport)).hasStatus(204);
        assertThat(body(get(admin, "/api/dashboards?workspaceId=" + workspace), 200)).isEmpty();
    }
}
