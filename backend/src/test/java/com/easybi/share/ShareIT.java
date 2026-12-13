package com.easybi.share;

import com.easybi.SemanticTestSupport;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Sharing one dashboard or report with people and by link: what a share opens, and everything it does not. */
class ShareIT extends SemanticTestSupport {

    private long dataset;
    private long tileReport;
    private long otherReport;
    private long dashboard;
    private String dashboardName;

    /** A published dashboard with one published report tile, plus another published report not on it. */
    private void content() {
        dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Orders"),
                "tables", List.of(Map.of("tableId", tableId("sales", "sales_order")))));
        tileReport = publishedReport(report(workspace, dataset, unique("Revenue"), "BAR"));
        otherReport = publishedReport(report(workspace, dataset, unique("Other"), "TABLE"));
        dashboardName = unique("Board");
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", dashboardName);
        body.put("layout", Map.of("tiles", List.of(Map.of("id", "a", "type", "REPORT", "reportId", tileReport,
                "x", 0, "y", 0, "w", 12, "h", 4))));
        body.put("filters", List.of());
        dashboard = id(post(admin, "/api/dashboards", body), 201);
        assertThat(post(admin, "/api/dashboards/" + dashboard + "/publish", Map.of())).hasStatus(204);
    }

    private String shareUrl(String type, long id, long userId) {
        return "/api/shares/" + type + "/" + id + "/users/" + userId;
    }

    private List<Long> ids(JsonNode list, String idField) {
        List<Long> ids = new ArrayList<>();
        list.forEach(n -> ids.add(n.get(idField).asLong()));
        return ids;
    }

    @Test
    void aViewShareOpensOnePublishedDashboardAndRunsItsTilesButNothingElse() {
        content();
        MockHttpSession outsider = member(null, "ANALYST");
        long outsiderId = userId(outsider);
        String board = "/api/dashboards/" + dashboard;
        assertThat(get(outsider, board)).hasStatus(404);
        assertThat(put(admin, shareUrl("dashboards", dashboard, outsiderId), Map.of("level", "VIEW"))).hasStatus(204);

        JsonNode detail = body(get(outsider, board), 200);
        assertThat(detail.get("myRole").asString()).isEqualTo("VIEWER");
        assertThat(detail.get("reports").get(0).get("available").asBoolean()).as("its tile's report").isTrue();
        JsonNode run = body(post(outsider, board + "/run", Map.of()), 200);
        assertThat(run.get("tiles").get(0).get("result").get("rowCount").asInt()).isEqualTo(3);
        assertThat(run.get("tiles").get(0).get("result").get("sql").isNull()).isTrue();

        assertThat(get(outsider, "/api/reports/" + tileReport)).as("the tile's report on its own").hasStatus(404);
        assertThat(post(outsider, "/api/reports/" + tileReport + "/run", Map.of())).hasStatus(404);
        assertThat(post(outsider, "/api/reports/" + tileReport + "/details", Map.of())).hasStatus(404);
        assertThat(get(outsider, "/api/reports/" + otherReport)).hasStatus(404);
        assertThat(get(outsider, "/api/datasets/" + dataset)).hasStatus(404);
        assertThat(get(outsider, "/api/datasets/" + dataset + "/fields/status/values")).hasStatus(404);
        assertThat(get(outsider, "/api/workspaces/" + workspace)).hasStatus(404);
        assertThat(body(get(outsider, "/api/dashboards?workspaceId=" + workspace), 200).toString())
                .doesNotContain(dashboardName);
        assertThat(body(get(outsider, "/api/reports?workspaceId=" + workspace), 200)).isEmpty();

        assertThat(put(outsider, board, Map.of("name", "x"))).as("VIEW cannot save").hasStatus(403);
        assertThat(get(outsider, board + "/versions")).hasStatus(403);
        assertThat(post(outsider, board + "/publish", Map.of())).hasStatus(404);
        assertThat(delete(outsider, board)).hasStatus(404);
        assertThat(post(outsider, board + "/duplicate", Map.of())).as("no copies into the workspace")
                .hasStatus(404);
        assertThat(get(outsider, "/api/shares/dashboards/" + dashboard)).as("viewers do not manage shares")
                .hasStatus(403);
        assertThat(post(outsider, "/api/shares/dashboards/" + dashboard + "/link", Map.of())).hasStatus(403);

        JsonNode library = body(get(outsider, "/api/library?tab=shared"), 200).get("items");
        assertThat(ids(library, "id")).containsExactly(dashboard);
        assertThat(body(get(outsider, "/api/library?tab=all"), 200).get("items")).hasSize(1);
        assertThat(put(outsider, "/api/favorites/dashboard/" + dashboard, Map.of())).hasStatus(204);
        JsonNode withMe = body(get(outsider, "/api/shares/with-me"), 200);
        assertThat(withMe).hasSize(1);
        assertThat(withMe.get(0).get("itemType").asString()).isEqualTo("DASHBOARD");
        assertThat(withMe.get(0).get("level").asString()).isEqualTo("VIEW");
        assertThat(withMe.get(0).get("name").asString()).isEqualTo(dashboardName);

        Map<String, Object> draft = Map.of("name", dashboardName + " draft", "layout", Map.of("tiles", List.of()),
                "filters", List.of());
        assertThat(put(admin, board, draft)).hasStatus(200);
        assertThat(body(get(outsider, board), 200).get("version").get("name").asString())
                .as("viewers keep the published version").isEqualTo(dashboardName);
        assertThat(post(admin, board + "/unpublish", Map.of())).hasStatus(204);
        assertThat(get(outsider, board)).as("nothing published, nothing shared").hasStatus(404);
        assertThat(body(get(outsider, "/api/shares/with-me"), 200)).isEmpty();
        assertThat(post(admin, board + "/publish", Map.of())).hasStatus(204);
        assertThat(get(outsider, board)).hasStatus(200);

        assertThat(delete(admin, shareUrl("dashboards", dashboard, outsiderId))).hasStatus(204);
        assertThat(get(outsider, board)).hasStatus(404);
        assertThat(delete(admin, shareUrl("dashboards", dashboard, outsiderId))).hasStatus(404);
        assertThat(countAudit("ITEM_SHARED", dashboard)).isEqualTo(1);
        assertThat(countAudit("ITEM_UNSHARED", dashboard)).isEqualTo(1);
    }

    @Test
    void rowSecurityAppliesAsTheViewerOfAShare() {
        content();
        long region = attribute(unique("status_scope"));
        rowPolicy("sales", "sales_order", "status", region);
        MockHttpSession outsider = member(null, "ANALYST");
        long outsiderId = userId(outsider);
        setValues(outsiderId, region, List.of("OPEN"));
        assertThat(put(admin, shareUrl("dashboards", dashboard, outsiderId), Map.of("level", "VIEW"))).hasStatus(204);
        assertThat(put(admin, shareUrl("reports", otherReport, outsiderId), Map.of("level", "VIEW"))).hasStatus(204);

        JsonNode run = body(post(outsider, "/api/dashboards/" + dashboard + "/run", Map.of()), 200);
        assertThat(rows(run.get("tiles").get(0).get("result"))).containsExactly(List.of("OPEN", "30.0"));
        JsonNode adminRun = body(post(admin, "/api/dashboards/" + dashboard + "/run", Map.of()), 200);
        assertThat(rows(adminRun.get("tiles").get(0).get("result"))).hasSize(3);

        columnPolicy("sales", "sales_order", "total_amount", "HIDE");
        assertThat(post(outsider, "/api/reports/" + otherReport + "/run", Map.of())).as("a hidden measure is "
                + "refused, never sent").hasStatus(403);
    }

    @Test
    void anEditShareMakesAMemberAContributorOfOneItemOnly() {
        content();
        MockHttpSession outsider = member(null, "ANALYST");
        long outsiderId = userId(outsider);
        assertThat(detail(put(admin, shareUrl("reports", tileReport, outsiderId), Map.of("level", "EDIT")), 400))
                .contains("Only members");
        assertThat(detail(put(admin, shareUrl("reports", tileReport, userId(admin)), Map.of("level", "VIEW")), 400))
                .contains("yourself");
        assertThat(put(admin, shareUrl("reports", tileReport, 999_999_999), Map.of("level", "VIEW"))).hasStatus(404);
        assertThat(put(admin, shareUrl("reports", tileReport, outsiderId), Map.of())).hasStatus(400);
        assertThat(put(admin, shareUrl("datasets", dataset, outsiderId), Map.of("level", "VIEW"))).hasStatus(400);
        assertThat(put(admin, shareUrl("reports", 999_999_999, outsiderId), Map.of("level", "VIEW"))).hasStatus(404);

        assertThat(post(admin, "/api/datasets/" + dataset + "/publish", Map.of())).as("viewers read published "
                + "datasets").hasStatus(204);
        MockHttpSession viewer = member("VIEWER", "ANALYST");
        long viewerId = userId(viewer);
        String report = "/api/reports/" + tileReport;
        assertThat(put(viewer, report, report(workspace, dataset, unique("Edited"), "BAR"))).hasStatus(403);
        assertThat(put(admin, shareUrl("reports", tileReport, viewerId), Map.of("level", "EDIT"))).hasStatus(204);
        assertThat(body(get(viewer, report), 200).get("myRole").asString()).isEqualTo("CONTRIBUTOR");
        assertThat(body(put(viewer, report, report(workspace, dataset, unique("Edited"), "BAR")), 200)
                .get("versionNo").asInt()).isEqualTo(2);
        assertThat(get(viewer, report + "/versions")).hasStatus(200);
        assertThat(post(viewer, report + "/publish", Map.of())).as("shares never publish").hasStatus(403);
        assertThat(put(viewer, "/api/reports/" + otherReport, report(workspace, dataset, unique("No"), "BAR")))
                .as("only the shared item").hasStatus(403);

        assertThat(put(viewer, shareUrl("reports", tileReport, outsiderId), Map.of("level", "VIEW")))
                .as("editors manage shares").hasStatus(204);
        JsonNode shares = body(get(viewer, "/api/shares/reports/" + tileReport), 200);
        assertThat(ids(shares.get("people"), "userId")).containsExactlyInAnyOrder(outsiderId, viewerId);
        assertThat(get(outsider, report)).hasStatus(200);

        assertThat(delete(admin, "/api/workspaces/" + workspace + "/members/" + viewerId)).hasStatus(204);
        JsonNode demoted = body(get(viewer, report), 200);
        assertThat(demoted.get("myRole").asString()).as("EDIT without membership acts as VIEW")
                .isEqualTo("VIEWER");
        assertThat(demoted.get("version").get("versionNo").asInt()).as("the published version").isEqualTo(1);
        assertThat(put(viewer, report, report(workspace, dataset, unique("Again"), "BAR"))).hasStatus(403);
        assertThat(get(viewer, "/api/shares/reports/" + tileReport)).hasStatus(403);
    }

    @Test
    void anOrganisationLinkGivesViewUntilItIsRevoked() {
        content();
        String link = "/api/shares/dashboards/" + dashboard + "/link";
        JsonNode created = body(post(admin, link, Map.of()), 201);
        String token = created.get("token").asString();
        assertThat(token).startsWith("ebl_").hasSize(47);
        assertThat(post(admin, link, Map.of())).as("one active link per item").hasStatus(409);
        assertThat(platform.sql("select token_hash from item_share_link where id = ?")
                .param(created.get("id").asLong()).query(String.class).single())
                .isEqualTo(SecretTokens.hash(token)).isNotEqualTo(token);

        MockHttpSession someone = member(null, "VIEWER");
        long someoneId = userId(someone);
        assertThat(get(someone, "/api/dashboards/" + dashboard)).hasStatus(404);
        JsonNode redeemed = body(post(someone, "/api/shares/redeem", Map.of("token", token)), 200);
        assertThat(redeemed.get("itemType").asString()).isEqualTo("DASHBOARD");
        assertThat(redeemed.get("itemId").asLong()).isEqualTo(dashboard);
        assertThat(body(post(someone, "/api/shares/redeem", Map.of("token", token)), 200)).as("idempotent")
                .isNotNull();
        assertThat(body(get(someone, "/api/dashboards/" + dashboard), 200).get("myRole").asString())
                .isEqualTo("VIEWER");

        JsonNode view = body(get(admin, "/api/shares/dashboards/" + dashboard), 200);
        assertThat(view.toString()).as("the token is shown once only").doesNotContain(token);
        assertThat(view.get("link").get("usedBy").asInt()).isEqualTo(1);
        assertThat(view.get("people").get(0).get("viaLink").asBoolean()).isTrue();
        assertThat(view.get("people").get(0).get("workspaceMember").asBoolean()).isFalse();

        assertThat(post(someone, "/api/shares/redeem", Map.of("token", "ebl_nope"))).hasStatus(404);
        assertThat(post(someone, "/api/shares/redeem", Map.of("token",
                SecretTokens.generate(SecretTokens.LINK_PREFIX)))).hasStatus(404);
        assertThat(post(someone, "/api/shares/redeem", Map.of())).hasStatus(404);

        assertThat(delete(admin, link)).hasStatus(204);
        assertThat(get(someone, "/api/dashboards/" + dashboard)).as("revoking removes the access").hasStatus(404);
        assertThat(post(someone, "/api/shares/redeem", Map.of("token", token))).hasStatus(404);
        assertThat(delete(admin, link)).hasStatus(404);
        assertThat(body(get(admin, "/api/shares/dashboards/" + dashboard), 200).get("link").isNull()).isTrue();

        long directId = someoneId;
        JsonNode second = body(post(admin, link, Map.of()), 201);
        assertThat(put(admin, shareUrl("dashboards", dashboard, directId), Map.of("level", "VIEW"))).hasStatus(204);
        assertThat(post(someone, "/api/shares/redeem", Map.of("token", second.get("token").asString())))
                .hasStatus(200);
        assertThat(delete(admin, link)).hasStatus(204);
        assertThat(get(someone, "/api/dashboards/" + dashboard)).as("a direct share outlives the link")
                .hasStatus(200);

        assertThat(countAudit("SHARE_LINK_CREATED", dashboard)).isEqualTo(2);
        assertThat(countAudit("SHARE_LINK_REVOKED", dashboard)).isEqualTo(2);
        assertThat(countAudit("SHARE_LINK_OPENED", dashboard)).isEqualTo(1);
        assertThat(platform.sql("select count(*) from audit_event where details::text like ?")
                .param("%" + token.substring(4) + "%").query(Long.class).single()).as("tokens never audited")
                .isZero();
    }

    @Test
    void sharesNeverLeakAcrossWorkspacesOrSurviveArchiving() {
        content();
        MockHttpSession otherAdmin = member(null, "ANALYST");
        long theirs = id(post(admin, "/api/workspaces", Map.of("name", unique("theirs"))), 201);
        assertThat(put(admin, "/api/workspaces/" + theirs + "/members/" + userId(otherAdmin), Map.of("role", "ADMIN")))
                .hasStatus(204);
        assertThat(get(otherAdmin, "/api/shares/dashboards/" + dashboard)).as("no probing").hasStatus(404);
        assertThat(put(otherAdmin, shareUrl("dashboards", dashboard, userId(otherAdmin)), Map.of("level", "VIEW")))
                .hasStatus(404);
        assertThat(post(otherAdmin, "/api/shares/dashboards/" + dashboard + "/link", Map.of())).hasStatus(404);

        MockHttpSession outsider = member(null, "ANALYST");
        assertThat(put(admin, shareUrl("reports", otherReport, userId(outsider)), Map.of("level", "VIEW")))
                .hasStatus(204);
        assertThat(get(outsider, "/api/reports/" + otherReport)).hasStatus(200);
        assertThat(get(outsider, "/api/dashboards/" + dashboard)).as("a report share opens no dashboard")
                .hasStatus(404);
        assertThat(delete(admin, "/api/workspaces/" + workspace)).hasStatus(204);
        assertThat(get(outsider, "/api/reports/" + otherReport)).as("archived workspace").hasStatus(404);
        assertThat(body(get(outsider, "/api/shares/with-me"), 200)).isEmpty();
        assertThat(body(get(outsider, "/api/library?tab=shared"), 200).get("items")).isEmpty();
    }
}
