package com.easybi.access;

import com.easybi.IntegrationTest;
import com.easybi.catalog.scan.ScanService;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/** Row- and column-level security, configured over the admin API and enforced on real source data. */
class AccessIT extends IntegrationTest {

    @Autowired
    ScanService scans;

    @Autowired
    JdbcClient platform;

    private MockHttpSession admin;
    private long accountTable;
    private final List<String> cleanup = new ArrayList<>();

    @BeforeEach
    void setUp() {
        scans.runScanNow(ScanType.INCREMENTAL, "test");
        admin = loginAsAdmin();
        accountTable = platform.sql("select t.id from bi_table t join bi_schema s on s.id = t.schema_id "
                + "where s.name = 'sales' and t.name = 'account'").query(Long.class).single();
    }

    @AfterEach
    void removePolicies() {
        platform.sql("delete from row_policy").update();
        platform.sql("delete from column_policy").update();
        platform.sql("delete from security_attribute").update();
        cleanup.clear();
    }

    @Test
    void usersSeeOnlyRowsMatchingTheirAttributesFromBothSources() {
        long region = createAttribute(Map.of("name", "region", "sourceType", "MANUAL"));
        long branch = createAttribute(Map.of("name", "branch", "sourceType", "CLAIM", "claimPath", "branch"));
        rowPolicy(Map.of("tableId", accountTable, "column", "region", "attributeId", region));
        rowPolicy(Map.of("tableId", accountTable, "column", "branch_id", "attributeId", branch));

        String name = unique("north");
        long user = createUser(admin, name, "ANALYST");
        setValues(user, region, List.of("NORTH"));
        // As captured from Keycloak at sign-in. Integer column, text claim: compared as the column's type.
        platform.sql("update app_user set idp_claims = cast(? as jsonb) where id = ?")
                .params("{\"branch\": [\"1\", \"2\"]}", user).update();

        JsonNode preview = preview(login(name, TEST_PASSWORD));
        assertThat(ids(preview)).containsExactly(1, 2);
        assertThat(preview.get("rowFilters")).hasSize(2);
        assertThat(preview.get("noRows").asBoolean()).isFalse();

        JsonNode effective = getJson(admin, "/api/access/effective?userId=" + user + "&tableId=" + accountTable);
        assertThat(effective.get("rowFilters").get(0).get("values").get(0).asString()).isEqualTo("NORTH");
    }

    @Test
    void aUserWithoutTheRequiredAttributeSeesNoRows() {
        long region = createAttribute(Map.of("name", "region", "sourceType", "MANUAL"));
        rowPolicy(Map.of("tableId", accountTable, "column", "region", "attributeId", region));
        String name = unique("nobody");
        createUser(admin, name, "ANALYST");

        JsonNode preview = preview(login(name, TEST_PASSWORD));
        assertThat(preview.get("noRows").asBoolean()).isTrue();
        assertThat(preview.get("noRowsReason").asString()).contains("region");
        assertThat(preview.get("rows")).isEmpty();
    }

    @Test
    void exemptRolesSeeEverythingAndDisabledPoliciesStopApplying() {
        long region = createAttribute(Map.of("name", "region", "sourceType", "MANUAL"));
        long policy = rowPolicy(Map.of("tableId", accountTable, "column", "region", "attributeId", region,
                "exemptRoles", List.of("DATA_ADMIN")));
        assertThat(ids(preview(admin))).as("admin holds DATA_ADMIN").containsExactly(1, 2, 3, 4, 5);

        String name = unique("south");
        long user = createUser(admin, name, "ANALYST");
        setValues(user, region, List.of("SOUTH"));
        MockHttpSession analyst = login(name, TEST_PASSWORD);
        assertThat(ids(preview(analyst))).containsExactly(4, 5);

        assertThat(mvc.put().uri("/api/access/row-policies/" + policy).session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(toJson(Map.of("enabled", false)))).hasStatus(204);
        assertThat(ids(preview(analyst))).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void columnPoliciesMaskAndHideUnlessExempt() {
        columnPolicy(Map.of("tableId", accountTable, "column", "account_number", "action", "MASK_LAST4"));
        columnPolicy(Map.of("tableId", accountTable, "column", "balance", "action", "HIDE",
                "exemptRoles", List.of("PLATFORM_ADMIN")));
        String name = unique("masked");
        createUser(admin, name, "ANALYST");

        JsonNode preview = preview(login(name, TEST_PASSWORD));
        List<String> columns = new ArrayList<>();
        preview.get("columns").forEach(c -> columns.add(c.get("name").asString()));
        assertThat(columns).containsExactly("id", "region", "branch_id", "account_number");
        assertThat(preview.get("hiddenColumns").get(0).asString()).isEqualTo("balance");
        assertThat(preview.get("columns").get(3).get("masked").asBoolean()).isTrue();
        assertThat(preview.get("rows").get(0).get(3).asString()).isEqualTo("••••••••••••4444");
        assertThat(preview.get("rows").get(4).get(3).asString()).as("short values fully masked").isEqualTo("•••");

        JsonNode adminView = preview(admin);
        assertThat(adminView.get("hiddenColumns")).as("admin exempt from HIDE").isEmpty();
        assertThat(adminView.get("rows").get(0).get(3).asString()).as("but not from the mask").endsWith("4444")
                .startsWith("•");
    }

    @Test
    void policiesAreValidatedAndAudited() {
        long region = createAttribute(Map.of("name", "region", "sourceType", "MANUAL"));
        long branch = createAttribute(Map.of("name", "branch", "sourceType", "CLAIM", "claimPath", "branch"));

        assertThat(post("/api/access/row-policies", Map.of("tableId", accountTable, "column", "no_such_column",
                "attributeId", region))).hasStatus(400);
        assertThat(post("/api/access/attributes", Map.of("name", "dept", "sourceType", "CLAIM"))).hasStatus(400);
        assertThat(post("/api/access/attributes", Map.of("name", "Bad Name", "sourceType", "MANUAL"))).hasStatus(400);
        assertThat(post("/api/access/attributes", Map.of("name", "region", "sourceType", "MANUAL"))).hasStatus(409);

        long user = createUser(admin, unique("claimvals"), "ANALYST");
        assertThat(mvc.put().uri("/api/access/users/" + user + "/values/" + branch).session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(toJson(Map.of("values", List.of("1")))))
                .as("claim values come from Keycloak").hasStatus(400);

        rowPolicy(Map.of("tableId", accountTable, "column", "region", "attributeId", region));
        assertThat(post("/api/access/row-policies", Map.of("tableId", accountTable, "column", "region",
                "attributeId", region))).hasStatus(409);
        assertThat(mvc.delete().uri("/api/access/attributes/" + region).session(admin).with(csrf()))
                .as("in use").hasStatus(409);
        assertThat(platform.sql("select count(*) from audit_event where action = 'ROW_POLICY_CREATED'")
                .query(Long.class).single()).isPositive();
    }

    @Test
    void aPolicyValueOfTheWrongTypeGivesAClearError() {
        long branch = createAttribute(Map.of("name", "branch", "sourceType", "MANUAL"));
        rowPolicy(Map.of("tableId", accountTable, "column", "branch_id", "attributeId", branch));
        String name = unique("typo");
        long user = createUser(admin, name, "ANALYST");
        setValues(user, branch, List.of("B001"));

        MvcTestResult result = mvc.get().uri("/api/catalog/tables/" + accountTable + "/preview")
                .session(login(name, TEST_PASSWORD)).exchange();
        assertThat(result).hasStatus(400).bodyJson().extractingPath("$.detail").asString()
                .contains("does not match the type");
    }

    @Test
    void previewsAreAuditedAndClosedToViewers() {
        preview(admin);
        assertThat(platform.sql("select count(*) from audit_event where action = 'DATA_PREVIEW' and object_id = ?")
                .param(String.valueOf(accountTable)).query(Long.class).single()).isPositive();

        String name = unique("viewer");
        createUser(admin, name, "VIEWER");
        MockHttpSession viewer = login(name, TEST_PASSWORD);
        assertThat(mvc.get().uri("/api/catalog/tables/" + accountTable + "/preview").session(viewer)).hasStatus(403);
        assertThat(mvc.get().uri("/api/access/attributes").session(viewer)).hasStatus(403);
    }

    // ---- helpers ----------------------------------------------------------------------------------------------

    private MvcTestResult post(String uri, Map<String, ?> body) {
        return mvc.post().uri(uri).session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(body)).exchange();
    }

    private long created(MvcTestResult result) {
        assertThat(result).hasStatus(201);
        return json.readTree(result.getResponse().getContentAsByteArray()).get("id").asLong();
    }

    private long createAttribute(Map<String, ?> body) {
        return created(post("/api/access/attributes", body));
    }

    private long rowPolicy(Map<String, ?> body) {
        return created(post("/api/access/row-policies", body));
    }

    private long columnPolicy(Map<String, ?> body) {
        return created(post("/api/access/column-policies", body));
    }

    private void setValues(long userId, long attributeId, List<String> values) {
        assertThat(mvc.put().uri("/api/access/users/" + userId + "/values/" + attributeId).session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(toJson(Map.of("values", values)))).hasStatus(204);
    }

    private JsonNode preview(MockHttpSession session) {
        return getJson(session, "/api/catalog/tables/" + accountTable + "/preview?rows=50");
    }

    private JsonNode getJson(MockHttpSession session, String uri) {
        MvcTestResult result = mvc.get().uri(uri).session(session).exchange();
        assertThat(result).hasStatusOk();
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private static List<Integer> ids(JsonNode preview) {
        List<Integer> ids = new ArrayList<>();
        preview.get("rows").forEach(row -> ids.add(row.get(0).asInt()));
        ids.sort(Integer::compareTo);
        return ids;
    }
}
