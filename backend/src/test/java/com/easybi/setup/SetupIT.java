package com.easybi.setup;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** The setup flow's status on a fixture schema, step by step, and who may read it. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SetupIT extends AiIntegrationTest {

    @BeforeAll
    void createFixture() {
        sourceFixture.execute("""
                drop schema if exists graphsetup cascade;
                drop schema if exists setupout cascade;
                create schema graphsetup;
                create table graphsetup.account (id int primary key, name text);
                create table graphsetup.payment (id int primary key,
                    account_id int references graphsetup.account (id),
                    payer_id int references graphsetup.account (id), amount numeric);
                create table graphsetup.memo (id int primary key, note text);
                insert into graphsetup.account values (1, 'Ada');
                create schema setupout;
                create table setupout.thing (id int primary key, label text);
                """);
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    @AfterAll
    void dropFixture() {
        platform.sql("delete from glossary_term where key like 'setupit.%'").update();
        platform.sql("delete from knowledge_join_preference where table_a in (select id from bi_table where "
                + "schema_id = ?) or table_b in (select id from bi_table where schema_id = ?)")
                .params(schemaId("graphsetup"), schemaId("graphsetup")).update();
        platform.sql("delete from ask_clarification where question = 'setup it question'").update();
        platform.sql("delete from bi_ai_description_job where schema_id = ?").param(schemaId("graphsetup")).update();
        sourceFixture.execute("drop schema if exists graphsetup cascade; drop schema if exists setupout cascade");
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    private long schemaId(String name) {
        return platform.sql("select id from bi_schema where name = ? and source_id = 'test'").param(name)
                .query(Long.class).single();
    }

    private long connectionId() {
        return platform.sql("select id from data_connection where key = 'test'").query(Long.class).single();
    }

    private MockHttpSession as(String role) {
        String name = unique("setup");
        createUser(admin, name, role);
        return login(name, TEST_PASSWORD);
    }

    private JsonNode status(MockHttpSession session, long schema) {
        return body(get(session, "/api/setup/status?connection=" + connectionId() + "&schema=" + schema), 200);
    }

    private static JsonNode step(JsonNode status, String id) {
        for (JsonNode s : status.get("steps")) {
            if (s.get("id").asString().equals(id)) {
                return s;
            }
        }
        throw new AssertionError("no step " + id);
    }

    private static String state(JsonNode status, String id) {
        return step(status, id).get("state").asString();
    }

    private void resetDescriptions(long schema) {
        platform.sql("update bi_table set ai_description = null, ai_status = 'NONE' where schema_id = ?")
                .param(schema).update();
        platform.sql("""
                update bi_column set ai_description = null, ai_status = 'NONE'
                where table_id in (select id from bi_table where schema_id = ?)""").param(schema).update();
    }

    @Test
    void onlyStewardsAndAdministratorsReadTheFlow() {
        MockHttpSession analyst = as("ANALYST");
        assertThat(get(analyst, "/api/setup/connections")).hasStatus(403);
        assertThat(get(analyst, "/api/setup/status?connection=" + connectionId())).hasStatus(403);

        MockHttpSession steward = as("DATA_STEWARD");
        JsonNode overview = body(get(steward, "/api/setup/connections"), 200);
        assertThat(overview.get("permissions").get("canManage").asBoolean()).isFalse();
        assertThat(overview.get("permissions").get("canConfigureAi").asBoolean()).isFalse();
        assertThat(overview.get("ai").get("describe").asBoolean()).as("the AI is on in these tests").isTrue();
        JsonNode test = null;
        for (JsonNode c : overview.get("connections")) {
            if (c.get("connection").get("key").asString().equals("test")) {
                test = c;
            }
        }
        assertThat(test).isNotNull();
        assertThat(test.get("connection").get("imported").asBoolean()).isFalse();
        assertThat(test.get("lastScan").get("status").asString()).isEqualTo("SUCCEEDED");
        Map<String, JsonNode> schemas = new HashMap<>();
        test.get("schemas").forEach(s -> schemas.put(s.get("name").asString(), s));
        assertThat(schemas.get("graphsetup").get("tables").asInt()).isEqualTo(3);
        assertThat(schemas.get("graphsetup").get("inScope").asBoolean()).isTrue();
        assertThat(schemas.get("graphsetup").get("requiredTotal").asInt()).isEqualTo(5);
        assertThat(schemas.get("setupout").get("inScope").asBoolean()).isFalse();
        assertThat(schemas.get("setupout").get("requiredTotal").asInt()).isEqualTo(4);

        assertThat(body(get(as("DATA_ADMIN"), "/api/setup/connections"), 200).get("permissions")
                .get("canManage").asBoolean()).isTrue();
        assertThat(body(get(admin, "/api/setup/connections"), 200).get("permissions").get("canConfigureAi")
                .asBoolean()).isTrue();
    }

    @Test
    void stepsFollowTheSchemaFromScannedToReady() {
        long schema = schemaId("graphsetup");
        resetDescriptions(schema);
        MockHttpSession steward = as("DATA_STEWARD");
        long account = tableId("graphsetup", "account");
        long payment = tableId("graphsetup", "payment");

        JsonNode scanned = status(steward, schema);
        assertThat(scanned.get("connection").get("key").asString()).isEqualTo("test");
        assertThat(scanned.get("schema").get("name").asString()).isEqualTo("graphsetup");
        assertThat(scanned.get("schemas").size()).isGreaterThanOrEqualTo(2);
        assertThat(state(scanned, "CONNECT")).isEqualTo("DONE");
        assertThat(state(scanned, "SCAN")).isEqualTo("DONE");
        assertThat(step(scanned, "SCAN").get("message").asString()).contains("3 tables", "2 declared foreign keys");
        assertThat(scanned.get("detail").get("foreignKeys").asInt()).isEqualTo(2);
        assertThat(scanned.get("detail").get("columns").asInt()).isEqualTo(8);
        assertThat(state(scanned, "DESCRIBE")).isEqualTo("NOT_STARTED");
        assertThat(state(scanned, "REVIEW")).isEqualTo("NOT_STARTED");
        assertThat(scanned.get("detail").get("joinsVerified").asInt()).isEqualTo(2);
        assertThat(scanned.get("detail").get("joinsPending").asInt()).isZero();
        assertThat(state(scanned, "RELATIONSHIPS")).isEqualTo("DONE");
        assertThat(state(scanned, "TERMS")).isEqualTo("NOT_STARTED");
        assertThat(step(scanned, "TERMS").get("optional").asBoolean()).isTrue();
        assertThat(state(scanned, "READY")).isEqualTo("NOT_STARTED");
        assertThat(scanned.get("next").asString()).isEqualTo("DESCRIBE");
        assertThat(scanned.get("ready").asBoolean()).isFalse();
        assertThat(scanned.get("requiredDone").asInt()).isEqualTo(3);
        assertThat(scanned.get("describeJob").isNull()).isTrue();

        // Two tables drafted by the AI: one still missing, two waiting for review.
        platform.sql("""
                update bi_table set ai_description = 'Draft', ai_status = 'SUGGESTED' where id in (?, ?)""")
                .params(account, payment).update();
        JsonNode drafted = status(steward, schema);
        assertThat(state(drafted, "DESCRIBE")).isEqualTo("ATTENTION");
        assertThat(step(drafted, "DESCRIBE").get("message").asString()).contains("1 of 3 tables");
        assertThat(state(drafted, "REVIEW")).isEqualTo("ATTENTION");
        assertThat(drafted.get("detail").get("tableDrafts").asInt()).isEqualTo(2);
        assertThat(drafted.get("detail").get("missing").asInt()).isEqualTo(1);

        // A description job runs for the schema: the step shows its progress, and so does the overview.
        long job = platform.sql("""
                insert into bi_ai_description_job (schema_id, status, triggered_by, total_tables, processed)
                values (?, 'RUNNING', 'test', 1, 0) returning id""").param(schema).query(Long.class).single();
        try {
            JsonNode running = status(steward, schema);
            assertThat(state(running, "DESCRIBE")).isEqualTo("IN_PROGRESS");
            assertThat(running.get("describeJob").get("id").asLong()).isEqualTo(job);
            assertThat(running.get("describeJob").get("totalTables").asInt()).isEqualTo(1);
            assertThat(running.get("otherDescribeJobRunning").asBoolean()).isFalse();
            JsonNode other = status(steward, schemaId("setupout"));
            assertThat(other.get("otherDescribeJobRunning").asBoolean()).isTrue();
        } finally {
            platform.sql("update bi_ai_description_job set status = 'SUCCEEDED', finished_at = now() where id = ?")
                    .param(job).update();
        }

        // Everything described and reviewed: the required steps are done.
        platform.sql("""
                update bi_table set ai_description = 'Reviewed', ai_status = 'APPROVED' where schema_id = ?""")
                .param(schema).update();
        platform.sql("""
                update bi_column set ai_description = 'Reviewed', ai_status = 'APPROVED'
                where table_id in (select id from bi_table where schema_id = ?)""").param(schema).update();
        JsonNode reviewed = status(steward, schema);
        assertThat(state(reviewed, "DESCRIBE")).isEqualTo("DONE");
        assertThat(state(reviewed, "REVIEW")).isEqualTo("DONE");
        assertThat(state(reviewed, "READY")).isEqualTo("DONE");
        assertThat(reviewed.get("ready").asBoolean()).isTrue();
        assertThat(reviewed.get("next").asString()).isEqualTo("READY");
        assertThat(reviewed.get("requiredDone").asInt()).isEqualTo(5);
        assertThat(reviewed.get("schema").get("ready").asBoolean()).isTrue();
        assertThat(reviewed.get("detail").get("score").asInt()).isPositive();

        // Ask had to ask which way payment joins account: needs a preferred path.
        List<Long> keys = platform.sql("""
                select id from bi_relationship where source_table_id = ? and target_table_id = ?
                and discovery_method = 'DATABASE_CONSTRAINT' order by id""").params(payment, account)
                .query(Long.class).list();
        assertThat(keys).hasSize(2);
        long owner = userId(admin);
        platform.sql("""
                insert into ask_clarification (owner_id, workspace_id, question, prompt, options, paths)
                values (?, ?, 'setup it question', 'Which account?', cast(? as jsonb), cast(? as jsonb))""")
                .params(owner, workspace, "[\"By account\", \"By payer\"]",
                        "[[" + keys.get(0) + "], [" + keys.get(1) + "]]").update();
        JsonNode ambiguous = status(steward, schema);
        assertThat(state(ambiguous, "RELATIONSHIPS")).isEqualTo("ATTENTION");
        assertThat(ambiguous.get("detail").get("ambiguitiesOpen").asInt()).isEqualTo(1);
        assertThat(ambiguous.get("ready").asBoolean()).isFalse();
        assertThat(ambiguous.get("next").asString()).isEqualTo("RELATIONSHIPS");
        assertThat(overviewSchema(steward, "graphsetup").get("next").asString()).isEqualTo("RELATIONSHIPS");

        platform.sql("""
                insert into knowledge_join_preference (table_a, table_b, relationship_ids, description, created_by)
                values (?, ?, ?, 'By account', 'test')""")
                .params(Math.min(account, payment), Math.max(account, payment), new Long[] {keys.get(0)}).update();
        JsonNode preferred = status(steward, schema);
        assertThat(state(preferred, "RELATIONSHIPS")).isEqualTo("DONE");
        assertThat(preferred.get("detail").get("ambiguitiesOpen").asInt()).isZero();
        assertThat(preferred.get("detail").get("ambiguitiesResolved").asInt()).isEqualTo(1);
        assertThat(preferred.get("detail").get("preferredPaths").asInt()).isEqualTo(1);
        assertThat(overviewSchema(steward, "graphsetup").get("ready").asBoolean()).isTrue();

        // Business terms: an approved metric is done; a term in review needs attention.
        long uid = userId(admin);
        long metric = platform.sql("""
                insert into glossary_term (key, name, definition, status, created_by, updated_by)
                values (?, ?, 'Money paid', 'APPROVED', ?, ?) returning id""")
                .params("setupit.paid", unique("Paid"), uid, uid).query(Long.class).single();
        platform.sql("""
                insert into glossary_term_rule (term_id, kind, table_id, expression, updated_by)
                values (?, 'METRIC', ?, 'sum(amount)', 'test')""").params(metric, payment).update();
        JsonNode withMetric = status(steward, schema);
        assertThat(state(withMetric, "TERMS")).isEqualTo("DONE");
        assertThat(withMetric.get("detail").get("termsApproved").asInt()).isEqualTo(1);
        assertThat(withMetric.get("detail").get("metrics").asInt()).isEqualTo(1);

        String canonical = platform.sql("select canonical_id from bi_table where id = ?").param(account)
                .query(String.class).single();
        long draft = platform.sql("""
                insert into glossary_term (key, name, definition, status, created_by, updated_by)
                values (?, ?, 'A customer account', 'IN_REVIEW', ?, ?) returning id""")
                .params("setupit.account", unique("Account"), uid, uid).query(Long.class).single();
        platform.sql("""
                insert into glossary_term_mapping (term_id, target_type, target_key, catalog_id, canonical_id,
                                                   created_by)
                values (?, 'TABLE', ?, ?, ?, ?)""").params(draft, canonical, account, canonical, uid).update();
        JsonNode inReview = status(steward, schema);
        assertThat(state(inReview, "TERMS")).isEqualTo("ATTENTION");
        assertThat(inReview.get("detail").get("termsInReview").asInt()).isEqualTo(1);
        assertThat(inReview.get("ready").asBoolean()).as("terms are optional").isTrue();
        assertThat(inReview.get("next").asString()).isEqualTo("TERMS");
    }

    private JsonNode overviewSchema(MockHttpSession session, String name) {
        for (JsonNode c : body(get(session, "/api/setup/connections"), 200).get("connections")) {
            for (JsonNode s : c.get("schemas")) {
                if (s.get("name").asString().equals(name) && c.get("connection").get("key").asString().equals("test")) {
                    return s;
                }
            }
        }
        throw new AssertionError("no schema " + name);
    }

    @Test
    void aSchemaOutsideTheGraphScopeCannotHaveDiscoveredJoins() {
        JsonNode out = status(as("DATA_ADMIN"), schemaId("setupout"));
        assertThat(out.get("schema").get("inScope").asBoolean()).isFalse();
        assertThat(state(out, "RELATIONSHIPS")).isEqualTo("UNAVAILABLE");
        assertThat(out.get("requiredTotal").asInt()).isEqualTo(4);
        assertThat(out.get("permissions").get("canManage").asBoolean()).isTrue();
    }

    @Test
    void unknownConnectionsAndSchemasOfAnotherConnectionAreNotFound() {
        MockHttpSession steward = as("DATA_STEWARD");
        assertThat(get(steward, "/api/setup/status?connection=999999")).hasStatus(404);
        long otherSchema = platform.sql("select max(id) + 1000 from bi_schema").query(Long.class).single();
        assertThat(get(steward, "/api/setup/status?connection=" + connectionId() + "&schema=" + otherSchema))
                .hasStatus(404);

        JsonNode chosen = body(get(steward, "/api/setup/status?connection=" + connectionId()), 200);
        assertThat(chosen.get("schema").get("inScope").asBoolean()).as("defaults to a schema in scope").isTrue();
        assertThat(chosen.get("schema").get("tables").asInt()).isPositive();
    }
}
