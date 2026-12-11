package com.easybi.glossary;

import com.easybi.ai.AiIntegrationTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** The glossary with the AI assistant on (stub model only): drafting definitions and steering Ask. */
class GlossaryAiIT extends AiIntegrationTest {

    private static final String TERMS = "/api/glossary/terms";

    private long term(String name, String definition, List<String> synonyms, boolean approve) {
        long id = body(post(admin, TERMS, Map.of("name", name, "definition", definition, "synonyms", synonyms)),
                201).get("id").asLong();
        if (approve) {
            assertThat(post(admin, TERMS + "/" + id + "/submit", Map.of())).hasStatusOk();
            assertThat(post(admin, TERMS + "/" + id + "/approve", Map.of())).hasStatusOk();
        }
        return id;
    }

    private void mapTo(long term, String type, long targetId) {
        assertThat(post(admin, TERMS + "/" + term + "/mappings", Map.of("targetType", type, "targetId", targetId)))
                .hasStatusOk();
    }

    private long columnId(long tableId, String column) {
        return platform.sql("select id from bi_column where table_id = ? and name = ?").params(tableId, column)
                .query(Long.class).single();
    }

    private Map<String, Object> ask(String question) {
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("question", question);
        body.put("run", false);
        return body;
    }

    @Test
    void aiDraftsADefinitionWithoutChangingTheTerm() {
        String name = unique("Active Customer");
        long id = term(name, "TBD", List.of("Live client"), false);
        mapTo(id, "TABLE", tableId("sales", "customer"));
        answer("""
                {"definition": "A customer with at least one order in the last 12 months.",
                 "synonyms": ["Engaged customer", "live client", "%s"]}""".formatted(name));

        JsonNode draft = body(post(admin, TERMS + "/" + id + "/ai-draft", Map.of()), 200);
        assertThat(draft.get("termId").asLong()).isEqualTo(id);
        assertThat(draft.get("definition").asString()).startsWith("A customer with at least one order");
        assertThat(draft.get("synonyms")).extracting(JsonNode::asString).containsExactly("Engaged customer");
        assertThat(draft.get("model").asString()).isEqualTo("stub-model");

        String sent = sentMessages().getFirst().get(1);
        assertThat(sent).contains("<data name=\"term\">").contains(name).contains("sales.customer")
                .contains("Live client");
        assertThat(sentMessages().getFirst().get(0)).contains("glossary").contains("untrusted DATA");

        JsonNode after = body(get(admin, TERMS + "/" + id), 200);
        assertThat(after.get("status").asString()).isEqualTo("DRAFT");
        assertThat(after.get("definition").asString()).isEqualTo("TBD");
        assertThat(after.get("version").asInt()).isEqualTo(2);
        assertThat(countAudit("GLOSSARY_TERM_AI_DRAFTED", id)).isEqualTo(1);
        assertThat(platform.sql("""
                        select count(*) from audit_event where action = 'AI_REQUEST' and object_id = 'GLOSSARY_DRAFT'
                        and details ->> 'termId' = ?""").param(String.valueOf(id)).query(Long.class).single())
                .isEqualTo(1);

        assertThat(post(admin, TERMS + "/999999/ai-draft", Map.of())).hasStatus(404);
        MockHttpSession analyst = member(null, "ANALYST");
        assertThat(post(analyst, TERMS + "/" + id + "/ai-draft", Map.of())).hasStatus(403);
    }

    @Test
    void anUnreadableDraftIsA502() {
        long id = term(unique("Mystery"), "TBD", List.of(), false);
        answer("I would rather not.");
        assertThat(post(admin, TERMS + "/" + id + "/ai-draft", Map.of())).hasStatus(502);
    }

    @Test
    void askBoostsTablesAndColumnsOfApprovedTermsAndSendsTheirDefinitions() {
        String name = unique("Zorblat").replace("_", "");
        String synonym = unique("flurb").replace("_", "");
        long approved = term(name, "An account held at one of our branches.", List.of(synonym), true);
        long account = tableId("sales", "account");
        mapTo(approved, "TABLE", account);
        mapTo(approved, "COLUMN", columnId(account, "account_number"));
        long draft = term(unique("Qwibble").replace("_", ""), "Unapproved meaning", List.of(), false);
        mapTo(draft, "TABLE", tableId("sales", "customer"));

        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer("""
                {"dataset": {"name": "Accounts", "description": "Accounts by region",
                  "tables": [{"alias": "account", "tableId": %d}],
                  "fields": [{"name": "region", "tableAlias": "account", "column": "region", "label": "Region",
                              "role": "DIMENSION", "aggregation": "NONE"}]},
                 "query": {"dimensions": [{"field": "region"}], "measures": [{"aggregation": "COUNT"}],
                           "filters": []},
                 "visual": {"type": "BAR"}, "title": "Accounts per region", "explanation": "Counts accounts.",
                 "assumptions": []}""".formatted(account));

        JsonNode draftAnswer = body(post(analyst, "/api/ai/ask", ask("How many " + synonym + "s do we have?")),
                200);
        assertThat(draftAnswer.get("proposedDataset").get("tables").get(0).get("tableId").asLong())
                .isEqualTo(account);
        String message = sentMessages().getFirst().get(1);
        assertThat(message).contains("<data name=\"glossary\">").contains("An account held at one of our branches.")
                .contains("sales.account.account_number");
        String candidates = message.substring(message.indexOf("<data name=\"candidate_tables\">"));
        JsonNode tables = json.readTree(candidates.substring(candidates.indexOf('['), candidates.lastIndexOf(']')
                + 1));
        assertThat(tables.get(0).get("tableId").asLong()).as("the mapped table comes first").isEqualTo(account);
        JsonNode columns = tables.get(0).get("columns");
        assertThat(columns.findParents("glossaryTerm")).extracting(c -> c.get("name").asString())
                .as("the mapped column is marked").containsExactly("account_number");

        // An unapproved term changes nothing: no glossary block, the prompt is as before.
        STUB.reset();
        answer("""
                {"dataset": {"name": "Customers", "description": "x",
                  "tables": [{"alias": "customer", "tableId": %d}],
                  "fields": [{"name": "region", "tableAlias": "customer", "column": "region", "label": "Region",
                              "role": "DIMENSION", "aggregation": "NONE"}]},
                 "query": {"dimensions": [{"field": "region"}], "measures": [{"aggregation": "COUNT"}],
                           "filters": []},
                 "visual": {"type": "BAR"}, "title": "Customers", "explanation": "x", "assumptions": []}"""
                .formatted(tableId("sales", "customer")));
        String unapproved = body(get(admin, TERMS + "/" + draft), 200).get("name").asString();
        assertThat(post(analyst, "/api/ai/ask", ask("Customer " + unapproved + " count by region"))).hasStatusOk();
        assertThat(everythingSent()).doesNotContain("glossary").doesNotContain("Unapproved meaning");
    }

    @Test
    void askOverDatasetsAlsoGetsTheDefinitions() {
        String name = unique("Bookedvalue").replace("_", "");
        long approved = term(name, "Order totals of booked orders.", List.of(), true);
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        mapTo(approved, "DATASET", dataset);
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer("""
                {"datasetId": %d, "query": {"dimensions": [{"field": "status"}],
                 "measures": [{"field": "total_amount", "aggregation": "SUM"}], "filters": []},
                 "visual": {"type": "BAR"}, "title": "t", "explanation": "e", "assumptions": []}"""
                .formatted(dataset));
        JsonNode answerJson = body(post(analyst, "/api/ai/ask", ask(name + " by status")), 200);
        assertThat(answerJson.get("datasetId").asLong()).isEqualTo(dataset);
        assertThat(sentMessages().getFirst().get(1)).contains("Order totals of booked orders.")
                .contains("<data name=\"datasets\">");
    }
}
