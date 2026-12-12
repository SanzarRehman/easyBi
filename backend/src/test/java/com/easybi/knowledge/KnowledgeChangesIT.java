package com.easybi.knowledge;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KnowledgeChangesIT extends AiIntegrationTest {

    private static final String BASE = "/api/knowledge";

    @AfterAll
    void dropFixture() throws InterruptedException {
        waitForJobs();
        sourceFixture.execute("drop schema if exists graphchange cascade");
        scans.runScanNow(ScanType.INCREMENTAL, "test");
        platform.sql("delete from glossary_term where name = 'Old billing'").update();
    }

    private long schemaId() {
        return platform.sql("select id from bi_schema where name = 'graphchange'").query(Long.class).single();
    }

    private JsonNode changes(MockHttpSession session) {
        return body(get(session, BASE + "/changes?schemaId=" + schemaId()), 200);
    }

    /** Description jobs and join checks run in the background; let them end before other tests start theirs. */
    private void waitForJobs() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < deadline && platform.sql("""
                select (select count(*) from bi_ai_description_job where status = 'RUNNING')
                     + (select count(*) from knowledge_join_check where status = 'RUNNING')""")
                .query(Long.class).single() > 0) {
            Thread.sleep(200);
        }
    }

    @Test
    void recordsWhatEachScanChangedTellsStewardsAndPrepares() throws InterruptedException {
        sourceFixture.execute("""
                drop schema if exists graphchange cascade;
                create schema graphchange;
                create table graphchange.account (id int primary key, name text);
                create table graphchange.old_bill (id int primary key, account_id int);
                insert into graphchange.account values (1, 'Ada');
                """);
        scans.runScanNow(ScanType.INCREMENTAL, "test");
        JsonNode first = changes(admin);
        assertThat(first).hasSize(1);
        assertThat(first.get(0).get("newTables").asInt()).isEqualTo(2);
        assertThat(first.get(0).get("status").asString()).isEqualTo("OPEN");

        long oldBill = tableId("graphchange", "old_bill");
        long term = body(post(admin, "/api/glossary/terms", Map.of("name", "Old billing",
                "definition", "Bills of the old system.")), 201).get("id").asLong();
        assertThat(post(admin, "/api/glossary/terms/" + term + "/mappings",
                Map.of("targetType", "TABLE", "targetId", oldBill)).getResponse().getStatus()).isLessThan(300);

        sourceFixture.execute("""
                alter table graphchange.account add column region text;
                drop table graphchange.old_bill;
                create table graphchange.refund (id int primary key, account_id int, amount numeric);
                """);
        scans.runScanNow(ScanType.INCREMENTAL, "test");
        JsonNode latest = changes(admin).get(0);
        assertThat(latest.get("newTables").asInt()).isEqualTo(1);
        assertThat(latest.get("changedTables").asInt()).isEqualTo(1);
        assertThat(latest.get("removedTables").asInt()).isEqualTo(1);
        assertThat(latest.get("affectedTerms").asInt()).isEqualTo(1);
        JsonNode details = latest.get("details");
        assertThat(details.get("newTables").get(0).get("name").asString()).isEqualTo("refund");
        assertThat(details.get("changedTables").get(0).get("addedColumns").get(0).asString()).isEqualTo("region");
        assertThat(details.get("removedTables").get(0).get("name").asString()).isEqualTo("old_bill");
        assertThat(details.get("affectedTerms").get(0).get("name").asString()).isEqualTo("Old billing");

        // A scan that changes nothing records nothing.
        scans.runScanNow(ScanType.INCREMENTAL, "test");
        assertThat(changes(admin)).hasSize(2);

        // Stewards hear about it in the Feed, once per change.
        long adminId = userId(admin);
        assertThat(platform.sql("""
                select title from feed_item where user_id = ? and type = 'KNOWLEDGE_CHANGE' order by id desc limit 1""")
                .param(adminId).query(String.class).single())
                .isEqualTo("graphchange: 1 new table, 1 changed table, 1 removed table");

        // Permissions: analysts see nothing, stewards read and mark handled, only admins prepare.
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        assertThat(get(analyst, BASE + "/changes")).hasStatus(403);
        MockHttpSession steward = member("VIEWER", "DATA_STEWARD");
        assertThat(post(steward, BASE + "/schemas/" + schemaId() + "/prepare", Map.of())).hasStatus(403);
        JsonNode handled = body(post(steward, BASE + "/changes/" + first.get(0).get("id").asLong() + "/handled",
                Map.of()), 200);
        assertThat(handled.get("status").asString()).isEqualTo("HANDLED");
        assertThat(body(get(steward, BASE + "/changes?status=OPEN&schemaId=" + schemaId()), 200)).hasSize(1);

        // Prepare: describe the undescribed tables and check the joins; a second click reports what is running.
        assertThat(post(admin, BASE + "/schemas/" + schemaId() + "/prepare",
                Map.of("describe", false, "checkJoins", false))).hasStatus(400);
        JsonNode prepared = body(post(admin, BASE + "/schemas/" + schemaId() + "/prepare", Map.of()), 200);
        assertThat(prepared.get("tablesToDescribe").asInt()).isEqualTo(2);
        assertThat(prepared.get("descriptionJobId").isNull()).isFalse();
        assertThat(prepared.get("joinCheckId").isNull()).isFalse();
        JsonNode again = body(post(admin, BASE + "/schemas/" + schemaId() + "/prepare", Map.of()), 200);
        assertThat(again.get("notes").toString()).contains("Joins:");
        assertThat(changes(admin).get(0).get("preparedBy").asString()).isNotBlank();
        assertThat(countAudit("KNOWLEDGE_SCHEMA_PREPARED", schemaId())).isEqualTo(2);
        waitForJobs();
        assertThat(post(admin, BASE + "/schemas/999999/prepare", Map.of())).hasStatus(404);
        assertThat(get(admin, BASE + "/changes")).hasStatus(200);
    }
}
