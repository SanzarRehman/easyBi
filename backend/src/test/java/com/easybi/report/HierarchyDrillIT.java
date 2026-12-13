package com.easybi.report;

import com.easybi.SemanticTestSupport;
import com.easybi.embed.PublicEmbedController;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hierarchies on datasets and drilling along them (Power BI style): the dataset keeps and checks them, a report run
 * swaps its dimension for another level with the values drilled into as filters, and row security keeps applying.
 */
class HierarchyDrillIT extends SemanticTestSupport {

    private static final Map<String, Object> GEO = Map.of("name", "Geo",
            "levels", List.of("region", "full_name", "status"));

    private static Map<String, Object> field(String name, String alias, String column, String role) {
        return Map.of("name", name, "tableAlias", alias, "column", column, "role", role);
    }

    /** Orders with their customer: region, customer name and status are dimensions; total_amount a measure. */
    private Map<String, Object> datasetBody(List<?> hierarchies) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Orders"));
        body.put("tables", List.of(Map.of("alias", "orders", "tableId", tableId("sales", "sales_order")),
                Map.of("alias", "customer", "tableId", tableId("sales", "customer"), "parentAlias", "orders",
                        "joinType", "INNER")));
        body.put("fields", List.of(field("status", "orders", "status", "DIMENSION"),
                field("order_date", "orders", "order_date", "DIMENSION"),
                Map.of("name", "total_amount", "tableAlias", "orders", "column", "total_amount", "role", "MEASURE",
                        "aggregation", "SUM"),
                field("region", "customer", "region", "DIMENSION"),
                field("full_name", "customer", "full_name", "DIMENSION")));
        if (hierarchies != null) {
            body.put("hierarchies", hierarchies);
        }
        return body;
    }

    /** Revenue by region over 2024 orders. */
    private long byRegion(long dataset) {
        Map<String, Object> body = report(workspace, dataset, unique("By region"), "BAR");
        body.put("query", Map.of("dimensions", List.of(Map.of("field", "region")),
                "measures", List.of(Map.of("field", "total_amount", "aggregation", "SUM")),
                "filters", List.of(Map.of("field", "order_date", "operator", "BETWEEN",
                        "values", List.of("2024-01-01", "2024-12-31")))));
        return publishedReport(body);
    }

    private static Map<String, Object> filter(String field, String operator, Object... values) {
        return Map.of("field", field, "operator", operator, "values", List.of(values));
    }

    private static Map<String, Object> drill(String level, Object... filters) {
        return Map.of("drill", Map.of("field", "region", "hierarchy", "Geo", "level", level),
                "filters", List.of(filters));
    }

    private static List<String> columnNames(JsonNode result) {
        List<String> names = new ArrayList<>();
        result.get("columns").forEach(c -> names.add(c.get("name").asString()));
        return names;
    }

    @Test
    void aDatasetKeepsChecksAndReturnsItsHierarchies() {
        long ds = createDataset(admin, datasetBody(List.of(GEO)));
        JsonNode detail = body(get(admin, "/api/datasets/" + ds), 200);
        assertThat(detail.get("hierarchies").get(0).get("name").asString()).isEqualTo("Geo");
        assertThat(detail.get("hierarchies").get(0).get("levels").toString())
                .isEqualTo("[\"region\",\"full_name\",\"status\"]");

        Map<String, Object> rename = datasetBody(null);
        assertThat(put(admin, "/api/datasets/" + ds, rename)).as("no hierarchies in the request keeps them")
                .hasStatus(204);
        assertThat(body(get(admin, "/api/datasets/" + ds), 200).get("hierarchies")).hasSize(1);

        Map<String, Object> fewer = datasetBody(null);
        fewer.put("fields", ((List<?>) fewer.get("fields")).subList(0, 4));
        assertThat(put(admin, "/api/datasets/" + ds, fewer)).as("a field a kept hierarchy uses is removed")
                .hasStatus(204);
        assertThat(body(get(admin, "/api/datasets/" + ds), 200).get("hierarchies")).as("dropped, not failed")
                .isEmpty();

        String measure = detail(post(admin, "/api/datasets", datasetBody(List.of(Map.of("name", "Bad",
                "levels", List.of("region", "total_amount"))))), 400);
        assertThat(measure).contains("is a measure");
        assertThat(detail(post(admin, "/api/datasets", datasetBody(List.of(Map.of("name", "Bad",
                "levels", List.of("region", "nope"))))), 400)).contains("not a field of this dataset");
        assertThat(detail(post(admin, "/api/datasets", datasetBody(List.of(Map.of("name", "Bad",
                "levels", List.of("region", "region"))))), 400)).contains("twice");
        assertThat(detail(post(admin, "/api/datasets", datasetBody(List.of(Map.of("name", "Bad",
                "levels", List.of("region"))))), 400)).contains("2 to 6 levels");

        JsonNode validated = body(post(admin, "/api/datasets/validate", datasetBody(List.of(GEO))), 200);
        assertThat(validated.get("hierarchies").get(0).get("name").asString()).isEqualTo("Geo");
    }

    @Test
    void aReportDrillsDownAndUpAHierarchyWithTheRowPolicyInForce() {
        long ds = createDataset(admin, datasetBody(List.of(GEO)));
        assertThat(post(admin, "/api/datasets/" + ds + "/publish", Map.of())).hasStatus(204);
        long report = byRegion(ds);
        String run = "/api/reports/" + report + "/run";
        assertThat(rows(body(post(admin, run, Map.of()), 200)))
                .containsExactly(List.of("NORTH", "90.0"), List.of("SOUTH", "60.0"));

        JsonNode north = body(post(admin, run, drill("full_name", filter("region", "EQ", "NORTH"))), 200);
        assertThat(columnNames(north)).containsExactly("full_name", "total_amount__sum");
        assertThat(rows(north)).containsExactly(List.of("Acme Ltd", "90.0"));

        JsonNode acme = body(post(admin, run, drill("status", filter("region", "EQ", "NORTH"),
                filter("full_name", "EQ", "Acme Ltd"))), 200);
        assertThat(rows(acme)).containsExactlyInAnyOrder(List.of("CANCELLED", "50.0"), List.of("COMPLETED", "10.0"),
                List.of("OPEN", "30.0"));
        JsonNode expanded = body(post(admin, run, drill("full_name")), 200);
        assertThat(rows(expanded)).as("expand: the next level for every value")
                .containsExactlyInAnyOrder(List.of("Acme Ltd", "90.0"), List.of("Globex", "60.0"));
        JsonNode up = body(post(admin, run, drill("region")), 200);
        assertThat(rows(up)).as("back at the report's own level").hasSize(2);

        long scope = attribute(unique("status_scope"));
        rowPolicy("sales", "sales_order", "status", scope);
        MockHttpSession viewer = member("VIEWER", "ANALYST");
        setValues(userId(viewer), scope, List.of("COMPLETED"));
        assertThat(rows(body(post(viewer, run, Map.of()), 200)))
                .containsExactly(List.of("NORTH", "10.0"), List.of("SOUTH", "60.0"));
        assertThat(rows(body(post(viewer, run, drill("status", filter("region", "EQ", "NORTH"),
                filter("full_name", "EQ", "Acme Ltd"))), 200))).as("drilled rows keep the row policy")
                .containsExactly(List.of("COMPLETED", "10.0"));
        assertThat(rows(body(post(viewer, run, drill("full_name")), 200)))
                .containsExactlyInAnyOrder(List.of("Acme Ltd", "10.0"), List.of("Globex", "60.0"));

        columnPolicy("sales", "customer", "full_name", "HIDE");
        assertThat(post(viewer, run, drill("full_name")).getResponse().getStatus()).as("a hidden level is refused")
                .isEqualTo(403);
    }

    @Test
    void anInvalidDrillTargetIsRejected() {
        long ds = createDataset(admin, datasetBody(List.of(GEO, Map.of("name", "Dates",
                "levels", List.of("status", "order_date")))));
        long report = byRegion(ds);
        String run = "/api/reports/" + report + "/run";
        assertThat(detail(post(admin, run, drill("order_date")), 400)).contains("not a level of hierarchy 'Geo'");
        assertThat(detail(post(admin, run, Map.of("drill", Map.of("field", "region", "hierarchy", "Nope",
                "level", "status"))), 400)).contains("no hierarchy named 'Nope'");
        assertThat(detail(post(admin, run, Map.of("drill", Map.of("field", "status", "hierarchy", "Geo",
                "level", "full_name"))), 400)).contains("must group by 'status'");
        assertThat(detail(post(admin, run, Map.of("drill", Map.of("field", "region", "hierarchy", "Geo",
                "level", "status", "timeGrain", "DAY"))), 400)).contains("needs a field and a time grain");
        assertThat(detail(post(admin, run, Map.of("drill", Map.of("field", "region", "hierarchy", "Geo"))), 400))
                .contains("needs a field");
        assertThat(detail(post(admin, run, Map.of("drill", Map.of("field", "region", "hierarchy", "Dates",
                "level", "status"))), 400)).contains("not a level of hierarchy 'Dates'");
    }

    @Test
    void dashboardTilesAndPublicEmbedsDrillAlongAHierarchy() {
        long ds = createDataset(admin, datasetBody(List.of(GEO)));
        assertThat(post(admin, "/api/datasets/" + ds + "/publish", Map.of())).hasStatus(204);
        long report = byRegion(ds);
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Board"));
        body.put("layout", Map.of("pages", List.of(Map.of("id", "main", "name", "Main", "tiles", List.of(
                Map.of("id", "geo", "type", "REPORT", "reportId", report, "x", 0, "y", 0, "w", 6, "h", 4),
                Map.of("id", "geo2", "type", "REPORT", "reportId", report, "x", 6, "y", 0, "w", 6, "h", 4))))));
        body.put("filters", List.of());
        long dashboard = id(post(admin, "/api/dashboards", body), 201);
        assertThat(post(admin, "/api/dashboards/" + dashboard + "/publish", Map.of())).hasStatus(204);
        Map<String, Object> tileDrill = Map.of("tileId", "geo", "field", "region", "hierarchy", "Geo",
                "level", "full_name", "filters", List.of(filter("region", "EQ", "SOUTH")));
        JsonNode run = body(post(admin, "/api/dashboards/" + dashboard + "/run",
                Map.of("drills", List.of(tileDrill))), 200);
        assertThat(rows(run.get("tiles").get(0).get("result"))).containsExactly(List.of("Globex", "60.0"));
        assertThat(rows(run.get("tiles").get(1).get("result"))).as("the other tile is not drilled").hasSize(2);
        assertThat(detail(post(admin, "/api/dashboards/" + dashboard + "/run", Map.of("drills",
                List.of(Map.of("tileId", "geo", "field", "region", "hierarchy", "Geo")))), 400))
                .contains("a time grain or a hierarchy level");

        String token = body(post(admin, "/api/embed/tokens", Map.of("itemType", "DASHBOARD", "itemId", dashboard)),
                201).get("token").asString();
        JsonNode embed = json.readTree(mvc.get().uri("/api/embed/public/dashboards/" + dashboard)
                .header(PublicEmbedController.TOKEN_HEADER, token).exchange().getResponse().getContentAsByteArray());
        assertThat(embed.get("hierarchies").get(0).get("levels").toString())
                .isEqualTo("[\"region\",\"full_name\",\"status\"]");
        assertThat(embed.get("layout").get("pages").get(0).get("id").asString()).isEqualTo("main");
        JsonNode anon = json.readTree(mvc.post().uri("/api/embed/public/dashboards/" + dashboard + "/run")
                .header(PublicEmbedController.TOKEN_HEADER, token).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("drills", List.of(tileDrill), "pageId", "main"))).exchange().getResponse()
                .getContentAsByteArray());
        assertThat(rows(anon.get("tiles").get(0).get("result"))).containsExactly(List.of("Globex", "60.0"));

        columnPolicy("sales", "customer", "full_name", "HIDE");
        MockHttpSession creator = member("ADMIN", "ANALYST");
        String limited = body(post(creator, "/api/embed/tokens", Map.of("itemType", "REPORT", "itemId", report)),
                201).get("token").asString();
        JsonNode embedReport = json.readTree(mvc.get().uri("/api/embed/public/reports/" + report)
                .header(PublicEmbedController.TOKEN_HEADER, limited).exchange().getResponse()
                .getContentAsByteArray());
        assertThat(embedReport.get("hierarchies")).as("cut before the hidden level: one level left, not offered")
                .isEmpty();
    }
}
