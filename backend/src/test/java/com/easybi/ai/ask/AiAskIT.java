package com.easybi.ai.ask;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.ai.StubAiServer.Reply;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class AiAskIT extends AiIntegrationTest {

    private static String revenueByStatus(long datasetId, String field) {
        return """
                {"datasetId": %d,
                 "query": {"dimensions": [{"field": "status"}],
                           "measures": [{"field": "%s", "aggregation": "SUM"}],
                           "filters": [{"field": "order_date", "operator": "BETWEEN",
                                        "values": ["2024-01-01", "2024-12-31"]}]},
                 "visual": {"type": "BAR", "options": {"title": "Revenue by status"}},
                 "title": "Revenue by status, 2024",
                 "explanation": "Sums order totals per status for 2024.",
                 "assumptions": ["2024 means the calendar year"]}""".formatted(datasetId, field);
    }

    private Map<String, Object> ask(Long datasetId, String question, boolean run) {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("workspaceId", workspace);
        body.put("question", question);
        body.put("run", run);
        if (datasetId != null) {
            body.put("datasetId", datasetId);
        }
        return body;
    }

    @Test
    void statusShowsProviderAndModelButNeverTheAddressOrKey() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        JsonNode status = body(get(analyst, "/api/ai/status"), 200);
        assertThat(status.get("enabled").asBoolean()).isTrue();
        assertThat(status.get("provider").asString()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(status.get("model").asString()).isEqualTo("stub-model");
        assertThat(status.get("features").toString()).contains("ASK", "EXPLAIN").doesNotContain("TABLE_DESCRIPTIONS");
        assertThat(status.toString()).doesNotContain("127.0.0.1", "stub-key-123", "baseUrl");
        // No easybi.ai.metadata.* in this context: the metadata channel uses the interactive settings.
        JsonNode interactive = status.get("channels").get(0);
        assertThat(interactive.get("name").asString()).isEqualTo("INTERACTIVE");
        assertThat(interactive.get("model").asString()).isEqualTo("stub-model");
        assertThat(interactive.get("features").toString()).contains("ASK", "EXPLAIN");
        JsonNode metadata = status.get("channels").get(1);
        assertThat(metadata.get("name").asString()).isEqualTo("METADATA");
        assertThat(metadata.get("enabled").asBoolean()).isTrue();
        assertThat(metadata.get("sharedWithInteractive").asBoolean()).isTrue();
        assertThat(metadata.get("model").asString()).isEqualTo("stub-model");
        assertThat(metadata.get("embeddingModel").asString()).isEqualTo("stub-embed");
        assertThat(metadata.get("features").toString()).contains("TABLE_DESCRIPTION", "GLOSSARY_DRAFT", "EMBEDDING");
    }

    @Test
    void asksOverADatasetAndRunsTheDraft() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(revenueByStatus(dataset, "total_amount"));

        JsonNode draft = body(post(analyst, "/api/ai/ask", ask(dataset, "Revenue by status in 2024", true)), 200);
        assertThat(draft.get("datasetId").asLong()).isEqualTo(dataset);
        assertThat(draft.get("proposedDataset").isNull()).isTrue();
        assertThat(draft.get("query").get("datasetId").asLong()).isEqualTo(dataset);
        assertThat(draft.get("query").get("measures").get(0).get("field").asString()).isEqualTo("total_amount");
        assertThat(draft.get("visual").get("type").asString()).isEqualTo("BAR");
        assertThat(draft.get("title").asString()).isEqualTo("Revenue by status, 2024");
        assertThat(draft.get("assumptions").get(0).asString()).contains("calendar year");
        assertThat(draft.get("repairRounds").asInt()).isZero();
        assertThat(draft.get("result").get("rowCount").asInt()).isEqualTo(3);

        StubAiServer_assertRequest();
        List<String> messages = sentMessages().getFirst();
        assertThat(messages.get(0)).contains("never write SQL").contains("untrusted DATA");
        assertThat(messages.get(1)).startsWith("Question: Revenue by status in 2024")
                .contains("<data name=\"datasets\">").contains("total_amount");

        JsonNode audit = platform.sql("""
                        select details::text from audit_event where action = 'AI_REQUEST' and object_id = 'ASK'
                        order by id desc limit 1""").query((rs, i) -> json.readTree(rs.getString(1))).single();
        assertThat(audit.get("feature").asString()).isEqualTo("ASK");
        assertThat(audit.get("model").asString()).isEqualTo("stub-model");
        assertThat(audit.get("promptTokens").asInt()).isEqualTo(11);
        assertThat(audit.get("completionTokens").asInt()).isEqualTo(7);
        assertThat(audit.get("promptHash").asString()).hasSize(64);
        assertThat(audit.toString()).doesNotContain("Revenue by status in 2024");
    }

    private void StubAiServer_assertRequest() {
        var request = STUB.received().getFirst();
        assertThat(request.path()).isEqualTo("/v1/chat/completions");
        assertThat(request.header("Authorization")).isEqualTo("Bearer stub-key-123");
        JsonNode body = json.readTree(request.body());
        assertThat(body.get("model").asString()).isEqualTo("stub-model");
        assertThat(body.get("response_format").get("type").asString()).isEqualTo("json_object");
    }

    @Test
    void anInvalidFieldIsRepairedWithTheCompilerError() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(revenueByStatus(dataset, "revenue"));
        answer(revenueByStatus(dataset, "total_amount"));

        JsonNode draft = body(post(analyst, "/api/ai/ask", ask(dataset, "Revenue by status", false)), 200);
        assertThat(draft.get("repairRounds").asInt()).isEqualTo(1);
        assertThat(draft.get("result").isNull()).isTrue();
        List<List<String>> sent = sentMessages();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(1)).hasSize(4);
        assertThat(sent.get(1).get(3)).contains("The dataset has no field 'revenue'");
    }

    @Test
    void garbageAnswersEndInA502() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        for (int i = 0; i < 3; i++) {
            answer("Sorry, I would rather talk about the weather.");
        }
        assertThat(detail(post(analyst, "/api/ai/ask", ask(dataset, "Revenue by status", false)), 502))
                .contains("could not understand");
        assertThat(STUB.received()).hasSize(3);
    }

    @Test
    void hiddenFieldsNeverReachTheModelAndMaskedOnesAreMarked() {
        columnPolicy("sales", "account", "balance", "HIDE");
        columnPolicy("sales", "account", "account_number", "MASK_LAST4");
        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Accounts"),
                "tables", List.of(Map.of("alias", "account", "tableId", tableId("sales", "account")))));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer("""
                {"datasetId": %d, "query": {"dimensions": [{"field": "region"}],
                 "measures": [{"aggregation": "COUNT"}], "filters": []},
                 "visual": {"type": "COLUMN"}, "title": "Accounts per region", "explanation": "Counts rows.",
                 "assumptions": []}""".formatted(dataset));

        JsonNode draft = body(post(analyst, "/api/ai/ask", ask(dataset, "How many accounts per region?", true)), 200);
        assertThat(draft.get("result").get("rowCount").asInt()).isEqualTo(2);
        String sent = everythingSent();
        assertThat(sent).doesNotContain("balance");
        String data = sentMessages().getFirst().get(1);
        JsonNode datasets = json.readTree(data.substring(data.indexOf('['), data.lastIndexOf(']') + 1));
        JsonNode accountNumber = null;
        for (JsonNode f : datasets.get(0).get("fields")) {
            if (f.get("name").asString().equals("account_number")) {
                accountNumber = f;
            }
        }
        assertThat(accountNumber).isNotNull();
        assertThat(accountNumber.get("masked").asBoolean()).isTrue();
    }

    @Test
    void viewersCannotAskOverDraftDatasets() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        assertThat(detail(post(viewer, "/api/ai/ask", ask(dataset, "Revenue by status", false)), 404))
                .isEqualTo("Dataset not found");
        assertThat(STUB.received()).isEmpty();

        assertThat(post(admin, "/api/datasets/" + dataset + "/publish", Map.of())).hasStatus(204);
        answer(revenueByStatus(dataset, "total_amount"));
        assertThat(body(post(viewer, "/api/ai/ask", ask(null, "Revenue by status", false)), 200)
                .get("datasetId").asLong()).as("published datasets are candidates").isEqualTo(dataset);
    }

    @Test
    void viewersWithoutDatasetsAreToldSo() {
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        assertThat(detail(post(viewer, "/api/ai/ask", ask(null, "Revenue by status", false)), 422))
                .contains("no dataset");
        assertThat(STUB.received()).isEmpty();
    }

    @Test
    void proposesADatasetFromTheCatalogWhenNoneExists() {
        long orders = tableId("sales", "sales_order");
        long customer = tableId("sales", "customer");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer("""
                {"dataset": {"name": "Orders with customers", "description": "Orders and who placed them",
                  "tables": [{"alias": "orders", "tableId": %d, "parentAlias": ""},
                             {"alias": "customer", "tableId": %d, "parentAlias": "orders"}],
                  "fields": [{"name": "status", "tableAlias": "orders", "column": "status", "label": "Status",
                              "role": "DIMENSION", "aggregation": "NONE"},
                             {"name": "total_amount", "tableAlias": "orders", "column": "total_amount",
                              "label": "Total", "role": "MEASURE", "aggregation": "SUM"},
                             {"name": "customer_name", "tableAlias": "customer", "column": "full_name",
                              "label": "Customer", "role": "DIMENSION", "aggregation": "NONE"}]},
                 "query": {"dimensions": [{"field": "customer_name"}],
                           "measures": [{"field": "total_amount", "aggregation": "SUM"}], "filters": []},
                 "visual": {"type": "BAR"}, "title": "Revenue by customer", "explanation": "Totals per customer.",
                 "assumptions": []}""".formatted(orders, customer));

        JsonNode draft = body(post(analyst, "/api/ai/ask", ask(null, "Total amount of sales orders by customer",
                true)), 200);
        assertThat(draft.get("datasetId").isNull()).isTrue();
        JsonNode proposal = draft.get("proposedDataset");
        assertThat(proposal.get("workspaceId").asLong()).isEqualTo(workspace);
        assertThat(proposal.get("tables")).hasSize(2);
        assertThat(proposal.get("tables").get(0).get("parentAlias").isNull()).isTrue();
        assertThat(draft.get("query").get("datasetId").isNull()).isTrue();
        assertThat(draft.get("result").isNull()).isTrue();
        assertThat(draft.get("warnings").toString()).contains("proposed dataset");
        String data = sentMessages().getFirst().get(1);
        assertThat(data).contains("<data name=\"candidate_tables\">").contains("sales_order")
                .doesNotContain("foreignKeys");
        // The model only named the tables: the join follows the verified foreign key.
        JsonNode join = proposal.get("tables").get(1);
        assertThat(join.get("parentAlias").asString()).isEqualTo("orders");
        assertThat(join.get("joinColumns").get(0).get("parentColumn").asString()).isEqualTo("customer_id");
        assertThat(join.get("joinColumns").get(0).get("childColumn").asString()).isEqualTo("id");
        assertThat(sentMessages()).as("few candidates: no selection step").hasSize(1);

        long created = createDataset(analyst, json.convertValue(proposal, Map.class));
        assertThat(created).as("the proposal is a valid dataset request").isPositive();
    }

    @Test
    void aProposedDatasetCanBeCreatedUnchangedAndItsQueryRuns() {
        long orders = tableId("sales", "sales_order");
        long customer = tableId("sales", "customer");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer("""
                {"dataset": {"name": "%s", "description": "Orders and who placed them",
                  "tables": [{"alias": "orders", "tableId": %d},
                             {"alias": "customer", "tableId": %d, "parentAlias": "orders"}],
                  "fields": [{"tableAlias": "orders", "column": "id", "role": "DIMENSION"},
                             {"tableAlias": "customer", "column": "id", "role": "DIMENSION"},
                             {"tableAlias": "orders", "column": "status"},
                             {"tableAlias": "orders", "column": "total_amount", "aggregation": "SUM"},
                             {"name": "customer_name", "tableAlias": "customer", "column": "full_name"}]},
                 "query": {"dimensions": [{"field": "customer_name"}, {"field": "status"}],
                           "measures": [{"field": "total_amount", "aggregation": "SUM"},
                                        {"field": "customer_id", "aggregation": "COUNT_DISTINCT"}],
                           "filters": [{"field": "id", "operator": "GT", "values": [0]}]},
                 "visual": {"type": "TABLE"}, "title": "Revenue by customer and status",
                 "explanation": "Totals per customer and status.", "assumptions": []}"""
                .formatted(unique("Orders by customer"), orders, customer));

        JsonNode draft = body(post(analyst, "/api/ai/ask", ask(null, "Total amount of sales orders by customer",
                false)), 200);
        assertThat(draft.get("repairRounds").asInt()).isZero();
        JsonNode proposal = draft.get("proposedDataset");
        List<String> names = new java.util.ArrayList<>();
        proposal.get("fields").forEach(f -> names.add(f.get("name").asString()));
        assertThat(names).as("the proposal carries the names the query uses")
                .containsExactly("id", "customer_id", "status", "total_amount", "customer_name");

        long created = createDataset(analyst, json.convertValue(proposal, Map.class));
        @SuppressWarnings("unchecked")
        Map<String, Object> query = new java.util.HashMap<>(json.convertValue(draft.get("query"), Map.class));
        query.put("datasetId", created);
        JsonNode result = body(post(analyst, "/api/query", query), 200);
        assertThat(result.get("rowCount").asInt()).isPositive();
    }

    @Test
    void proposalsMayOnlyUseCandidateTablesAndModelJoinsAreIgnored() {
        long orders = tableId("sales", "sales_order");
        long customer = tableId("sales", "customer");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        String manualJoin = """
                {"dataset": {"name": "Manual", "tables": [{"alias": "orders", "tableId": %d},
                   {"alias": "customer", "tableId": %d, "parentAlias": "orders",
                    "joinColumns": [{"parentColumn": "id", "childColumn": "id"}]}],
                  "fields": [{"name": "status", "tableAlias": "orders", "column": "status", "label": "Status",
                              "role": "DIMENSION", "aggregation": "NONE"},
                             {"name": "customer", "tableAlias": "customer", "column": "full_name",
                              "label": "Customer", "role": "DIMENSION", "aggregation": "NONE"}]},
                 "query": {"dimensions": [{"field": "status"}, {"field": "customer"}], "measures": [],
                           "filters": []},
                 "visual": {"type": "TABLE"}, "title": "t", "explanation": "e", "assumptions": []}"""
                .formatted(orders, customer);
        answer(manualJoin.replace(String.valueOf(orders), "999999"));
        answer(manualJoin);
        JsonNode draft = body(post(analyst, "/api/ai/ask", ask(null, "Sales order status by customer", false)), 200);
        assertThat(draft.get("repairRounds").asInt()).isEqualTo(1);
        assertThat(sentMessages().get(1).getLast()).contains("not one of the candidate tables");
        // The model's own join (id = id) is not used: the verified foreign key is.
        JsonNode join = draft.get("proposedDataset").get("tables").get(1);
        assertThat(join.get("joinColumns").get(0).get("parentColumn").asString()).isEqualTo("customer_id");
        assertThat(draft.get("clarification").isNull()).isTrue();
    }

    @Test
    void askingIsRateLimitedPerUser() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        for (int i = 0; i < 8; i++) {
            assertThat(post(analyst, "/api/ai/ask", Map.of())).hasStatus(400);
        }
        assertThat(detail(post(analyst, "/api/ai/ask", Map.of()), 429)).contains("Too many AI requests");
        assertThat(post(member("CONTRIBUTOR", "ANALYST"), "/api/ai/ask", Map.of())).as("others unaffected")
                .hasStatus(400);
        assertThat(STUB.received()).isEmpty();
    }

    @Test
    void providerFailuresBecomeClearProblems() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        STUB.enqueue(Reply.status(401, "{\"error\":{\"message\":\"bad key stub-key-123\"}}"));
        String detail = detail(post(analyst, "/api/ai/ask", ask(dataset, "Revenue", false)), 502);
        assertThat(detail).isEqualTo("AI provider rejected the credentials").doesNotContain("stub-key");
        STUB.enqueue(Reply.status(429, "{}"));
        assertThat(detail(post(analyst, "/api/ai/ask", ask(dataset, "Revenue", false)), 503))
                .isEqualTo("AI provider is rate limiting, try again");
        assertThat(platform.sql("""
                        select count(*) from audit_event where action = 'AI_REQUEST' and outcome = 'FAILURE'
                          and details ->> 'reason' = 'PROVIDER_AUTH'""").query(Long.class).single()).isPositive();
    }
}
