package com.easybi;

import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** API gaps reported by the web team, and the AI endpoints when the assistant is not configured (the default). */
class ApiGapsIT extends SemanticTestSupport {

    // ---- user directory ---------------------------------------------------------------------------------------

    @Test
    void directoryListsEnabledUsersMinimallyForNonViewers() {
        String prefix = unique("dir");
        long alice = createUser(admin, prefix + "_alice", "ANALYST");
        long bob = createUser(admin, prefix + "_bob", "VIEWER");
        assertThat(put(admin, "/api/admin/users/" + bob + "/enabled", Map.of("enabled", false))).hasStatus(204);
        MockHttpSession analyst = login(prefix + "_alice", TEST_PASSWORD);

        JsonNode found = body(get(analyst, "/api/users/directory?q=" + prefix.toUpperCase() + "&limit=500"), 200);
        assertThat(found).hasSize(1);
        assertThat(found.get(0).get("id").asLong()).isEqualTo(alice);
        List<String> keys = new ArrayList<>();
        found.get(0).propertyNames().forEach(keys::add);
        assertThat(keys).containsExactlyInAnyOrder("id", "username", "displayName");
        assertThat(body(get(analyst, "/api/users/directory?limit=1"), 200)).hasSize(1);
        assertThat(get(analyst, "/api/users/directory?q=" + "x".repeat(101))).hasStatus(400);

        String plainViewer = unique("viewer");
        createUser(admin, plainViewer, "VIEWER");
        assertThat(get(login(plainViewer, TEST_PASSWORD), "/api/users/directory")).hasStatus(403);

        MockHttpSession workspaceAdmin = member("ADMIN", "VIEWER");
        assertThat(get(workspaceAdmin, "/api/users/directory?q=" + prefix)).hasStatus(200);
    }

    // ---- catalog descriptions, ids and row estimates ------------------------------------------------------------

    @Test
    void catalogKeepsDatabaseCommentAndAiDescriptionApart() {
        long orders = tableId("sales", "sales_order");
        platform.sql("update bi_table set ai_description = 'AI: orders placed', ai_status = 'SUGGESTED' where id = ?")
                .param(orders).update();
        try {
            JsonNode hits = body(get(admin, "/api/catalog/search?q=sales%20order"), 200).get("tables");
            JsonNode hit = hits.get(0);
            assertThat(hit.get("name").asString()).isEqualTo("sales_order");
            assertThat(hit.get("description").asString()).as("unchanged merged field").isEqualTo("AI: orders placed");
            assertThat(hit.get("comment").isNull()).isTrue();
            assertThat(hit.get("aiDescription").asString()).isEqualTo("AI: orders placed");
            assertThat(hit.get("aiStatus").asString()).isEqualTo("SUGGESTED");

            JsonNode customer = body(get(admin, "/api/catalog/search?q=customer"), 200).get("tables").get(0);
            assertThat(customer.get("comment").asString()).isEqualTo("People and companies that buy from us");

            JsonNode detail = body(get(admin, "/api/catalog/tables/" + orders), 200);
            assertThat(detail.get("table").get("aiStatus").asString()).isEqualTo("SUGGESTED");
            assertThat(detail.get("table").get("schemaId").asLong()).isPositive();
            assertThat(detail.get("columns").get(0).get("aiStatus").asString()).isEqualTo("NONE");

            long salesSchema = detail.get("table").get("schemaId").asLong();
            JsonNode page = body(get(admin, "/api/catalog/schemas/" + salesSchema + "/tables?filter=sales_order"), 200);
            assertThat(page.get("items").get(0).get("schemaId").asLong()).isEqualTo(salesSchema);
            assertThat(page.get("items").get(0).get("aiStatus").asString()).isEqualTo("SUGGESTED");
        } finally {
            platform.sql("update bi_table set ai_description = null, ai_status = 'NONE' where id = ?").param(orders)
                    .update();
        }
    }

    @Test
    void rowEstimatesFallBackWhenTablesWereNeverAnalyzed() {
        JsonNode account = body(get(admin, "/api/catalog/tables/" + tableId("sales", "account")), 200);
        assertThat(account.get("table").get("rowEstimate").asLong()).as("live-row statistics").isPositive();
        JsonNode empty = body(get(admin, "/api/catalog/tables/" + tableId("hr", "odd/name")), 200);
        assertThat(empty.get("table").get("rowEstimate").asLong()).as("empty heap: zero rows").isZero();
        JsonNode analyzed = body(get(admin, "/api/catalog/tables/" + tableId("sales", "customer")), 200);
        assertThat(analyzed.get("table").get("rowEstimate").asLong()).isEqualTo(2);
        assertThat(body(get(admin, "/api/catalog/overview"), 200).get("views").asLong())
                .as("the fixture has one view").isGreaterThanOrEqualTo(1);
    }

    @Test
    void scanChangesCarryTheTableId() {
        String schema = unique("gap");
        sourceFixture.execute("create schema " + schema + "; create table " + schema + ".thing (id int primary key)");
        try {
            long scan = scans.runScanNow(ScanType.INCREMENTAL, "test");
            JsonNode changes = body(get(admin, "/api/catalog/scans/" + scan + "/changes"), 200);
            JsonNode table = find(changes, "TABLE");
            JsonNode schemaChange = find(changes, "SCHEMA");
            assertThat(table.get("tableId").asLong()).isEqualTo(tableId(schema, "thing"));
            assertThat(schemaChange.get("tableId").isNull()).isTrue();
        } finally {
            sourceFixture.execute("drop schema " + schema + " cascade");
            long removed = scans.runScanNow(ScanType.INCREMENTAL, "test");
            JsonNode table = find(body(get(admin, "/api/catalog/scans/" + removed + "/changes"), 200), "TABLE");
            assertThat(table.get("changeType").asString()).isEqualTo("REMOVED");
            assertThat(table.get("tableId").asLong()).as("removed tables keep their catalog id").isPositive();
        }
    }

    private static JsonNode find(JsonNode changes, String objectType) {
        for (JsonNode c : changes) {
            if (c.get("objectType").asString().equals(objectType)) {
                return c;
            }
        }
        throw new AssertionError("no " + objectType + " change");
    }

    // ---- policy toggles ---------------------------------------------------------------------------------------

    @Test
    void policiesToggleWithoutLosingTheirSettings() {
        long attribute = attribute(unique("region").toLowerCase());
        long account = tableId("sales", "account");
        long row = id(post(admin, "/api/access/row-policies", Map.of("tableId", account, "column", "region",
                "attributeId", attribute, "exemptRoles", List.of("DATA_ADMIN"), "description", "by region")), 201);
        long column = id(post(admin, "/api/access/column-policies", Map.of("tableId", account,
                "column", "account_number", "action", "MASK_LAST4", "exemptRoles", List.of("AUDITOR"))), 201);

        assertThat(patch("/api/access/row-policies/" + row, Map.of("enabled", false))).hasStatus(204);
        JsonNode rowPolicy = body(get(admin, "/api/access/row-policies?tableId=" + account), 200).get(0);
        assertThat(rowPolicy.get("enabled").asBoolean()).isFalse();
        assertThat(rowPolicy.get("exemptRoles").get(0).asString()).isEqualTo("DATA_ADMIN");
        assertThat(rowPolicy.get("description").asString()).isEqualTo("by region");

        assertThat(patch("/api/access/column-policies/" + column, Map.of("enabled", false))).hasStatus(204);
        JsonNode columnPolicy = body(get(admin, "/api/access/column-policies?tableId=" + account), 200).get(0);
        assertThat(columnPolicy.get("enabled").asBoolean()).isFalse();
        assertThat(columnPolicy.get("action").asString()).isEqualTo("MASK_LAST4");
        assertThat(columnPolicy.get("exemptRoles").get(0).asString()).isEqualTo("AUDITOR");

        assertThat(patch("/api/access/row-policies/" + row, Map.of())).hasStatus(400);
        assertThat(patch("/api/access/column-policies/999999", Map.of("enabled", true))).hasStatus(404);
        assertThat(put(admin, "/api/access/row-policies/" + row, Map.of("exemptRoles", List.of()))).hasStatus(400);
        assertThat(put(admin, "/api/access/column-policies/" + column, Map.of("action", "HIDE"))).hasStatus(400);
        assertThat(put(admin, "/api/access/column-policies/" + column, Map.of("action", "HIDE", "enabled", true)))
                .hasStatus(204);
    }

    private MvcTestResult patch(String uri, Object body) {
        return mvc.patch().uri(uri).session(admin).with(org.springframework.security.test.web.servlet.request
                .SecurityMockMvcRequestPostProcessors.csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(body)).exchange();
    }

    // ---- CSRF ---------------------------------------------------------------------------------------------------

    @Test
    void csrfRejectionsExplainThemselves() {
        MvcTestResult result = mvc.post().uri("/api/workspaces").session(admin)
                .contentType(MediaType.APPLICATION_JSON).content(toJson(Map.of("name", unique("ws")))).exchange();
        assertThat(result).hasStatus(403);
        assertThat(result.getResponse().getContentType()).startsWith("application/problem+json");
        JsonNode problem = json.readTree(result.getResponse().getContentAsByteArray());
        assertThat(problem.get("title").asString()).isEqualTo("Forbidden");
        assertThat(problem.get("detail").asString()).isEqualTo("Invalid or missing CSRF token");
        assertThat(problem.get("status").asInt()).isEqualTo(403);

        MockHttpSession viewer = member("VIEWER", "VIEWER");
        assertThat(detail(get(viewer, "/api/catalog/overview"), 403))
                .as("other 403s unchanged").isEqualTo("You do not have permission to do this");
    }

    // ---- stable keys ------------------------------------------------------------------------------------------

    @Test
    void workspaceDatasetReportAndDashboardResponsesCarryTheirStableKey() {
        String wsKey = body(get(admin, "/api/workspaces/" + workspace), 200).get("workspace").get("key").asString();
        assertThat(wsKey).matches("[a-z][a-z0-9_.-]{0,79}");
        assertThat(body(get(admin, "/api/workspaces"), 200)).anySatisfy(w ->
                assertThat(w.get("key").asString()).isEqualTo(wsKey));

        Map<String, Object> request = new java.util.HashMap<>(ordersDataset("LEFT"));
        request.put("name", "Keyed Orders");
        long dataset = createDataset(admin, request);
        assertThat(body(get(admin, "/api/datasets/" + dataset), 200).get("key").asString())
                .isEqualTo(wsKey + ".keyed_orders");
        assertThat(body(get(admin, "/api/datasets?workspaceId=" + workspace), 200).get(0).get("key").asString())
                .isEqualTo(wsKey + ".keyed_orders");

        long report = id(post(admin, "/api/reports", report(workspace, dataset, "Keyed Revenue", "BAR")), 201);
        assertThat(body(get(admin, "/api/reports/" + report), 200).get("key").asString())
                .isEqualTo(wsKey + ".keyed_revenue");
        assertThat(body(get(admin, "/api/reports?workspaceId=" + workspace), 200).get(0).get("key").asString())
                .isEqualTo(wsKey + ".keyed_revenue");

        long dashboard = id(post(admin, "/api/dashboards", Map.of("workspaceId", workspace, "name", "Keyed Board",
                "layout", Map.of("tiles", List.of()))), 201);
        assertThat(body(get(admin, "/api/dashboards/" + dashboard), 200).get("key").asString())
                .isEqualTo(wsKey + ".keyed_board");
        assertThat(body(get(admin, "/api/dashboards?workspaceId=" + workspace), 200).get(0).get("key").asString())
                .isEqualTo(wsKey + ".keyed_board");
    }

    // ---- AI not configured ------------------------------------------------------------------------------------

    @Test
    void aiEndpointsSayTheAssistantIsNotConfigured() {
        JsonNode status = body(get(admin, "/api/ai/status"), 200);
        assertThat(status.get("enabled").asBoolean()).isFalse();
        assertThat(status.get("features")).isEmpty();
        assertThat(status.toString()).doesNotContain("http");

        String notConfigured = "AI assistant is not configured";
        assertThat(detail(post(admin, "/api/ai/ask", Map.of("workspaceId", workspace, "question", "x")), 503))
                .isEqualTo(notConfigured);
        assertThat(detail(post(admin, "/api/ai/explain", Map.of("reportId", 1)), 503)).isEqualTo(notConfigured);
        long table = tableId("sales", "customer");
        assertThat(detail(post(admin, "/api/ai/descriptions/tables/" + table + "/generate", Map.of()), 503))
                .isEqualTo(notConfigured);
        assertThat(detail(post(admin, "/api/ai/descriptions/jobs", Map.of()), 503)).isEqualTo(notConfigured);
        assertThat(body(get(admin, "/api/ai/descriptions/tables/" + table), 200).get("aiStatus").asString())
                .isEqualTo("NONE");
    }
}
