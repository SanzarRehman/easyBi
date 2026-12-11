package com.easybi;

import com.easybi.catalog.scan.ScanService;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/** Helpers for dataset, query, report and dashboard tests: a scanned catalog, a fresh workspace, API shortcuts. */
public abstract class SemanticTestSupport extends IntegrationTest {

    @Autowired
    protected ScanService scans;

    @Autowired
    protected JdbcClient platform;

    protected MockHttpSession admin;
    protected long workspace;

    @BeforeEach
    void scannedCatalogAndWorkspace() {
        scans.runScanNow(ScanType.INCREMENTAL, "test");
        admin = loginAsAdmin();
        workspace = id(post(admin, "/api/workspaces", Map.of("name", unique("ws"))), 201);
    }

    @AfterEach
    void removePolicies() {
        platform.sql("delete from row_policy").update();
        platform.sql("delete from column_policy").update();
        platform.sql("delete from user_attribute_value").update();
        platform.sql("delete from security_attribute").update();
    }

    protected long tableId(String schema, String table) {
        return platform.sql("select t.id from bi_table t join bi_schema s on s.id = t.schema_id "
                        + "where s.name = ? and t.name = ?")
                .params(schema, table).query(Long.class).single();
    }

    /** A user with the platform role, added to the test workspace with {@code memberRole} (null: not a member). */
    protected MockHttpSession member(String memberRole, String platformRole) {
        String name = unique("u");
        long userId = createUser(admin, name, platformRole);
        if (memberRole != null) {
            assertThat(put(admin, "/api/workspaces/" + workspace + "/members/" + userId, Map.of("role", memberRole)))
                    .hasStatus(204);
        }
        return login(name, TEST_PASSWORD);
    }

    protected long userId(MockHttpSession session) {
        MvcTestResult me = mvc.get().uri("/api/auth/me").session(session).exchange();
        return json.readTree(me.getResponse().getContentAsByteArray()).get("id").asLong();
    }

    // ---- security setup through the admin API ----------------------------------------------------------------

    protected long attribute(String name) {
        return id(post(admin, "/api/access/attributes", Map.of("name", name, "sourceType", "MANUAL")), 201);
    }

    /** Platform administrators are exempt, so tests can compare with the unrestricted view. */
    protected void rowPolicy(String schema, String table, String column, long attributeId) {
        id(post(admin, "/api/access/row-policies", Map.of("tableId", tableId(schema, table), "column", column,
                "attributeId", attributeId, "exemptRoles", List.of("PLATFORM_ADMIN"))), 201);
    }

    protected void columnPolicy(String schema, String table, String column, String action) {
        id(post(admin, "/api/access/column-policies", Map.of("tableId", tableId(schema, table), "column", column,
                "action", action)), 201);
    }

    protected void setValues(long userId, long attributeId, List<String> values) {
        assertThat(put(admin, "/api/access/users/" + userId + "/values/" + attributeId, Map.of("values", values)))
                .hasStatus(204);
    }

    // ---- datasets --------------------------------------------------------------------------------------------

    /** Orders as base, customer joined (given join type) and order lines, with every column as a field. */
    protected Map<String, Object> ordersDataset(String customerJoin) {
        return Map.of("workspaceId", workspace, "name", unique("Orders"), "tables", List.of(
                Map.of("alias", "orders", "tableId", tableId("sales", "sales_order")),
                Map.of("alias", "customer", "tableId", tableId("sales", "customer"), "parentAlias", "orders",
                        "joinType", customerJoin),
                Map.of("alias", "lines", "tableId", tableId("sales", "order_line"), "parentAlias", "orders"),
                Map.of("alias", "product", "tableId", tableId("inventory", "product"), "parentAlias", "lines")));
    }

    /** A bar-style report of revenue by status over 2024 orders (a mutable map). */
    protected static Map<String, Object> report(long workspace, long dataset, String name, String type) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", name);
        body.put("description", "Revenue by status");
        body.put("datasetId", dataset);
        body.put("visual", Map.of("type", type, "options", Map.of("title", "Revenue", "showLegend", true,
                "colors", List.of("#123456"))));
        body.put("query", Map.of("dimensions", List.of(Map.of("field", "status")),
                "measures", List.of(Map.of("field", "total_amount")),
                "filters", List.of(Map.of("field", "order_date", "operator", "BETWEEN",
                        "values", List.of("2024-01-01", "2024-12-31")))));
        return body;
    }

    /** A line report of 2024 orders per month: row count and revenue (column "total_amount__sum"). */
    protected Map<String, Object> monthlyOrders(long dataset, String name) {
        Map<String, Object> body = report(workspace, dataset, name, "LINE");
        body.put("query", Map.of("dimensions", List.of(Map.of("field", "order_date", "timeGrain", "MONTH")),
                "measures", List.of(Map.of("aggregation", "COUNT"),
                        Map.of("field", "total_amount", "aggregation", "SUM")),
                "filters", List.of(Map.of("field", "order_date", "operator", "BETWEEN",
                        "values", List.of("2024-01-01", "2024-12-31")))));
        return body;
    }

    /** A KPI of 2024 revenue: one row, one measure "total_amount__sum" (150.00 unrestricted). */
    protected Map<String, Object> revenueKpi(long dataset, String name) {
        Map<String, Object> body = report(workspace, dataset, name, "KPI");
        body.put("query", Map.of("measures", List.of(Map.of("field", "total_amount", "aggregation", "SUM")),
                "filters", List.of(Map.of("field", "order_date", "operator", "BETWEEN",
                        "values", List.of("2024-01-01", "2024-12-31")))));
        return body;
    }

    /** Creates a report as the platform administrator and publishes it. */
    protected long publishedReport(Map<String, Object> body) {
        long id = id(post(admin, "/api/reports", body), 201);
        assertThat(post(admin, "/api/reports/" + id + "/publish", Map.of())).hasStatus(204);
        return id;
    }

    /** Fixes the application clock. */
    protected void at(String instant) {
        testClock.set(java.time.Instant.parse(instant));
    }

    protected long countAudit(String action, Object objectId) {
        return platform.sql("select count(*) from audit_event where action = ? and object_id = ?")
                .params(action, String.valueOf(objectId)).query(Long.class).single();
    }

    protected long createDataset(MockHttpSession session, Map<String, Object> body) {
        return id(post(session, "/api/datasets", body), 201);
    }

    protected JsonNode query(MockHttpSession session, Map<String, Object> definition) {
        return body(post(session, "/api/query", definition), 200);
    }

    // ---- HTTP helpers ----------------------------------------------------------------------------------------

    protected MvcTestResult post(MockHttpSession session, String uri, Object body) {
        return mvc.post().uri(uri).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(body)).exchange();
    }

    protected MvcTestResult put(MockHttpSession session, String uri, Object body) {
        return mvc.put().uri(uri).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(body)).exchange();
    }

    protected MvcTestResult get(MockHttpSession session, String uri) {
        return mvc.get().uri(uri).session(session).exchange();
    }

    protected MvcTestResult delete(MockHttpSession session, String uri) {
        return mvc.delete().uri(uri).session(session).with(csrf()).exchange();
    }

    protected JsonNode body(MvcTestResult result, int status) {
        assertThat(result).hasStatus(status);
        byte[] content = result.getResponse().getContentAsByteArray();
        return content.length == 0 ? null : json.readTree(content);
    }

    protected long id(MvcTestResult result, int status) {
        return body(result, status).get("id").asLong();
    }

    protected String detail(MvcTestResult result, int status) {
        return body(result, status).get("detail").asString();
    }

    /** Rows as lists of text, for compact assertions. */
    protected static List<List<String>> rows(JsonNode result) {
        List<List<String>> rows = new java.util.ArrayList<>();
        result.get("rows").forEach(row -> {
            List<String> cells = new java.util.ArrayList<>();
            row.forEach(cell -> cells.add(cell.isNull() ? null : cell.asString()));
            rows.add(cells);
        });
        return rows;
    }
}
