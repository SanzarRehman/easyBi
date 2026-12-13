package com.easybi.embed;

import com.easybi.SemanticTestSupport;
import com.easybi.share.SecretTokens;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Public embed tokens: who creates them, what an anonymous viewer gets, and every way a token stops working. */
class EmbedIT extends SemanticTestSupport {

    private static final String PORTAL = "https://portal.example.com";

    private long dataset;
    private long tileReport;
    private long dashboard;
    private String dashboardName;

    private void content() {
        dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Orders"),
                "tables", List.of(Map.of("tableId", tableId("sales", "sales_order")))));
        tileReport = publishedReport(report(workspace, dataset, unique("Revenue"), "BAR"));
        dashboardName = unique("Board");
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", dashboardName);
        body.put("layout", Map.of("tiles", List.of(Map.of("id", "a", "type", "REPORT", "reportId", tileReport,
                "x", 0, "y", 0, "w", 12, "h", 4))));
        body.put("filters", List.of(Map.of("id", "f1", "label", "Status", "field", "status", "operator", "IN",
                "values", List.of())));
        dashboard = id(post(admin, "/api/dashboards", body), 201);
        assertThat(post(admin, "/api/dashboards/" + dashboard + "/publish", Map.of())).hasStatus(204);
    }

    private JsonNode create(MockHttpSession session, String type, long id, Map<String, Object> extra) {
        Map<String, Object> body = new HashMap<>(Map.of("itemType", type, "itemId", id));
        body.putAll(extra);
        return body(post(session, "/api/embed/tokens", body), 201);
    }

    private MvcTestResult anonGet(String uri, String token) {
        return token == null ? mvc.get().uri(uri).exchange()
                : mvc.get().uri(uri).header(PublicEmbedController.TOKEN_HEADER, token).exchange();
    }

    /** No session and no CSRF token: an anonymous page in someone else's site. */
    private MvcTestResult anonPost(String uri, String token, Object body) {
        return mvc.post().uri(uri).header(PublicEmbedController.TOKEN_HEADER, token)
                .contentType(MediaType.APPLICATION_JSON).content(toJson(body)).exchange();
    }

    private String framePolicy(String originalUri) {
        MvcTestResult r = mvc.get().uri("/api/embed/frame-policy").header("X-Original-URI", originalUri).exchange();
        assertThat(r).hasStatus(204);
        return r.getResponse().getHeader("X-Embed-Frame-Ancestors");
    }

    @Test
    void anAnonymousViewerSeesThePublishedDashboardAsItsCreatorWould() {
        content();
        long scope = attribute(unique("status_scope"));
        rowPolicy("sales", "sales_order", "status", scope);
        MockHttpSession creator = member("ADMIN", "ANALYST");
        long creatorId = userId(creator);
        setValues(creatorId, scope, List.of("OPEN", "COMPLETED"));

        JsonNode created = create(creator, "DASHBOARD", dashboard, Map.of("label", "Intranet",
                "allowedOrigins", List.of(PORTAL + "/", "https://*.example.org")));
        String token = created.get("token").asString();
        assertThat(token).startsWith("ebe_");
        assertThat(created.get("view").get("status").asString()).isEqualTo("ACTIVE");
        assertThat(created.get("view").get("allowedOrigins").toString()).contains(PORTAL + "\"");
        assertThat(platform.sql("select token_hash from embed_token where id = ?")
                .param(created.get("view").get("id").asLong()).query(String.class).single())
                .isEqualTo(SecretTokens.hash(token));

        String detailUri = "/api/embed/public/dashboards/" + dashboard;
        MvcTestResult detail = anonGet(detailUri, token);
        assertThat(detail).hasStatus(200);
        assertThat(detail.getResponse().getHeader("Content-Security-Policy"))
                .isEqualTo("default-src 'none'; frame-ancestors " + PORTAL + " https://*.example.org");
        assertThat(detail.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(detail.getResponse().getHeader("X-Frame-Options")).isNull();
        assertThat(detail.getResponse().getHeader("Set-Cookie")).as("no session").isNull();
        assertThat(detail.getRequest().getSession(false)).isNull();
        JsonNode dash = json.readTree(detail.getResponse().getContentAsByteArray());
        assertThat(dash.get("name").asString()).isEqualTo(dashboardName);
        assertThat(dash.has("createdBy")).as("no people or workspace details").isFalse();
        assertThat(dash.get("reports").get(0).get("available").asBoolean()).isTrue();
        List<String> fields = new ArrayList<>();
        dash.get("fields").forEach(f -> fields.add(f.get("name").asString()));
        assertThat(fields).contains("status", "total_amount");

        JsonNode run = body(anonPost(detailUri + "/run", token, Map.of()), 200);
        JsonNode result = run.get("tiles").get(0).get("result");
        assertThat(rows(result)).as("the creator's row security").extracting(r -> r.getFirst())
                .containsExactlyInAnyOrder("COMPLETED", "OPEN");
        assertThat(result.get("sql").isNull()).isTrue();
        assertThat(result.get("appliedSecurity").get("rowFilters")).as("which policies apply stays private")
                .isEmpty();
        JsonNode filtered = body(anonPost(detailUri + "/run", token, Map.of("filters", List.of(Map.of("id", "f1",
                "field", "status", "operator", "IN", "values", List.of("OPEN"))), "crossFilters", List.of(),
                "version", "LATEST")), 200);
        assertThat(rows(filtered.get("tiles").get(0).get("result"))).hasSize(1);

        Map<String, Object> draft = Map.of("name", dashboardName + " draft", "layout", Map.of("tiles", List.of()),
                "filters", List.of());
        assertThat(put(admin, "/api/dashboards/" + dashboard, draft)).hasStatus(200);
        assertThat(body(anonGet(detailUri, token), 200).get("name").asString()).as("drafts never show")
                .isEqualTo(dashboardName);

        assertThat(framePolicy("/embed/dashboards/" + dashboard + "?token=" + token))
                .isEqualTo(PORTAL + " https://*.example.org");
        assertThat(framePolicy("/embed/dashboards/" + dashboard)).as("SECURE embed").isEqualTo("'self'");
        assertThat(framePolicy("/embed/dashboards/" + (dashboard + 1) + "?token=" + token)).isEqualTo("'none'");
        assertThat(framePolicy("/embed/reports/" + dashboard + "?token=" + token)).isEqualTo("'none'");

        JsonNode tokens = body(get(creator, "/api/embed/tokens?type=dashboards&id=" + dashboard), 200);
        assertThat(tokens.get(0).get("useCount").asLong()).isEqualTo(4);
        assertThat(tokens.toString()).doesNotContain(token);
        assertThat(platform.sql("select count(*) from audit_event where actor = ? and action = 'DASHBOARD_RUN'")
                .param("embed-token:" + created.get("view").get("id").asLong()).query(Long.class).single())
                .isEqualTo(2);
        assertThat(countAudit("EMBED_TOKEN_CREATED", dashboard)).isEqualTo(1);
        assertThat(platform.sql("select count(*) from audit_event where details::text like ?")
                .param("%" + token.substring(4) + "%").query(Long.class).single()).isZero();
    }

    @Test
    void aTokenWorksOnlyForItsItemAndNeverWithoutIt() {
        content();
        String token = create(admin, "DASHBOARD", dashboard, Map.of()).get("token").asString();
        String uri = "/api/embed/public/dashboards/" + dashboard;
        MvcTestResult missing = anonGet(uri, null);
        assertThat(missing).hasStatus(404);
        assertThat(missing.getResponse().getHeader("Content-Security-Policy")).contains("frame-ancestors 'none'");
        assertThat(anonGet(uri, "ebe_nope")).hasStatus(404);
        assertThat(anonGet(uri, SecretTokens.generate(SecretTokens.EMBED_PREFIX))).hasStatus(404);
        assertThat(anonGet(uri, token.replace("ebe_", "ebl_"))).hasStatus(404);
        assertThat(anonGet("/api/embed/public/dashboards/" + (dashboard + 1), token)).as("another item")
                .hasStatus(404);
        assertThat(anonGet("/api/embed/public/reports/" + tileReport, token)).as("its tile's report on its own")
                .hasStatus(404);
        assertThat(anonPost("/api/embed/public/reports/" + tileReport + "/run", token, Map.of())).hasStatus(404);
        assertThat(mvc.get().uri(uri).session(admin).exchange()).as("a session is no token").hasStatus(404);
        MvcTestResult open = anonGet(uri, token);
        assertThat(open).hasStatus(200);
        assertThat(open.getResponse().getHeader("Content-Security-Policy")).as("no origins: any site")
                .isEqualTo("default-src 'none'; frame-ancestors *");

        MvcTestResult app = get(admin, "/api/dashboards/" + dashboard);
        assertThat(app.getResponse().getHeader("X-Frame-Options")).as("the app is never framed").isEqualTo("DENY");
        assertThat(app.getResponse().getHeader("Content-Security-Policy")).contains("frame-ancestors 'none'");
        assertThat(mvc.get().uri("/api/dashboards/" + dashboard).header(PublicEmbedController.TOKEN_HEADER, token)
                .exchange()).as("a token opens no app endpoint").hasStatus(401);
        assertThat(mvc.get().uri("/api/embed/tokens").exchange()).hasStatus(401);
    }

    @Test
    void tokensStopWhenRevokedExpiredOrTheCreatorLosesAccess() {
        content();
        MockHttpSession creator = member("ADMIN", "ANALYST");
        long creatorId = userId(creator);
        JsonNode created = create(creator, "DASHBOARD", dashboard, Map.of());
        String token = created.get("token").asString();
        long tokenId = created.get("view").get("id").asLong();
        String uri = "/api/embed/public/dashboards/" + dashboard;
        assertThat(anonGet(uri, token)).hasStatus(200);

        String member = "/api/workspaces/" + workspace + "/members/" + creatorId;
        assertThat(put(admin, member, Map.of("role", "VIEWER"))).hasStatus(204);
        assertThat(anonGet(uri, token)).as("creator no longer a workspace administrator").hasStatus(404);
        assertThat(put(admin, member, Map.of("role", "ADMIN"))).hasStatus(204);
        assertThat(anonGet(uri, token)).hasStatus(200);
        assertThat(post(admin, "/api/dashboards/" + dashboard + "/unpublish", Map.of())).hasStatus(204);
        assertThat(anonGet(uri, token)).as("nothing published").hasStatus(404);
        assertThat(post(admin, "/api/dashboards/" + dashboard + "/publish", Map.of())).hasStatus(204);
        assertThat(put(admin, "/api/admin/users/" + creatorId + "/enabled", Map.of("enabled", false)))
                .hasStatus(204);
        assertThat(anonGet(uri, token)).as("creator disabled").hasStatus(404);
        assertThat(put(admin, "/api/admin/users/" + creatorId + "/enabled", Map.of("enabled", true)))
                .hasStatus(204);
        assertThat(anonGet(uri, token)).hasStatus(200);

        MockHttpSession contributor = member("CONTRIBUTOR", "ANALYST");
        assertThat(delete(contributor, "/api/embed/tokens/" + tokenId)).hasStatus(404);
        assertThat(anonGet(uri, token)).hasStatus(200);
        assertThat(delete(admin, "/api/embed/tokens/" + tokenId)).as("platform administrators revoke any")
                .hasStatus(204);
        assertThat(anonGet(uri, token)).as("revoked").hasStatus(404);
        assertThat(delete(creator, "/api/embed/tokens/" + tokenId)).as("idempotent").hasStatus(204);
        assertThat(delete(admin, "/api/embed/tokens/999999999")).hasStatus(404);
        assertThat(countAudit("EMBED_TOKEN_REVOKED", dashboard)).isEqualTo(1);
        JsonNode list = body(get(creator, "/api/embed/tokens?type=dashboards&id=" + dashboard), 200);
        assertThat(list.get(0).get("status").asString()).isEqualTo("REVOKED");
        assertThat(list.get(0).get("revokedBy").asString()).isEqualTo("admin");

        String shortLived = create(admin, "DASHBOARD", dashboard, Map.of("expiresInDays", 1)).get("token")
                .asString();
        assertThat(anonGet(uri, shortLived)).hasStatus(200);
        testClock.advance(Duration.ofDays(2));
        assertThat(anonGet(uri, shortLived)).as("expired").hasStatus(404);
        assertThat(body(get(admin, "/api/embed/tokens?type=dashboards&id=" + dashboard), 200).get(0).get("status")
                .asString()).isEqualTo("EXPIRED");
    }

    @Test
    void onlyWorkspaceAdministratorsCreateTokensForPublishedItems() {
        content();
        MockHttpSession contributor = member("CONTRIBUTOR", "ANALYST");
        MockHttpSession outsider = member(null, "ANALYST");
        Map<String, Object> body = Map.of("itemType", "DASHBOARD", "itemId", dashboard);
        assertThat(post(contributor, "/api/embed/tokens", body)).hasStatus(403);
        assertThat(post(outsider, "/api/embed/tokens", body)).hasStatus(404);
        assertThat(get(contributor, "/api/embed/tokens?type=dashboards&id=" + dashboard)).hasStatus(403);
        assertThat(get(contributor, "/api/embed/tokens")).as("the full list is for platform admins").hasStatus(403);
        assertThat(get(admin, "/api/embed/tokens?type=dashboards")).hasStatus(400);

        long draft = id(post(admin, "/api/reports", report(workspace, dataset, unique("Draft"), "BAR")), 201);
        assertThat(detail(post(admin, "/api/embed/tokens", Map.of("itemType", "REPORT", "itemId", draft)), 409))
                .contains("Publish");
        assertThat(post(admin, "/api/embed/tokens", Map.of("itemType", "DASHBOARD"))).hasStatus(400);
        assertThat(post(admin, "/api/embed/tokens", Map.of("itemType", "REPORT", "itemId", 999_999_999)))
                .hasStatus(404);
        assertThat(detail(post(admin, "/api/embed/tokens", Map.of("itemType", "DASHBOARD", "itemId", dashboard,
                "expiresInDays", 366)), 400)).contains("1 to 365");
        assertThat(post(admin, "/api/embed/tokens", Map.of("itemType", "DASHBOARD", "itemId", dashboard,
                "expiresInDays", 0))).hasStatus(400);
        assertThat(detail(post(admin, "/api/embed/tokens", Map.of("itemType", "DASHBOARD", "itemId", dashboard,
                "allowedOrigins", List.of("https://x.com; script-src *"))), 400)).contains("not a web origin");
        assertThat(post(admin, "/api/embed/tokens", Map.of("itemType", "DASHBOARD", "itemId", dashboard,
                "label", "x".repeat(201)))).hasStatus(400);

        JsonNode created = create(admin, "DASHBOARD", dashboard, Map.of());
        long days = Duration.between(java.time.OffsetDateTime.now(),
                java.time.OffsetDateTime.parse(created.get("view").get("expiresAt").asString())).toDays();
        assertThat(days).as("30 days by default").isBetween(29L, 30L);
        assertThat(body(get(admin, "/api/embed/tokens"), 200).toString()).contains(dashboardName);
        JsonNode config = body(get(contributor, "/api/embed/config"), 200);
        assertThat(config.get("publicEnabled").asBoolean()).isTrue();
        assertThat(config.get("maxExpiryDays").asInt()).isEqualTo(365);
    }

    @Test
    void aPublicReportEmbedRunsWithFiltersAndTheCreatorsColumnSecurity() {
        content();
        columnPolicy("sales", "sales_order", "customer_id", "HIDE");
        MockHttpSession creator = member("ADMIN", "ANALYST");
        String token = create(creator, "REPORT", tileReport, Map.of()).get("token").asString();
        String uri = "/api/embed/public/reports/" + tileReport;

        JsonNode report = body(anonGet(uri, token), 200);
        assertThat(report.get("visual").get("type").asString()).isEqualTo("BAR");
        List<String> fields = new ArrayList<>();
        report.get("fields").forEach(f -> fields.add(f.get("name").asString()));
        assertThat(fields).contains("status").doesNotContain("customer_id");

        JsonNode all = body(anonPost(uri + "/run", token, Map.of()), 200);
        assertThat(all.get("sql").isNull()).isTrue();
        assertThat(rows(all)).hasSize(3);
        JsonNode completed = body(anonPost(uri + "/run", token, Map.of("filters", List.of(Map.of("field", "status",
                "operator", "IN", "values", List.of("COMPLETED")), Map.of("field", "customer_id", "operator", "EQ",
                "values", List.of(2))))), 200);
        assertThat(rows(completed)).hasSize(1);
        assertThat(completed.get("warnings").toString()).contains("customer_id");
        assertThat(anonPost(uri + "/run", token, Map.of("filters", List.of(Map.of("field", "Bad Field",
                "operator", "EQ", "values", List.of("x")))))).hasStatus(400);
        assertThat(anonPost(uri + "/run", token, Map.of("drill", Map.of("field", "status", "timeGrain", "DAY"))))
                .as("drill goes through the token endpoint and its checks").hasStatus(400);
        assertThat(anonPost(uri + "/details", token, Map.of())).as("no row details on public embeds")
                .hasStatus(404);
    }
}
