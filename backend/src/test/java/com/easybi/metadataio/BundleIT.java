package com.easybi.metadataio;

import static com.easybi.metadataio.MetadataHttp.download;
import static com.easybi.metadataio.MetadataHttp.text;
import static com.easybi.metadataio.MetadataHttp.upload;
import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.SemanticTestSupport;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

/** Environment bundles: what an export holds (and never holds), and importing it as a new workspace. */
class BundleIT extends SemanticTestSupport {

    private static final String IMPORT = "/api/metadata/bundle/import";

    private String key(String table, long id) {
        return platform.sql("select key from " + table + " where id = ?").param(id).query(String.class).single();
    }

    private String name(long workspaceId) {
        return platform.sql("select name from workspace where id = ?").param(workspaceId).query(String.class)
                .single();
    }

    private Long idOf(String table, String key) {
        return platform.sql("select id from " + table + " where key = ?").param(key).query(Long.class).optional()
                .orElse(null);
    }

    /** A dataset, a published report, a published dashboard with a filter, and access policies. */
    private void content() {
        Map<String, Object> request = new HashMap<>(ordersDataset("LEFT"));
        request.put("calculatedFields", List.of(Map.of("name", "doubled", "label", "Doubled",
                "expression", "[total_amount] * 2", "format", "CURRENCY")));
        long dataset = createDataset(admin, request);
        assertThat(post(admin, "/api/datasets/" + dataset + "/publish", Map.of()).getResponse().getStatus())
                .isLessThan(300);
        long report = publishedReport(report(workspace, dataset, "Revenue", "BAR"));
        long dashboard = id(post(admin, "/api/dashboards", Map.of("workspaceId", workspace, "name", "Overview",
                "layout", Map.of("tiles", List.of(Map.of("id", "t1", "type", "REPORT", "reportId", report, "x", 0,
                        "y", 0, "w", 6, "h", 4), Map.of("id", "t2", "type", "TEXT", "markdown", "# Notes", "x", 6,
                        "y", 0, "w", 6, "h", 2))),
                "filters", List.of(Map.of("id", "f1", "label", "Status", "field", "status", "operator", "IN",
                        "values", List.of("OPEN"), "appliesTo", List.of(dataset))))), 201);
        assertThat(post(admin, "/api/dashboards/" + dashboard + "/publish", Map.of())).hasStatus(204);
        long region = attribute(unique("region"));
        rowPolicy("sales", "account", "region", region);
        columnPolicy("sales", "account", "account_number", "MASK_LAST4");
    }

    @Test
    void exportHoldsDefinitionsByKeyAndImportsAsANewWorkspaceIdempotently() {
        content();
        MockHttpSession memberSession = member("VIEWER", "ANALYST");
        String memberName = platform.sql("select username from app_user where id = ?")
                .param(userId(memberSession)).query(String.class).single();
        String wsKey = key("workspace", workspace);
        String wsName = name(workspace);

        byte[] file = download(mvc, admin, "/api/metadata/bundle/export?workspaces=" + wsKey
                + "&sections=WORKSPACES,DATASETS,REPORTS,DASHBOARDS,ACCESS&includeMembers=true");
        JsonNode bundle = json.readTree(file);
        assertThat(bundle.get("format").asString()).isEqualTo("easybi-bundle");
        assertThat(bundle.get("version").asInt()).isEqualTo(1);
        assertThat(bundle.get("connections")).hasSize(1);
        assertThat(bundle.get("connections").get(0).get("key").asString()).isEqualTo("test");
        assertThat(bundle.get("connections").get(0).propertyNames()).containsExactlyInAnyOrder("key", "name",
                "type");
        assertThat(text(file).toLowerCase()).doesNotContain("password", "secret", "config");
        assertThat(text(file)).doesNotContainPattern("\"[A-Za-z]*[iI]d\" : [0-9]");
        assertThat(bundle.get("workspaces")).hasSize(1);
        assertThat(bundle.get("workspaces").get(0).get("members")).extracting(m -> m.get("username").asString())
                .contains(memberName);
        JsonNode dataset = bundle.get("datasets").get(0);
        assertThat(dataset.get("key").asString()).startsWith(wsKey + ".");
        assertThat(dataset.get("tables").get(0).get("connection").asString()).isEqualTo("test");
        assertThat(dataset.get("status").asString()).isEqualTo("PUBLISHED");
        JsonNode doubled = dataset.get("calculatedFields").get(0);
        assertThat(doubled.get("name").asString()).isEqualTo("doubled");
        assertThat(doubled.get("expression").asString()).isEqualTo("[total_amount] * 2");
        assertThat(doubled.get("role").asString()).isEqualTo("MEASURE");
        assertThat(doubled.get("aggregation").asString()).isEqualTo("SUM");
        assertThat(doubled.get("format").asString()).isEqualTo("CURRENCY");
        JsonNode report = bundle.get("reports").get(0);
        assertThat(report.get("dataset").asString()).isEqualTo(dataset.get("key").asString());
        assertThat(report.get("published").asBoolean()).isTrue();
        assertThat(report.get("query").has("datasetId")).isFalse();
        JsonNode dashboard = bundle.get("dashboards").get(0);
        assertThat(dashboard.get("pages").get(0).get("tiles").get(0).get("report").asString())
                .isEqualTo(report.get("key").asString());
        assertThat(dashboard.has("tiles")).as("bundles carry pages, not a flat tile list").isFalse();
        assertThat(dashboard.get("filters").get(0).get("appliesTo").get(0).asString())
                .isEqualTo(dataset.get("key").asString());
        assertThat(bundle.get("access").get("rowPolicies").get(0).get("table").asString()).isEqualTo("account");
        assertThat(bundle.get("access").get("columnPolicies").get(0).get("action").asString())
                .isEqualTo("MASK_LAST4");
        assertThat(bundle.has("glossary")).isFalse();

        // The same bundle under a new workspace key and name is a copy of the workspace.
        String copyKey = unique("copy");
        String copyName = unique("Copy");
        byte[] copy = text(file).replace("\"name\" : \"" + wsName + "\"", "\"name\" : \"" + copyName + "\"")
                .replace("\"" + wsKey, "\"" + copyKey).getBytes(StandardCharsets.UTF_8);

        JsonNode plan = body(upload(mvc, admin, IMPORT, "includeMembers=true", "bundle.json", copy), 200);
        assertThat(plan.get("artifact").asString()).isEqualTo("BUNDLE");
        assertThat(plan.get("counts").get("error").asInt()).isZero();
        assertThat(plan.get("plan")).filteredOn(r -> r.get("action").asString().equals("CREATE"))
                .extracting(r -> r.get("objectType").asString())
                .containsExactly("WORKSPACE", "DATASET", "REPORT", "DASHBOARD");
        assertThat(plan.get("plan")).filteredOn(r -> r.get("objectType").asString().endsWith("POLICY"))
                .extracting(r -> r.get("action").asString()).containsOnly("UNCHANGED");
        assertThat(idOf("workspace", copyKey)).isNull();

        JsonNode applied = body(upload(mvc, admin, IMPORT, "mode=APPLY&includeMembers=true", "bundle.json", copy),
                200);
        assertThat(applied.get("applied").asBoolean()).isTrue();
        long copyWs = idOf("workspace", copyKey);
        assertThat(name(copyWs)).isEqualTo(copyName);
        Long copyDataset = idOf("bi_dataset", dataset.get("key").asString().replace(wsKey, copyKey));
        Long copyReport = idOf("bi_report", report.get("key").asString().replace(wsKey, copyKey));
        Long copyDashboard = idOf("bi_dashboard", dashboard.get("key").asString().replace(wsKey, copyKey));
        assertThat(copyDataset).isNotNull();
        JsonNode reportDetail = body(get(admin, "/api/reports/" + copyReport), 200);
        assertThat(reportDetail.get("workspaceId").asLong()).isEqualTo(copyWs);
        assertThat(reportDetail.get("version").get("datasetId").asLong()).isEqualTo(copyDataset);
        assertThat(reportDetail.get("version").get("published").asBoolean()).isTrue();
        JsonNode dashboardDetail = body(get(admin, "/api/dashboards/" + copyDashboard), 200);
        assertThat(dashboardDetail.get("version").get("layout").get("pages").get(0).get("tiles").get(0)
                .get("reportId").asLong())
                .isEqualTo(copyReport);
        assertThat(dashboardDetail.get("version").get("filters").get(0).get("appliesTo").get(0).asLong())
                .isEqualTo(copyDataset);
        JsonNode copiedDataset = body(get(admin, "/api/datasets/" + copyDataset), 200);
        assertThat(copiedDataset.get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(copiedDataset.get("calculatedFields").get(0).get("expression").asString())
                .isEqualTo("[total_amount] * 2");
        assertThat(body(get(admin, "/api/workspaces/" + copyWs), 200).get("members"))
                .extracting(m -> m.get("username").asString()).contains(memberName);

        JsonNode again = body(upload(mvc, admin, IMPORT, "mode=APPLY&includeMembers=true", "bundle.json", copy),
                200);
        assertThat(again.get("plan")).extracting(r -> r.get("action").asString()).containsOnly("UNCHANGED");

        // A changed formula is a dataset update.
        byte[] tripled = text(copy).replace("[total_amount] * 2", "[total_amount] * 3")
                .getBytes(StandardCharsets.UTF_8);
        JsonNode recalculated = body(upload(mvc, admin, IMPORT, "mode=APPLY", "bundle.json", tripled), 200);
        assertThat(recalculated.get("plan")).filteredOn(r -> r.get("objectType").asString().equals("DATASET"))
                .singleElement().satisfies(r -> {
                    assertThat(r.get("action").asString()).isEqualTo("UPDATE");
                    assertThat(r.get("changes").toString()).contains("calculatedFields");
                });
        assertThat(body(get(admin, "/api/datasets/" + copyDataset), 200).get("calculatedFields").get(0)
                .get("expression").asString()).isEqualTo("[total_amount] * 3");

        // A changed report gets a new version, not a new report.
        byte[] renamed = text(copy).replace("\"Revenue\"", "\"Revenue by status\"").getBytes(StandardCharsets.UTF_8);
        JsonNode changed = body(upload(mvc, admin, IMPORT, "mode=APPLY", "bundle.json", renamed), 200);
        assertThat(changed.get("plan")).filteredOn(r -> r.get("objectType").asString().equals("REPORT"))
                .extracting(r -> r.get("action").asString()).containsExactly("UPDATE");
        assertThat(body(get(admin, "/api/reports/" + copyReport), 200).get("latestVersionNo").asInt())
                .isEqualTo(2);
    }

    @Test
    void customSqlTablesTravelWithTheirSqlAndAreRecreatedBeforeDatasetsAndPolicies() {
        String name = unique("bundled").toLowerCase();
        long connection = platform.sql("select id from data_connection where key = 'test'").query(Long.class)
                .single();
        JsonNode created = body(post(admin, "/api/virtual-tables", Map.of("connectionId", connection, "name", name,
                "description", "North accounts", "sql", "select id, region, balance from sales.account "
                        + "-- the note\nwhere region = 'NORTH'")), 201);
        long table = created.get("catalogTableId").asLong();
        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("North"),
                "tables", List.of(Map.of("alias", "acct", "tableId", table))));
        long region = attribute(unique("region"));
        id(post(admin, "/api/access/row-policies", Map.of("tableId", table, "column", "region",
                "attributeId", region)), 201);
        String wsKey = key("workspace", workspace);

        byte[] file = download(mvc, admin, "/api/metadata/bundle/export?workspaces=" + wsKey
                + "&sections=VIRTUAL_TABLES,WORKSPACES,DATASETS,ACCESS");
        JsonNode bundle = json.readTree(file);
        assertThat(bundle.get("virtualTables")).filteredOn(v -> v.get("name").asString().equals(name))
                .singleElement().satisfies(v -> {
                    assertThat(v.get("connection").asString()).isEqualTo("test");
                    assertThat(v.get("sql").asString()).contains("-- the note").contains("'NORTH'");
                    assertThat(v.get("description").asString()).isEqualTo("North accounts");
                });
        assertThat(bundle.get("datasets").get(0).get("tables").get(0).get("schema").asString())
                .isEqualTo("easybi_virtual");
        assertThat(bundle.get("access").get("rowPolicies")).extracting(p -> p.get("table").asString())
                .contains(name);
        assertThat(text(file).toLowerCase()).doesNotContain("password", "secret");

        // Gone here, the bundle brings it back first, then the dataset copy that uses it.
        assertThat(delete(admin, "/api/virtual-tables/" + created.get("id").asLong() + "?force=true"))
                .hasStatus(204);
        String copyKey = unique("vcopy");
        byte[] copy = text(file).replace("\"" + wsKey, "\"" + copyKey).getBytes(StandardCharsets.UTF_8);
        JsonNode applied = body(upload(mvc, admin, IMPORT, "mode=APPLY", "bundle.json", copy), 200);
        assertThat(applied.get("counts").get("error").asInt()).as(applied.toString()).isZero();
        assertThat(applied.get("plan")).filteredOn(r -> r.get("action").asString().equals("CREATE"))
                .extracting(r -> r.get("objectType").asString()).startsWith("VIRTUAL_TABLE")
                .contains("WORKSPACE", "DATASET");
        JsonNode recreated = body(get(admin, "/api/virtual-tables?connectionId=" + connection), 200);
        assertThat(recreated).filteredOn(v -> v.get("name").asString().equals(name)).singleElement()
                .satisfies(v -> assertThat(v.get("catalogTableId").asLong()).isEqualTo(table));
        long copyDataset = idOf("bi_dataset", key("bi_dataset", dataset).replace(wsKey, copyKey));
        assertThat(body(get(admin, "/api/datasets/" + copyDataset), 200).toString()).contains(name);

        JsonNode again = body(upload(mvc, admin, IMPORT, "mode=APPLY", "bundle.json", copy), 200);
        assertThat(again.get("plan")).filteredOn(r -> r.get("objectType").asString().equals("VIRTUAL_TABLE"))
                .extracting(r -> r.get("action").asString()).containsOnly("UNCHANGED");
        byte[] changed = text(copy).replace("'NORTH'", "'SOUTH'").getBytes(StandardCharsets.UTF_8);
        JsonNode updated = body(upload(mvc, admin, IMPORT, "mode=APPLY", "bundle.json", changed), 200);
        assertThat(updated.get("plan")).filteredOn(r -> r.get("ref").asString().equals("test/" + name))
                .singleElement().satisfies(r -> assertThat(r.get("action").asString()).isEqualTo("UPDATE"));
        byte[] broken = text(copy).replace("from sales.account", "from sales.nothing_here")
                .getBytes(StandardCharsets.UTF_8);
        JsonNode refused = body(upload(mvc, admin, IMPORT, "", "bundle.json", broken), 200);
        assertThat(refused.get("plan")).filteredOn(r -> r.get("ref").asString().equals("test/" + name))
                .singleElement().satisfies(r -> assertThat(r.get("action").asString()).isEqualTo("ERROR"));

        MockHttpSession analyst = member("VIEWER", "ANALYST");
        assertThat(json.readTree(download(mvc, analyst, "/api/metadata/bundle/export")).has("virtualTables"))
                .isFalse();
        assertThat(mvc.get().uri("/api/metadata/bundle/export?sections=VIRTUAL_TABLES").session(analyst)
                .exchange()).hasStatus(403);
        MockHttpSession developer = member(null, "BI_DEVELOPER");
        assertThat(json.readTree(download(mvc, developer, "/api/metadata/bundle/export?sections=VIRTUAL_TABLES"))
                .get("virtualTables").toString()).contains(name);
    }

    @Test
    void missingConnectionsAndBadFilesAreReportedAndOnlyPlatformAdminsImport() {
        String wsKey = unique("ghost");
        String bundle = """
                {"format": "easybi-bundle", "version": 1,
                 "connections": [{"key": "nowhere", "type": "POSTGRES"}, {"key": "test", "type": "MYSQL"}],
                 "workspaces": [{"key": "%1$s", "name": "%1$s"}],
                 "datasets": [{"key": "%1$s.d", "workspace": "%1$s", "name": "D",
                   "tables": [{"alias": "t", "connection": "nowhere", "schema": "s", "table": "t"}],
                   "fields": []}],
                 "reports": [{"key": "%1$s.r", "workspace": "%1$s", "name": "R", "dataset": "%1$s.d",
                   "visual": {"type": "TABLE"}, "query": {"measures": [{"aggregation": "COUNT"}]}}],
                 "glossary": {"domains": [], "terms": [{"key": "%1$s_term", "name": "Ghost %1$s",
                   "definition": "Imported with a bundle", "synonyms": ["spook"]}], "mappings": []},
                 "somethingNew": true}
                """.formatted(wsKey);
        JsonNode plan = body(upload(mvc, admin, IMPORT, "mode=APPLY&skipErrors=true&asApproved=true", "b.json",
                bundle.getBytes(StandardCharsets.UTF_8)), 200);
        assertThat(plan.get("plan")).extracting(r -> r.get("objectType").asString() + ":" + r.get("action")
                .asString()).containsExactly("CONNECTION:ERROR", "CONNECTION:ERROR", "TERM:CREATE",
                "WORKSPACE:CREATE", "DATASET:ERROR", "REPORT:ERROR");
        assertThat(plan.get("plan").get(0).get("reason").asString()).contains("does not exist here")
                .contains("Get data");
        assertThat(plan.get("plan").get(1).get("reason").asString()).contains("MYSQL");
        assertThat(idOf("workspace", wsKey)).isNotNull();
        assertThat(platform.sql("select status from glossary_term where key = ?").param(wsKey + "_term")
                .query(String.class).single()).isEqualTo("APPROVED");

        assertThat(detail(upload(mvc, admin, IMPORT, "", "b.json", "{not json".getBytes()), 400))
                .contains("not a valid EasyBI bundle");
        assertThat(detail(upload(mvc, admin, IMPORT, "", "b.json", "{\"format\": \"other\"}".getBytes()), 400))
                .contains("not an EasyBI bundle");
        assertThat(detail(upload(mvc, admin, IMPORT, "", "b.json",
                "{\"format\": \"easybi-bundle\", \"version\": 99}".getBytes()), 400)).contains("version 99");

        MockHttpSession dataAdmin = member(null, "DATA_ADMIN");
        assertThat(upload(mvc, dataAdmin, IMPORT, "", "b.json", bundle.getBytes(StandardCharsets.UTF_8)))
                .hasStatus(403);
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        JsonNode visible = json.readTree(download(mvc, analyst, "/api/metadata/bundle/export"));
        assertThat(visible.has("access")).isFalse();
        assertThat(visible.get("sections")).extracting(JsonNode::asString).doesNotContain("ACCESS");
        assertThat(visible.get("workspaces")).extracting(w -> w.get("key").asString())
                .containsExactly(key("workspace", workspace));
        assertThat(visible.get("workspaces").get(0).has("members")).isFalse();
        assertThat(mvc.get().uri("/api/metadata/bundle/export?sections=ACCESS").session(analyst).exchange())
                .hasStatus(403);
        assertThat(json.readTree(download(mvc, dataAdmin, "/api/metadata/bundle/export?sections=ACCESS"))
                .has("access")).isTrue();
    }
}
