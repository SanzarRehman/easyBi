package com.easybi.dashboard;

import com.easybi.SemanticTestSupport;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Dashboard pages (tabs): each page has its own tiles, a run loads one page, cross-filters stay on their page, and
 * layouts saved before pages existed still load and run as one page.
 */
class DashboardPagesIT extends SemanticTestSupport {

    private long byStatus;
    private long monthly;

    private void reports() {
        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Orders"),
                "tables", List.of(Map.of("tableId", tableId("sales", "sales_order")))));
        byStatus = id(post(admin, "/api/reports", report(workspace, dataset, unique("Revenue"), "BAR")), 201);
        monthly = id(post(admin, "/api/reports", monthlyOrders(dataset, unique("Monthly"))), 201);
    }

    private static Map<String, Object> tile(String id, long reportId) {
        return Map.of("id", id, "type", "REPORT", "reportId", reportId, "x", 0, "y", 0, "w", 6, "h", 4);
    }

    private static Map<String, Object> page(String id, String name, Object... tiles) {
        return Map.of("id", id, "name", name, "tiles", List.of(tiles));
    }

    private Map<String, Object> dashboard(Object layout) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Board"));
        body.put("layout", layout);
        body.put("filters", List.of(Map.of("id", "f1", "label", "Status", "field", "status", "operator", "IN",
                "values", List.of())));
        return body;
    }

    private static List<String> tileIds(JsonNode run) {
        List<String> ids = new ArrayList<>();
        run.get("tiles").forEach(t -> ids.add(t.get("tileId").asString()));
        return ids;
    }

    private static Map<String, Object> filter(String field, String operator, Object... values) {
        return Map.of("field", field, "operator", operator, "values", List.of(values));
    }

    @Test
    void aRunLoadsOnePageAndSelectionsStayOnTheirPage() {
        reports();
        Map<String, Object> text = Map.of("id", "note", "type", "TEXT", "markdown", "Notes", "x", 6, "y", 0, "w", 6,
                "h", 2);
        long id = id(post(admin, "/api/dashboards", dashboard(Map.of("pages", List.of(
                page("overview", " Overview ", tile("a", byStatus), text),
                page("trend", "Trend", tile("b", monthly), tile("c", byStatus)))))), 201);
        String run = "/api/dashboards/" + id + "/run";

        JsonNode detail = body(get(admin, "/api/dashboards/" + id), 200);
        JsonNode pages = detail.get("version").get("layout").get("pages");
        assertThat(pages).hasSize(2);
        assertThat(pages.get(0).get("name").asString()).isEqualTo("Overview");
        assertThat(pages.get(1).get("tiles")).hasSize(2);
        assertThat(detail.get("reports")).as("the reports of every page").hasSize(2);
        JsonNode listed = body(get(admin, "/api/dashboards?workspaceId=" + workspace), 200).get(0);
        assertThat(listed.get("tileCount").asInt()).as("tiles of all pages").isEqualTo(4);

        assertThat(tileIds(body(post(admin, run, Map.of()), 200))).as("the first page by default")
                .containsExactly("a");
        assertThat(tileIds(body(post(admin, run, Map.of("pageId", "trend")), 200))).containsExactly("b", "c");
        assertThat(detail(post(admin, run, Map.of("pageId", "nope")), 400)).contains("no page 'nope'");

        Map<String, Object> onOverview = Map.of("sourceTileId", "a", "filters", List.of(filter("status", "IN",
                "OPEN")));
        Map<String, Object> onTrend = Map.of("sourceTileId", "c", "filters", List.of(filter("status", "IN",
                "COMPLETED")));
        JsonNode trend = body(post(admin, run, Map.of("pageId", "trend", "crossFilters", List.of(onOverview))), 200);
        assertThat(rows(trend.get("tiles").get(0).get("result"))).as("a selection on another page does not apply")
                .hasSize(4);
        JsonNode selected = body(post(admin, run, Map.of("pageId", "trend", "crossFilters",
                List.of(onOverview, onTrend))), 200);
        assertThat(rows(selected.get("tiles").get(0).get("result"))).extracting(List::getFirst)
                .as("a selection on this page does").containsExactly("2024-01-01", "2024-05-01");
        JsonNode filtered = body(post(admin, run, Map.of("pageId", "trend", "filters", List.of(Map.of("id", "f1",
                "field", "status", "operator", "IN", "values", List.of("CANCELLED"))))), 200);
        assertThat(rows(filtered.get("tiles").get(1).get("result"))).as("dashboard filters apply on every page")
                .containsExactly(List.of("CANCELLED", "50.0"));

        assertThat(detail(delete(admin, "/api/reports/" + monthly), 409)).as("in use on the second page")
                .contains("shown on dashboards");
        long copy = id(post(admin, "/api/dashboards/" + id + "/duplicate", Map.of()), 201);
        assertThat(body(get(admin, "/api/dashboards/" + copy), 200).get("version").get("layout").get("pages"))
                .hasSize(2);
    }

    @Test
    void pagesAreChecked() {
        reports();
        assertThat(detail(post(admin, "/api/dashboards", dashboard(Map.of("pages", List.of(
                page("p1", "One", tile("a", byStatus)), page("p2", "Two", tile("a", monthly)))))), 400))
                .contains("Two tiles have the id 'a'");
        assertThat(detail(post(admin, "/api/dashboards", dashboard(Map.of("pages", List.of(
                page("p1", "One"), page("p1", "Two"))))), 400)).contains("Two pages have the id 'p1'");
        assertThat(detail(post(admin, "/api/dashboards", dashboard(Map.of("pages", List.of(
                page("p 1", "One"))))), 400)).contains("needs an id");
        assertThat(detail(post(admin, "/api/dashboards", dashboard(Map.of("pages", List.of(
                page("p1", ""))))), 400)).contains("needs a name");
        long empty = id(post(admin, "/api/dashboards", dashboard(Map.of("pages", List.of()))), 201);
        JsonNode pages = body(get(admin, "/api/dashboards/" + empty), 200).get("version").get("layout").get("pages");
        assertThat(pages).as("no pages: one empty page").hasSize(1);
        assertThat(pages.get(0).get("name").asString()).isEqualTo("Page 1");
    }

    @Test
    void oldSinglePageLayoutsStillLoadAndRun() {
        reports();
        long id = id(post(admin, "/api/dashboards", dashboard(Map.of("tiles", List.of(tile("a", byStatus))))), 201);
        JsonNode pages = body(get(admin, "/api/dashboards/" + id), 200).get("version").get("layout").get("pages");
        assertThat(pages).as("a request in the old shape is saved as one page").hasSize(1);
        assertThat(pages.get(0).get("id").asString()).isEqualTo("page-1");
        assertThat(pages.get(0).get("tiles").get(0).get("id").asString()).isEqualTo("a");

        // A version stored before pages existed: {"tiles": [...]} in the database.
        platform.sql("update bi_dashboard_version set layout = cast(? as jsonb) where dashboard_id = ?")
                .params("{\"tiles\": [{\"id\": \"old\", \"type\": \"REPORT\", \"reportId\": " + monthly
                        + ", \"x\": 0, \"y\": 0, \"w\": 12, \"h\": 4}]}", id).update();
        JsonNode legacy = body(get(admin, "/api/dashboards/" + id), 200);
        JsonNode legacyPages = legacy.get("version").get("layout").get("pages");
        assertThat(legacyPages).hasSize(1);
        assertThat(legacyPages.get(0).get("name").asString()).isEqualTo("Page 1");
        assertThat(legacyPages.get(0).get("tiles").get(0).get("id").asString()).isEqualTo("old");
        JsonNode run = body(post(admin, "/api/dashboards/" + id + "/run", Map.of()), 200);
        assertThat(tileIds(run)).containsExactly("old");
        assertThat(rows(run.get("tiles").get(0).get("result"))).hasSize(4);
        assertThat(body(post(admin, "/api/dashboards/" + id + "/run", Map.of("pageId", "page-1")), 200)
                .get("tiles")).hasSize(1);
        assertThat(body(get(admin, "/api/dashboards?workspaceId=" + workspace), 200).get(0).get("tileCount")
                .asInt()).isEqualTo(1);
        assertThat(detail(delete(admin, "/api/reports/" + monthly), 409)).contains("shown on dashboards");

        Map<String, Object> resave = dashboard(legacy.get("version").get("layout"));
        resave.put("name", legacy.get("version").get("name").asString());
        assertThat(put(admin, "/api/dashboards/" + id, resave)).hasStatus(200);
        String stored = platform.sql("select layout::text from bi_dashboard_version where dashboard_id = ? "
                + "order by version_no desc limit 1").param(id).query(String.class).single();
        assertThat(stored).as("saved again: in the new shape").contains("\"pages\"").doesNotStartWith("{\"tiles\"");
    }
}
