package com.easybi;

import com.easybi.catalog.scan.ScanService;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/** The administrator-facing endpoints, end to end over HTTP. */
class AdminApiIT extends IntegrationTest {

    @Autowired
    ScanService scans;

    @Test
    void sourceStatusReportsHealthWithoutCredentials() throws Exception {
        MockHttpSession admin = loginAsAdmin();
        MvcTestResult result = mvc.get().uri("/api/source").session(admin).exchange();
        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.health.reachable").isEqualTo(true);
        assertThat(result).bodyJson().extractingPath("$.health.readOnly").isEqualTo(true);
        // (The fixture password is literally "test", like the source id, so check field names, not values.)
        assertThat(result.getResponse().getContentAsString()).doesNotContainIgnoringCase("password")
                .doesNotContainIgnoringCase("username").doesNotContain("jdbc:");
    }

    @Test
    void adminListsUsersAndResetsAPassword() {
        MockHttpSession admin = loginAsAdmin();
        String username = unique("reset");
        long id = createUser(admin, username, "ANALYST");

        MvcTestResult list = mvc.get().uri("/api/admin/users").session(admin).exchange();
        assertThat(list).hasStatusOk();
        assertThat(list.getResponse().getContentAsByteArray()).isNotEmpty();
        assertThat(new String(list.getResponse().getContentAsByteArray())).contains(username)
                .doesNotContain("password");

        String newPassword = "a-brand-new-password";
        assertThat(mvc.put().uri("/api/admin/users/" + id + "/password").session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(toJson(Map.of("password", newPassword))))
                .hasStatus(204);
        login(username, newPassword);
    }

    @Test
    void catalogCanBeBrowsedOverHttp() {
        scans.runScanNow(ScanType.INCREMENTAL, "test");
        MockHttpSession admin = loginAsAdmin();

        JsonNode schemas = getJson(admin, "/api/catalog/schemas");
        long salesId = -1;
        for (JsonNode schema : schemas) {
            if (schema.get("name").asString().equals("sales")) {
                salesId = schema.get("id").asLong();
                assertThat(schema.get("connectionKey").asString()).isEqualTo("test");
                assertThat(schema.get("connectionId").asLong()).isPositive();
            }
        }
        assertThat(salesId).isPositive();

        JsonNode page = getJson(admin, "/api/catalog/schemas/" + salesId + "/tables?size=2");
        assertThat(page.get("items")).hasSize(2);
        assertThat(page.get("total").asLong()).isGreaterThan(2);

        long tableId = page.get("items").get(0).get("id").asLong();
        assertThat(getJson(admin, "/api/catalog/tables/" + tableId).get("columns")).isNotEmpty();

        JsonNode jobs = getJson(admin, "/api/catalog/scans?limit=5");
        long jobId = jobs.get(0).get("id").asLong();
        assertThat(mvc.get().uri("/api/catalog/scans/" + jobId + "/changes").session(admin)).hasStatusOk();
        assertThat(mvc.get().uri("/api/catalog/scans/999999999").session(admin)).hasStatus(404);
        assertThat(mvc.get().uri("/api/catalog/search").param("q", "x".repeat(201)).session(admin)).hasStatus(400);
    }

    private JsonNode getJson(MockHttpSession session, String uri) {
        MvcTestResult result = mvc.get().uri(uri).session(session).exchange();
        assertThat(result).hasStatusOk();
        return json.readTree(result.getResponse().getContentAsByteArray());
    }
}
