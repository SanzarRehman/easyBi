package com.easybi.ai.dashboard;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiIntegrationTest;
import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import com.easybi.ai.ask.AskSaveService;
import com.easybi.ai.ask.AskService;
import com.easybi.ai.dashboard.DashboardAiApi.BuildRequest;
import com.easybi.ai.dashboard.DashboardAiApi.BuildView;
import com.easybi.ai.dashboard.DashboardAiApi.ChartSize;
import com.easybi.ai.dashboard.DashboardAiApi.PlannedChart;
import com.easybi.audit.AuditService;
import com.easybi.dashboard.DashboardService;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.report.ReportApi.VisualType;
import com.easybi.workspace.WorkspaceAccess;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Building a dashboard from one request: the plan (validated, repaired), then the build job (charts asked one by
 * one through the stub model, saved as reports, a failed chart listed with its reason, the layout), its budget,
 * cancel and retry, and who may do it.
 */
class DashboardBuildIT extends AiIntegrationTest {

    @Autowired
    private AskService ask;
    @Autowired
    private AskSaveService saves;
    @Autowired
    private DashboardService dashboards;
    @Autowired
    private AiGateway ai;
    @Autowired
    private WorkspaceAccess access;
    @Autowired
    private AuditService audit;
    @Autowired
    private JdbcClient jdbc;

    private static String plan(int charts) {
        List<String> list = new ArrayList<>();
        String[] visuals = {"KPI", "BAR", "LINE", "TABLE", "PIE", "KPI", "AREA", "COLUMN", "BAR"};
        for (int i = 0; i < charts; i++) {
            list.add("{\"question\": \"Question " + (i + 1) + "\", \"visual\": \"" + visuals[i]
                    + "\", \"size\": \"MEDIUM\"}");
        }
        return "{\"title\": \"Sales overview\", \"description\": \"Orders at a glance\", \"charts\": ["
                + String.join(", ", list) + "]}";
    }

    private static String answer(long dataset, String dimensions, String title, String visual) {
        return """
                {"datasetId": %d, "query": {"dimensions": [%s],
                  "measures": [{"field": "total_amount", "aggregation": "SUM"}], "filters": []},
                 "visual": {"type": "%s"}, "title": "%s", "explanation": "e", "assumptions": []}"""
                .formatted(dataset, dimensions, visual, title);
    }

    private static Map<String, Object> chart(String question, String visual, String size) {
        return Map.of("question", question, "visual", visual, "size", size);
    }

    private Map<String, Object> build(String name, List<Map<String, Object>> charts) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", name);
        body.put("description", "Built in a test");
        body.put("request", "Sales overview by status");
        body.put("charts", charts);
        return body;
    }

    private JsonNode awaitDone(MockHttpSession session, long buildId) throws InterruptedException {
        long until = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < until) {
            JsonNode build = body(get(session, "/api/ai/dashboards/builds/" + buildId), 200);
            if (!"RUNNING".equals(build.get("status").asString())) {
                return build;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("The build did not finish");
    }

    private static List<String> statuses(JsonNode build) {
        List<String> list = new ArrayList<>();
        build.get("charts").forEach(c -> list.add(c.get("status").asString()));
        return list;
    }

    // ---- plan -------------------------------------------------------------------------------------------------

    @Test
    void thePlanIsGroundedValidatedAndRepaired() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        String datasetName = platform.sql("select name from bi_dataset where id = ?").param(dataset)
                .query(String.class).single();
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(plan(2));
        answer(plan(5));

        JsonNode plan = body(post(analyst, "/api/ai/dashboards/plan", Map.of("workspaceId", workspace,
                "request", "Sales overview: orders by status and month")), 200);
        assertThat(plan.get("title").asString()).isEqualTo("Sales overview");
        assertThat(plan.get("charts")).hasSize(5);
        assertThat(plan.get("charts").get(0).get("visual").asString()).isEqualTo("KPI");
        assertThat(plan.get("repairRounds").asInt()).isEqualTo(1);

        List<List<String>> sent = sentMessages();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(0).get(0)).contains("between 4 and 8 charts").contains("Never write SQL");
        assertThat(sent.get(0).get(1)).startsWith("Dashboard request: Sales overview")
                .contains("<data name=\"datasets\">").contains(datasetName).contains("<data name=\"tables\">");
        assertThat(sent.get(1).get(3)).contains("between 4 and 8").contains("2 were usable");
    }

    @Test
    void viewersCannotPlanOrBuild() {
        MockHttpSession viewer = member("VIEWER", "ANALYST");
        assertThat(detail(post(viewer, "/api/ai/dashboards/plan", Map.of("workspaceId", workspace,
                "request", "Anything")), 403)).contains("edit rights");
        assertThat(detail(post(viewer, "/api/ai/dashboards/builds", build("Mine",
                List.of(chart("q", "BAR", "MEDIUM")))), 403)).contains("edit rights");
        assertThat(STUB.received()).isEmpty();
    }

    // ---- build ------------------------------------------------------------------------------------------------

    @Test
    void aBuildSavesEachChartListsTheFailedOneAndLaysOutTheDashboard() throws InterruptedException {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(answer(dataset, "{\"field\": \"status\"}", "Revenue by status", "BAR"));
        for (int i = 0; i < 3; i++) {
            answer("Sorry, no idea.");
        }
        answer(answer(dataset, "", "Total revenue", "KPI"));
        answer(answer(dataset, "{\"field\": \"order_date\", \"timeGrain\": \"MONTH\"}", "Revenue by month",
                "LINE"));

        JsonNode started = body(post(analyst, "/api/ai/dashboards/builds", build("Sales overview", List.of(
                chart("Revenue by status", "PIE", "MEDIUM"),
                chart("Something impossible", "BAR", "MEDIUM"),
                chart("Total revenue", "KPI", "SMALL"),
                chart("Revenue by month", "LINE", "LARGE")))), 202);
        assertThat(started.get("status").asString()).isEqualTo("RUNNING");
        assertThat(started.get("charts")).hasSize(4);

        JsonNode done = awaitDone(analyst, started.get("id").asLong());
        assertThat(done.get("status").asString()).isEqualTo("PARTIAL");
        assertThat(statuses(done)).containsExactly("DONE", "FAILED", "DONE", "DONE");
        JsonNode failed = done.get("charts").get(1);
        assertThat(failed.get("reason").asString()).isNotBlank();
        JsonNode first = done.get("charts").get(0);
        // The planned pie fits one dimension and one measure; the answer's dataset is used as it is.
        assertThat(first.get("tileVisual").asString()).isEqualTo("PIE");
        assertThat(first.get("datasetOutcome").asString()).isEqualTo("EXISTING");
        assertThat(first.get("reportName").asString()).isEqualTo("Revenue by status");
        assertThat(done.get("processed").asInt()).isEqualTo(4);
        assertThat(done.get("tokensUsed").asLong()).isPositive();

        long dashboardId = done.get("dashboardId").asLong();
        JsonNode dashboard = body(get(analyst, "/api/dashboards/" + dashboardId), 200);
        assertThat(dashboard.get("version").get("name").asString()).isEqualTo("Sales overview");
        JsonNode tiles = dashboard.get("version").get("layout").get("pages").get(0).get("tiles");
        assertThat(tiles).hasSize(3);
        // KPI first (full row, alone), then the pie (alone in its row, widened), then the large line.
        assertThat(tiles.get(0).get("reportId").asLong()).isEqualTo(done.get("charts").get(2).get("reportId").asLong());
        assertThat(tiles.get(0).get("y").asInt()).isZero();
        assertThat(tiles.get(0).get("h").asInt()).isEqualTo(DashboardLayout.KPI_H);
        assertThat(tiles.get(1).get("w").asInt()).isEqualTo(12);
        assertThat(tiles.get(2).get("h").asInt()).isEqualTo(DashboardLayout.FULL_H);
        JsonNode run = body(post(analyst, "/api/dashboards/" + dashboardId + "/run", Map.of()), 200);
        assertThat(run.get("tiles")).allSatisfy(t -> assertThat(t.get("error").isNull()).isTrue());
        assertThat(countAudit("AI_DASHBOARD_BUILD_FINISHED", done.get("id").asLong())).isEqualTo(1);

        // Retry the failed chart: it is built and added to the dashboard as a new version.
        answer(answer(dataset, "{\"field\": \"status\"}", "Revenue per status", "BAR"));
        JsonNode retried = body(post(analyst, "/api/ai/dashboards/builds/" + done.get("id").asLong()
                + "/charts/2/retry", Map.of()), 202);
        assertThat(retried.get("status").asString()).isEqualTo("RUNNING");
        JsonNode after = awaitDone(analyst, done.get("id").asLong());
        assertThat(after.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(after.get("dashboardId").asLong()).isEqualTo(dashboardId);
        JsonNode extended = body(get(analyst, "/api/dashboards/" + dashboardId), 200);
        assertThat(extended.get("version").get("layout").get("pages").get(0).get("tiles")).hasSize(4);
        assertThat(extended.get("latestVersionNo").asInt()).isEqualTo(2);
        assertThat(detail(post(analyst, "/api/ai/dashboards/builds/" + done.get("id").asLong()
                + "/charts/2/retry", Map.of()), 409)).contains("already");

        // The owner finds the build again in their list (a summary, without charts).
        JsonNode mine = body(get(analyst, "/api/ai/dashboards/builds"), 200);
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("id").asLong()).isEqualTo(done.get("id").asLong());
        assertThat(mine.get(0).get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(mine.get(0).get("dashboardId").asLong()).isEqualTo(dashboardId);
        assertThat(mine.get(0).get("charts")).isEmpty();

        // Builds are private to their owner.
        MockHttpSession colleague = member("CONTRIBUTOR", "ANALYST");
        assertThat(get(colleague, "/api/ai/dashboards/builds/" + done.get("id").asLong())).hasStatus(404);
        assertThat(body(get(colleague, "/api/ai/dashboards/builds"), 200)).isEmpty();
    }

    @Test
    void aProposedDatasetIsSavedOnceAndReusedByLaterCharts() throws InterruptedException {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        long order = tableId("sales", "sales_order");
        String proposal = """
                {"dataset": {"name": "Orders", "description": "d", "tables": [{"alias": "o", "tableId": %d}],
                  "fields": [{"name": "status", "tableAlias": "o", "column": "status", "role": "DIMENSION"},
                             {"name": "total_amount", "tableAlias": "o", "column": "total_amount",
                              "role": "MEASURE", "aggregation": "SUM"}]},
                 "query": {"dimensions": [], "measures": [{"field": "total_amount", "aggregation": "SUM"}],
                           "filters": []},
                 "visual": {"type": "KPI"}, "title": "Total revenue", "explanation": "e", "assumptions": []}"""
                .formatted(order);
        STUB.fallback(r -> r.path().endsWith("/embeddings") ? Reply.ok(StubAiServer.embeddings(r.body()))
                : r.body().contains("table_list") ? Reply.ok(StubAiServer.chat("{\"tableIds\": [" + order + "]}"))
                : r.body().contains("candidate_tables") ? Reply.ok(StubAiServer.chat(proposal))
                // Over the saved dataset: no dataset fits, so the proposal step runs again.
                : Reply.ok(StubAiServer.chat("{\"datasetId\": 0, \"explanation\": \"none fits\"}")));

        JsonNode started = body(post(analyst, "/api/ai/dashboards/builds", build("Orders board", List.of(
                chart("Total revenue", "KPI", "SMALL"),
                chart("Total revenue again", "KPI", "SMALL")))), 202);
        JsonNode done = awaitDone(analyst, started.get("id").asLong());
        assertThat(statuses(done)).containsExactly("DONE", "DONE");
        assertThat(done.get("charts").get(0).get("datasetOutcome").asString()).isEqualTo("CREATED");
        // The second chart proposed the same dataset in the same build: it is reused, not copied.
        assertThat(done.get("charts").get(1).get("datasetOutcome").asString()).isEqualTo("REUSED");
        assertThat(done.get("charts").get(1).get("datasetId").asLong())
                .isEqualTo(done.get("charts").get(0).get("datasetId").asLong());
        // Report names stay unique.
        assertThat(done.get("charts").get(1).get("reportName").asString()).isEqualTo("Total revenue (2)");
        assertThat(done.get("status").asString()).isEqualTo("SUCCEEDED");
    }

    @Test
    void aChartThatNeedsAnotherTableExtendsTheBuildsDatasetSoSelectionsReachEveryTile()
            throws InterruptedException {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        long order = tableId("sales", "sales_order");
        long customer = tableId("sales", "customer");
        String totals = """
                {"dataset": {"name": "Orders", "description": "d", "tables": [{"alias": "o", "tableId": %d}],
                  "fields": [{"name": "status", "tableAlias": "o", "column": "status", "role": "DIMENSION"},
                             {"name": "total_amount", "tableAlias": "o", "column": "total_amount",
                              "role": "MEASURE", "aggregation": "SUM"}]},
                 "query": {"dimensions": [], "measures": [{"field": "total_amount", "aggregation": "SUM"}],
                           "filters": []},
                 "visual": {"type": "KPI"}, "title": "Total revenue", "explanation": "e", "assumptions": []}"""
                .formatted(order);
        // The second chart names the customer's region "status", which the build's dataset already uses for the
        // order status: the merged field gets another name and the chart's query follows it.
        String byRegion = """
                {"dataset": {"name": "Orders by region", "description": "d",
                  "tables": [{"alias": "so", "tableId": %d, "parentAlias": ""},
                             {"alias": "cust", "tableId": %d, "parentAlias": "so"}],
                  "fields": [{"name": "status", "tableAlias": "cust", "column": "region", "role": "DIMENSION"},
                             {"name": "total_amount", "tableAlias": "so", "column": "total_amount",
                              "role": "MEASURE", "aggregation": "SUM"}]},
                 "query": {"dimensions": [{"field": "status"}],
                           "measures": [{"field": "total_amount", "aggregation": "SUM"}], "filters": [],
                           "sort": [{"field": "total_amount__sum", "direction": "DESC"}, {"field": "status"}]},
                 "visual": {"type": "BAR"}, "title": "Revenue by region", "explanation": "e", "assumptions": []}"""
                .formatted(order, customer);
        STUB.fallback(r -> r.path().endsWith("/embeddings") ? Reply.ok(StubAiServer.embeddings(r.body()))
                : r.body().contains("table_list")
                        ? Reply.ok(StubAiServer.chat("{\"tableIds\": [" + order + ", " + customer + "]}"))
                : r.body().contains("candidate_tables")
                        ? Reply.ok(StubAiServer.chat(r.body().contains("customer region") ? byRegion : totals))
                : Reply.ok(StubAiServer.chat("{\"datasetId\": 0, \"explanation\": \"none fits\"}")));

        JsonNode started = body(post(analyst, "/api/ai/dashboards/builds", build("Regions board", List.of(
                chart("Total revenue", "KPI", "SMALL"),
                chart("Revenue by customer region", "BAR", "MEDIUM")))), 202);
        JsonNode done = awaitDone(analyst, started.get("id").asLong());
        assertThat(statuses(done)).containsExactly("DONE", "DONE");
        JsonNode first = done.get("charts").get(0);
        JsonNode second = done.get("charts").get(1);
        assertThat(first.get("datasetOutcome").asString()).isEqualTo("CREATED");
        assertThat(first.get("datasetName").asString()).isEqualTo("Regions board data");
        assertThat(second.get("datasetOutcome").asString()).isEqualTo("EXTENDED");
        long dataset = first.get("datasetId").asLong();
        assertThat(second.get("datasetId").asLong()).isEqualTo(dataset);

        // The second chart was offered the build's dataset first, with its base table for a proposal.
        assertThat(everythingSent()).contains("share the dataset with datasetId " + dataset)
                .contains("base table sales.sales_order");

        // One dataset with both tables; the order status keeps its name, the region got a new one.
        JsonNode detail = body(get(analyst, "/api/datasets/" + dataset), 200);
        assertThat(detail.get("tables")).hasSize(2);
        List<String> fields = new ArrayList<>();
        detail.get("fields").forEach(f -> fields.add(f.get("name").asString() + ":" + f.get("column").asString()));
        assertThat(fields).containsExactly("status:status", "total_amount:total_amount", "status_2:region");
        JsonNode report = body(get(analyst, "/api/reports/" + second.get("reportId").asLong()), 200);
        JsonNode query = report.get("version").get("query");
        assertThat(query.get("datasetId").asLong()).isEqualTo(dataset);
        assertThat(query.get("dimensions").get(0).get("field").asString()).isEqualTo("status_2");
        assertThat(query.get("sort").get(1).get("field").asString()).isEqualTo("status_2");
        assertThat(query.get("sort").get(0).get("field").asString()).isEqualTo("total_amount__sum");

        // A selection on the region chart filters the revenue KPI: both read the same dataset.
        long dashboardId = done.get("dashboardId").asLong();
        JsonNode tiles = body(get(analyst, "/api/dashboards/" + dashboardId), 200).get("version").get("layout")
                .get("pages").get(0).get("tiles");
        String regionTile = null;
        for (JsonNode t : tiles) {
            if (t.get("reportId").asLong() == second.get("reportId").asLong()) {
                regionTile = t.get("id").asString();
            }
        }
        String run = "/api/dashboards/" + dashboardId + "/run";
        JsonNode all = body(post(analyst, run, Map.of()), 200);
        Map<String, Object> south = Map.of("sourceTileId", regionTile, "filters", List.of(Map.of("field",
                "status_2", "operator", "IN", "values", List.of("SOUTH"))));
        JsonNode selected = body(post(analyst, run, Map.of("crossFilters", List.of(south))), 200);
        double before = kpi(all, first.get("reportId").asLong());
        double after = kpi(selected, first.get("reportId").asLong());
        assertThat(after).isPositive().isLessThan(before);
    }

    private static double kpi(JsonNode run, long reportId) {
        for (JsonNode t : run.get("tiles")) {
            if (t.get("reportId").asLong() == reportId) {
                return t.get("result").get("rows").get(0).get(0).asDouble();
            }
        }
        throw new AssertionError("No tile for report " + reportId);
    }

    @Test
    void cancellingStopsBeforeTheNextChartAndKeepsWhatWasBuilt() throws InterruptedException {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        STUB.enqueue(new Reply(200, StubAiServer.chat(answer(dataset, "", "Total revenue", "KPI")),
                Duration.ofMillis(1500)));
        JsonNode started = body(post(analyst, "/api/ai/dashboards/builds", build("Cancelled board", List.of(
                chart("Total revenue", "KPI", "SMALL"),
                chart("Revenue by status", "BAR", "MEDIUM"),
                chart("Revenue by month", "LINE", "MEDIUM")))), 202);
        long id = started.get("id").asLong();
        // A second build while this one runs is refused.
        assertThat(detail(post(analyst, "/api/ai/dashboards/builds", build("Another",
                List.of(chart("q", "BAR", "MEDIUM")))), 409)).contains("already building");
        JsonNode cancel = body(post(analyst, "/api/ai/dashboards/builds/" + id + "/cancel", Map.of()), 200);
        assertThat(cancel.get("status").asString()).isEqualTo("RUNNING");

        JsonNode done = awaitDone(analyst, id);
        assertThat(done.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(done.get("stopReason").asString()).isEqualTo("CANCELLED");
        assertThat(statuses(done)).containsExactly("DONE", "CANCELLED", "CANCELLED");
        assertThat(done.get("dashboardId").isNull()).isFalse();
        assertThat(detail(post(analyst, "/api/ai/dashboards/builds/" + id + "/cancel", Map.of()), 409))
                .contains("not running");
        assertThat(countAudit("AI_DASHBOARD_BUILD_CANCELLED", id)).isEqualTo(1);
    }

    @Test
    void theTokenBudgetSkipsTheRemainingCharts() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        long userId = userId(analyst);
        AppUser user = platform.sql("select username from app_user where id = ?").param(userId)
                .query((rs, i) -> new AppUser(userId, rs.getString(1), rs.getString(1), "", true,
                        Set.of(Role.ANALYST))).single();
        // One token: the first chart runs, its tokens spend the budget, the rest are skipped.
        DashboardAiProperties tight = new DashboardAiProperties(null, null, 1L, null, null, null, null);
        DashboardBuildService service = new DashboardBuildService(jdbc, ask, saves, dashboards, ai, access, audit,
                tight, Runnable::run);
        answer(answer(dataset, "", "Total revenue", "KPI"));

        BuildView done = service.start(user, new BuildRequest(workspace, "Budget board", null, null, List.of(
                new PlannedChart("Total revenue", VisualType.KPI, ChartSize.SMALL),
                new PlannedChart("Revenue by status", VisualType.BAR, ChartSize.MEDIUM),
                new PlannedChart("Revenue by month", VisualType.LINE, ChartSize.MEDIUM))));
        assertThat(done.status()).isEqualTo("PARTIAL");
        assertThat(done.stopReason()).isEqualTo("TOKEN_BUDGET");
        assertThat(done.charts()).extracting(c -> c.status()).containsExactly("DONE", "SKIPPED", "SKIPPED");
        assertThat(done.charts().get(1).reason()).contains("token budget");
        assertThat(done.tokensUsed()).isEqualTo(18);
        assertThat(done.dashboardId()).isNotNull();
        assertThat(sentMessages()).hasSize(1);
    }
}
