package com.easybi.ai.ask;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.ai.StubAiServer;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * The Ask agent: the model (the stub, scripted) explores the catalog with tools over several steps before it
 * answers. Covers a multi-hop question (the counted table reaches the grouped one through a table the model never
 * names), the caller's column security in every tool, the limits on steps and source queries, and corrections.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestPropertySource(properties = {"easybi.ai.agent.enabled=true", "easybi.ai.agent.max-steps=4",
        "easybi.ai.agent.max-previews=2"})
class AskAgentIT extends AiIntegrationTest {

    private long definition;
    private long execution;
    private long variable;

    @BeforeAll
    void createFixture() {
        sourceFixture.execute("""
                drop schema if exists graphagent cascade;
                create schema graphagent;
                create table graphagent.proc_def (id_ text primary key, name_ text, key_ text);
                create table graphagent.execution (id_ text primary key,
                    proc_def_id_ text references graphagent.proc_def (id_));
                create table graphagent.variable (id_ text primary key,
                    proc_inst_id_ text references graphagent.execution (id_), name_ text, secret_note text);
                create table graphagent.wf_definition (id int primary key, title text);
                insert into graphagent.proc_def values ('d1', 'Leave', 'leave'), ('d2', 'Expense', 'expense');
                insert into graphagent.execution values ('e1', 'd1'), ('e2', 'd1'), ('e3', 'd2');
                insert into graphagent.variable values ('v1', 'e1', 'amountvar', 'pin 1234'),
                    ('v2', 'e1', 'daysvar', 'pin 2345'), ('v3', 'e2', 'daysvar', null), ('v4', 'e3', 'amountvar', null);
                insert into graphagent.wf_definition values (1, 'Old workflow');
                """);
    }

    @AfterAll
    void dropFixture() {
        sourceFixture.execute("drop schema if exists graphagent cascade");
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    private void ids() {
        definition = tableId("graphagent", "proc_def");
        execution = tableId("graphagent", "execution");
        variable = tableId("graphagent", "variable");
    }

    private static String step(String note, String actions) {
        return "{\"note\": \"" + note + "\", \"actions\": [" + actions + "]}";
    }

    private static String call(String tool, String args) {
        return "{\"tool\": \"" + tool + "\", \"args\": " + args + "}";
    }

    private String variablesPerDefinition() {
        return """
                "dataset": {"name": "Variables per definition", "tables": [{"alias": "v", "tableId": %d},
                  {"alias": "d", "tableId": %d}],
                  "fields": [{"name": "definition", "tableAlias": "d", "column": "name_", "label": "Definition",
                              "role": "DIMENSION", "aggregation": "NONE"},
                             {"name": "variables", "tableAlias": "v", "column": "id_", "label": "Variables",
                              "role": "MEASURE", "aggregation": "COUNT"}]},
                 "query": {"dimensions": [{"field": "definition"}],
                           "measures": [{"field": "variables", "aggregation": "COUNT"}], "filters": [],
                           "sort": [{"field": "definition"}]}""".formatted(variable, definition);
    }

    /** The messages of each chat request (embedding requests left out), as plain text. */
    private List<List<String>> chats() {
        List<List<String>> all = new ArrayList<>();
        for (StubAiServer.Received r : STUB.received()) {
            if (r.path().endsWith("/chat/completions")) {
                List<String> messages = new ArrayList<>();
                json.readTree(r.body()).get("messages").forEach(m -> messages.add(m.get("content").asString()));
                all.add(messages);
            }
        }
        return all;
    }

    private JsonNode ask(MockHttpSession session, String question, int status) {
        return body(post(session, "/api/ai/ask", Map.of("workspaceId", workspace, "question", question)), status);
    }

    @Test
    void aMultiHopQuestionIsExploredCheckedAndAnsweredAlongVerifiedPaths() {
        ids();
        columnPolicy("graphagent", "variable", "secret_note", "HIDE");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(step("find the definition table", call("search_tables", "{\"text\": \"process definition\"}") + ", "
                + call("describe_tables", "{\"tableIds\": [%d, %d]}".formatted(variable, definition))));
        answer(step("how variables reach definitions", call("join_path",
                "{\"fromTableId\": %d, \"toTableId\": %d}".formatted(variable, definition)) + ", "
                + call("column_values", "{\"tableId\": %d, \"column\": \"name_\"}".formatted(definition))));
        answer(step("check the grain", call("preview", "{" + variablesPerDefinition() + "}")));
        answer("{\"note\": \"done\", \"final\": {" + variablesPerDefinition() + ", \"visual\": {\"type\": \"BAR\"}, "
                + "\"title\": \"Variables per definition\", \"explanation\": \"e\", \"assumptions\": []}}");

        JsonNode draft = ask(analyst, "How many variables does each process definition have?", 200);

        JsonNode tables = draft.get("proposedDataset").get("tables");
        assertThat(tables).extracting(t -> t.get("tableId").asLong()).containsExactly(variable, execution, definition);
        JsonNode agent = draft.get("agent");
        assertThat(agent.get("steps")).extracting(s -> s.get("tool").asString()).containsExactly("search_tables",
                "describe_tables", "join_path", "column_values", "preview", "FINAL");
        assertThat(agent.get("steps")).allSatisfy(s -> assertThat(s.get("ok").asBoolean()).isTrue());
        assertThat(agent.get("modelCalls").asInt()).isEqualTo(4);
        assertThat(agent.get("stopReason").asString()).isEqualTo("ANSWERED");
        assertThat(agent.get("steps").get(2).get("outcome").asString()).contains("2 step(s) via");

        List<List<String>> chats = chats();
        assertThat(chats).hasSize(4);
        // Each step sends the conversation so far; tool results come back as a data block.
        assertThat(chats.get(0).get(1)).contains("Question: How many variables").contains("search_results");
        assertThat(chats.get(1).getLast()).contains("tool_results").contains("proc_def").contains("links")
                .contains("proc_inst_id_");
        assertThat(chats.get(2).getLast()).contains("execution").contains("Leave").contains("Expense");
        assertThat(chats.get(3).getLast()).contains("\"rows\"").contains("rowCount");
        // The hidden column never reaches the model, by name or value.
        assertThat(String.join("\n", chats.stream().flatMap(List::stream).toList())).doesNotContain("secret_note")
                .doesNotContain("pin 1234");
        assertThat(countAudit("AI_AGENT_QUERY", "Variables per definition")).isEqualTo(1);

        long created = createDataset(analyst, json.convertValue(draft.get("proposedDataset"), Map.class));
        @SuppressWarnings("unchecked")
        Map<String, Object> query = new HashMap<>(json.convertValue(draft.get("query"), Map.class));
        query.put("datasetId", created);
        assertThat(rows(body(post(analyst, "/api/query", query), 200)))
                .containsExactly(List.of("Expense", "1"), List.of("Leave", "3"));
    }

    @Test
    void anAnswerNamingAnUnseenTableIsSentBackAndCorrected() {
        ids();
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        String answer = "{\"note\": \"answer\", \"final\": {" + variablesPerDefinition()
                + ", \"visual\": {\"type\": \"TABLE\"}, \"title\": \"t\", \"explanation\": \"e\", \"assumptions\": []}}";
        answer(answer);
        answer(step("look first", call("describe_tables", "{\"tableIds\": [%d, %d]}".formatted(variable,
                definition)) + ", " + call("no_such_tool", "{}")));
        answer(answer);

        JsonNode draft = ask(analyst, "zqx widgets", 200);

        JsonNode steps = draft.get("agent").get("steps");
        assertThat(steps).extracting(s -> s.get("tool").asString()).containsExactly("FINAL", "describe_tables",
                "no_such_tool", "FINAL");
        assertThat(steps.get(0).get("ok").asBoolean()).isFalse();
        assertThat(steps.get(0).get("outcome").asString()).contains("not one of the candidate tables");
        assertThat(steps.get(2).get("ok").asBoolean()).isFalse();
        assertThat(draft.get("repairRounds").asInt()).isEqualTo(1);
        assertThat(chats().get(1).getLast()).contains("could not use your final answer");
        assertThat(chats().get(2).getLast()).contains("Unknown tool");
    }

    @Test
    void sourceQueriesAreCappedAndMaskedValuesAreNeverListed() {
        ids();
        columnPolicy("graphagent", "variable", "name_", "MASK_FULL");
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        answer(step("values", call("column_values", "{\"tableId\": %d, \"column\": \"name_\"}".formatted(variable))
                + ", " + call("column_values", "{\"tableId\": %d, \"column\": \"name_\"}".formatted(definition))
                + ", " + call("column_values", "{\"tableId\": %d, \"column\": \"key_\", \"contains\": \"lea\"}"
                .formatted(definition))
                + ", " + call("column_values", "{\"tableId\": %d, \"column\": \"id_\"}".formatted(execution))));
        answer("{\"note\": \"no data\", \"final\": {\"noAnswer\": \"There is no budget data\"}}");

        String detail = detail(post(analyst, "/api/ai/ask", Map.of("workspaceId", workspace,
                "question", "Budget per variable")), 422);

        assertThat(detail).contains("cannot answer").contains("no budget data");
        String results = chats().get(1).getLast();
        assertThat(results).contains("masked").contains("Leave").contains("leave")
                .contains("No previews or value lookups are left");
        // The masked column's values are not listed; the fourth lookup is over the cap.
        assertThat(results).doesNotContain("amountvar").doesNotContain("daysvar").doesNotContain("e1");
    }

    @Test
    void preparedKnowledgeReachesTheAgentButCodeMeaningsOfMaskedColumnsDoNot() {
        ids();
        columnPolicy("graphagent", "variable", "name_", "MASK_FULL");
        platform.sql("""
                update bi_table set ai_description = 'Process definitions', ai_status = 'SUGGESTED',
                       ai_kind = 'ENTITY', ai_grain = 'One row per process definition version' where id = ?""")
                .param(definition).update();
        platform.sql("""
                update bi_column set ai_description = 'Name of the process', ai_status = 'SUGGESTED', ai_role = 'NAME'
                where table_id = ? and name = 'name_'""").param(definition).update();
        platform.sql("""
                update bi_column set ai_description = 'Process key', ai_status = 'SUGGESTED', ai_role = 'CODE',
                       ai_values = '[{"value": "leave", "meaning": "Leave request"}]'
                where table_id = ? and name = 'key_'""").param(definition).update();
        platform.sql("""
                update bi_column set ai_role = 'CODE', ai_status = 'SUGGESTED',
                       ai_values = '[{"value": "amountvar", "meaning": "An amount"}]'
                where table_id = ? and name = 'name_'""").param(variable).update();
        platform.sql("""
                insert into bi_table_profile (table_id, sample_rows, sampled, columns_total, columns_profiled, millis)
                values (?, 0, false, 3, 3, 1)""").param(definition).update();
        try {
            MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
            answer(step("look", call("describe_tables", "{\"tableIds\": [%d, %d]}".formatted(definition,
                    variable))));
            answer("{\"note\": \"no data\", \"final\": {\"noAnswer\": \"There is no budget data\"}}");

            detail(post(analyst, "/api/ai/ask", Map.of("workspaceId", workspace, "question",
                    "Leave processes per name")), 422);

            assertThat(chats().get(0).get(0)).contains("kind FACT tables record events")
                    .contains("emptyWhenProfiled");
            String results = chats().get(1).getLast();
            assertThat(results).contains("\"kind\":\"ENTITY\"")
                    .contains("One row per process definition version").contains("\"emptyWhenProfiled\":true")
                    .contains("\"draftDescriptions\":true").contains("Name of the process")
                    .contains("\"role\":\"NAME\"").contains("leave = Leave request");
            assertThat(results).as("codes of a masked column are not listed").doesNotContain("An amount")
                    .doesNotContain("amountvar");
        } finally {
            platform.sql("delete from bi_table_profile where table_id = ?").param(definition).update();
            platform.sql("""
                    update bi_table set ai_description = null, ai_status = 'NONE', ai_kind = null, ai_grain = null
                    where id = ?""").param(definition).update();
            platform.sql("""
                    update bi_column set ai_description = null, ai_status = 'NONE', ai_role = null, ai_values = null
                    where table_id in (?, ?)""").params(definition, variable).update();
        }
    }

    @Test
    void theStepLimitEndsTheLoopAndToolsAreNotRunOnceTheModelMustAnswer() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        for (int i = 0; i < 4; i++) {
            answer(step("still looking", call("search_tables", "{\"text\": \"variables " + i + "\"}")));
        }

        String detail = detail(post(analyst, "/api/ai/ask", Map.of("workspaceId", workspace,
                "question", "Variables per thing")), 422);

        assertThat(detail).contains("did not reach a valid answer");
        List<List<String>> chats = chats();
        assertThat(chats).hasSize(4);
        assertThat(chats.get(3).getLast()).contains("no tool calls left");
        assertThat(String.join("\n", chats.get(3))).doesNotContain("variables 3");
    }
}
