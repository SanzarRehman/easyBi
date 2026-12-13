package com.easybi.ai.ask;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Saving an Ask answer in one step ({@code POST /api/ai/ask/save}): the proposed dataset and the report in one
 * transaction, reuse of a dataset saved earlier in the same conversation, and the same rights as saving them one
 * after the other.
 */
class AskSaveIT extends AiIntegrationTest {

    private Map<String, Object> proposal(String name, boolean withDate) {
        List<Map<String, Object>> fields = new java.util.ArrayList<>(List.of(
                Map.of("name", "status", "tableAlias", "o", "column", "status", "role", "DIMENSION"),
                Map.of("name", "total_amount", "tableAlias", "o", "column", "total_amount", "role", "MEASURE",
                        "aggregation", "SUM")));
        if (withDate) {
            fields.add(Map.of("name", "order_date", "tableAlias", "o", "column", "order_date", "role", "DIMENSION"));
        }
        return Map.of("workspaceId", workspace, "name", name,
                "tables", List.of(Map.of("alias", "o", "tableId", tableId("sales", "sales_order"))),
                "fields", fields);
    }

    private static Map<String, Object> revenueQuery() {
        return Map.of("dimensions", List.of(Map.of("field", "status")),
                "measures", List.of(Map.of("field", "total_amount", "aggregation", "SUM")), "filters", List.of());
    }

    private Map<String, Object> save(Map<String, Object> proposal, Long datasetId, String reportName,
                                     Long conversationId, String datasetName) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("proposedDataset", proposal);
        body.put("datasetId", datasetId);
        body.put("datasetName", datasetName);
        body.put("conversationId", conversationId);
        body.put("reportName", reportName);
        body.put("visual", Map.of("type", "BAR", "options", Map.of("v", 1)));
        body.put("query", revenueQuery());
        return body;
    }

    private long reportCount(String name) {
        return platform.sql("select count(*) from bi_report where workspace_id = ? and name = ?")
                .params(workspace, name).query(Long.class).single();
    }

    private long datasetCount() {
        return platform.sql("select count(*) from bi_dataset where workspace_id = ?").param(workspace)
                .query(Long.class).single();
    }

    @Test
    void anAnswerWithAProposedDatasetIsSavedInOneStepAndTheReportRuns() {
        sourceFixture.execute("""
                drop schema if exists aisave cascade;
                create schema aisave;
                create table aisave.zz_invoice (id int primary key, zz_region text, zz_amount numeric);
                insert into aisave.zz_invoice values (1, 'North', 10), (2, 'South', 5), (3, 'North', 2);""");
        try {
            scans.runScanNow(com.easybi.catalog.scan.ScanService.ScanType.INCREMENTAL, "test");
            long invoice = tableId("aisave", "zz_invoice");
            String proposalAnswer = """
                    {"dataset": {"name": "Invoices", "description": "d", "tables": [{"alias": "i", "tableId": %d}],
                      "fields": [{"name": "zz_region", "tableAlias": "i", "column": "zz_region", "role": "DIMENSION"},
                                 {"name": "zz_amount", "tableAlias": "i", "column": "zz_amount", "role": "MEASURE",
                                  "aggregation": "SUM"}]},
                     "query": {"dimensions": [{"field": "zz_region"}],
                               "measures": [{"field": "zz_amount", "aggregation": "SUM"}], "filters": [],
                               "sort": [{"field": "zz_region"}]},
                     "visual": {"type": "BAR"}, "title": "Invoice amount by region", "explanation": "e",
                     "assumptions": []}""".formatted(invoice);
            STUB.fallback(r -> r.path().endsWith("/embeddings") ? Reply.ok(StubAiServer.embeddings(r.body()))
                    : r.body().contains("table_list") ? Reply.ok(StubAiServer.chat("{\"tableIds\": [" + invoice + "]}"))
                    : Reply.ok(StubAiServer.chat(proposalAnswer)));
            MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
            JsonNode draft = body(post(analyst, "/api/ai/ask", Map.of("workspaceId", workspace,
                    "question", "zz_invoice zz_amount by zz_region")), 200);
            assertThat(draft.get("proposedDataset").isNull()).isFalse();

            Map<String, Object> body = new HashMap<>();
            body.put("workspaceId", workspace);
            body.put("proposedDataset", json.convertValue(draft.get("proposedDataset"), Map.class));
            body.put("datasetName", "Invoices by region");
            body.put("reportName", draft.get("title").asString());
            body.put("visual", json.convertValue(draft.get("visual"), Map.class));
            body.put("query", json.convertValue(draft.get("query"), Map.class));
            JsonNode saved = body(post(analyst, "/api/ai/ask/save", body), 201);
            assertThat(saved.get("dataset").asString()).isEqualTo("CREATED");
            assertThat(saved.get("datasetName").asString()).isEqualTo("Invoices by region");
            assertThat(saved.get("reportName").asString()).isEqualTo("Invoice amount by region");
            long reportId = saved.get("reportId").asLong();

            JsonNode result = body(post(analyst, "/api/reports/" + reportId + "/run", Map.of()), 200);
            assertThat(rows(result)).containsExactly(List.of("North", "12"), List.of("South", "5"));
            JsonNode dataset = body(get(analyst, "/api/datasets/" + saved.get("datasetId").asLong()), 200);
            assertThat(dataset.get("status").asString()).isEqualTo("DRAFT");
            assertThat(countAudit("AI_ANSWER_SAVED", reportId)).isEqualTo(1);
            assertThat(countAudit("DATASET_CREATED", saved.get("datasetId").asLong())).isEqualTo(1);
            assertThat(countAudit("REPORT_CREATED", reportId)).isEqualTo(1);
        } finally {
            sourceFixture.execute("drop schema if exists aisave cascade");
            scans.runScanNow(com.easybi.catalog.scan.ScanService.ScanType.INCREMENTAL, "test");
        }
    }

    @Test
    void theSameProposalIsReusedInItsConversationAndCreatedAgainElsewhere() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        JsonNode first = body(post(analyst, "/api/ai/ask/save",
                save(proposal("Orders AI", false), null, "Revenue one", 41L, null)), 201);
        assertThat(first.get("dataset").asString()).isEqualTo("CREATED");

        // Same tables, joins and fields, another alias and name: reused.
        Map<String, Object> renamed = new HashMap<>(proposal("Orders again", false));
        renamed.put("tables", List.of(Map.of("alias", "so", "tableId", tableId("sales", "sales_order"))));
        renamed.put("fields", List.of(
                Map.of("name", "status", "tableAlias", "so", "column", "status", "role", "DIMENSION"),
                Map.of("name", "total_amount", "tableAlias", "so", "column", "total_amount", "role", "MEASURE",
                        "aggregation", "SUM")));
        JsonNode second = body(post(analyst, "/api/ai/ask/save", save(renamed, null, "Revenue two", 41L, null)), 201);
        assertThat(second.get("dataset").asString()).isEqualTo("REUSED");
        assertThat(second.get("datasetId").asLong()).isEqualTo(first.get("datasetId").asLong());
        assertThat(second.get("datasetName").asString()).isEqualTo("Orders AI");

        // A field the saved dataset lacks: a new dataset.
        JsonNode third = body(post(analyst, "/api/ai/ask/save",
                save(proposal("Orders with dates", true), null, "Revenue three", 41L, null)), 201);
        assertThat(third.get("dataset").asString()).isEqualTo("CREATED");

        // Another conversation: not reused (the name is taken, so the user names it).
        assertThat(detail(post(analyst, "/api/ai/ask/save",
                save(proposal("Orders AI", false), null, "Revenue four", 42L, null)), 409)).contains("dataset");
        JsonNode other = body(post(analyst, "/api/ai/ask/save",
                save(proposal("Orders AI", false), null, "Revenue four", 42L, "Orders AI 2")), 201);
        assertThat(other.get("dataset").asString()).isEqualTo("CREATED");

        // Another user in the same conversation id never reuses the first user's dataset.
        MockHttpSession colleague = member("CONTRIBUTOR", "ANALYST");
        JsonNode theirs = body(post(colleague, "/api/ai/ask/save",
                save(proposal("Orders theirs", false), null, "Revenue five", 41L, null)), 201);
        assertThat(theirs.get("dataset").asString()).isEqualTo("CREATED");
        assertThat(datasetCount()).isEqualTo(4);
    }

    @Test
    void anExistingDatasetIsUsedAsItIs() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        JsonNode saved = body(post(analyst, "/api/ai/ask/save", save(null, dataset, "Revenue", null, null)), 201);
        assertThat(saved.get("dataset").asString()).isEqualTo("EXISTING");
        assertThat(saved.get("datasetId").asLong()).isEqualTo(dataset);
        assertThat(detail(post(analyst, "/api/ai/ask/save", save(proposal("X", false), dataset, "R2", null, null)),
                400)).contains("either");
    }

    @Test
    void viewersAndNonBuildersAreRefusedAndAFailedReportLeavesNoDataset() {
        MockHttpSession viewer = member("VIEWER", "ANALYST");
        assertThat(detail(post(viewer, "/api/ai/ask/save", save(proposal("V", false), null, "R", null, null)), 403))
                .contains("edit rights");
        MockHttpSession outsider = member(null, "ANALYST");
        assertThat(post(outsider, "/api/ai/ask/save", save(proposal("V", false), null, "R", null, null)).getResponse()
                .getStatus()).isIn(403, 404);
        MockHttpSession nonBuilder = member("CONTRIBUTOR", "VIEWER");
        assertThat(detail(post(nonBuilder, "/api/ai/ask/save", save(proposal("V", false), null, "R", null, null)),
                403)).contains("cannot build datasets");
        assertThat(datasetCount()).isZero();

        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        body(post(analyst, "/api/ai/ask/save", save(proposal("First", false), null, "Taken", null, null)), 201);
        // The report name is taken: the whole save is rolled back, so the second dataset is not kept.
        assertThat(post(analyst, "/api/ai/ask/save", save(proposal("Second", true), null, "Taken", null, null))
                .getResponse().getStatus()).isEqualTo(409);
        assertThat(datasetCount()).isEqualTo(1);
        assertThat(reportCount("Taken")).isEqualTo(1);
    }
}
