package com.easybi.knowledge;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.catalog.scan.ScanService.ScanType;
import com.easybi.knowledge.KnowledgeModel.ColumnRole;
import com.easybi.knowledge.KnowledgeModel.TableKnowledge;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class KnowledgeIT extends AiIntegrationTest {

    @Autowired
    private KnowledgeLookup knowledge;

    @BeforeAll
    void createFixture() {
        sourceFixture.execute("""
                drop schema if exists graphknow cascade;
                create schema graphknow;
                create table graphknow.customer (id int primary key, name text, status text);
                create table graphknow.orders (id int primary key, customer_id int, status text);
                create table graphknow.order_line (id int primary key,
                    order_id int references graphknow.orders (id), qty int);
                insert into graphknow.customer values (1, 'Ada', 'active');
                insert into graphknow.orders values (1, 1, 'open');
                """);
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    @AfterAll
    void dropFixture() {
        sourceFixture.execute("drop schema if exists graphknow cascade");
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    private long schemaId() {
        return platform.sql("select id from bi_schema where name = 'graphknow'").query(Long.class).single();
    }

    /** Each test starts from a schema with no AI knowledge and the default AI use. */
    private void reset() {
        long schema = schemaId();
        platform.sql("""
                update bi_table set ai_description = null, ai_status = 'NONE', ai_kind = null, ai_grain = null
                where schema_id = ?""").param(schema).update();
        platform.sql("""
                update bi_column set ai_description = null, ai_status = 'NONE', ai_role = null, ai_unit = null,
                       ai_values = null where table_id in (select id from bi_table where schema_id = ?)""")
                .param(schema).update();
        platform.sql("delete from knowledge_schema_setting where schema_id = ?").param(schema).update();
    }

    private void draft(long tableId, String text) {
        platform.sql("""
                update bi_table set ai_description = ?, ai_status = 'SUGGESTED', ai_kind = 'ENTITY',
                       ai_grain = 'One row per thing' where id = ?""").params(text, tableId).update();
        platform.sql("""
                update bi_column set ai_description = 'Draft of ' || name, ai_status = 'SUGGESTED', ai_role = 'CODE'
                where table_id = ?""").param(tableId).update();
    }

    private MockHttpSession dataAdmin() {
        String name = unique("knower");
        createUser(admin, name, "DATA_ADMIN");
        return login(name, TEST_PASSWORD);
    }

    @Test
    void stewardsReviewDraftsAndJoinsFromOneInboxAndReadinessFollows() {
        reset();
        MockHttpSession steward = dataAdmin();
        long schema = schemaId();
        long customer = tableId("graphknow", "customer");
        long orders = tableId("graphknow", "orders");

        JsonNode before = body(get(steward, "/api/knowledge/readiness?schemaId=" + schema), 200).get(0);
        assertThat(before.get("schema").asString()).isEqualTo("graphknow");
        assertThat(before.get("tables").asInt()).isEqualTo(3);
        assertThat(before.get("described").asInt()).isZero();
        int verifiedBefore = before.get("joinsVerified").asInt();
        assertThat(verifiedBefore).as("the declared foreign key, and any typed join").isPositive();
        int pendingBefore = before.get("joinsPending").asInt();
        assertThat(pendingBefore).as("orders.customer_id by name, among others").isPositive();
        assertThat(before.get("aiUse").asString()).isEqualTo("DRAFTS");
        int scoreBefore = before.get("score").asInt();

        draft(customer, "People who buy");
        draft(orders, "Orders placed");
        JsonNode inbox = body(get(steward, "/api/knowledge/inbox?schemaId=" + schema), 200);
        assertThat(inbox.get("total").asInt()).isEqualTo(2);
        assertThat(inbox.get("items")).extracting(i -> i.get("title").asString())
                .containsExactlyInAnyOrder("customer", "orders");
        assertThat(inbox.get("items").get(0).get("pendingColumns").asInt()).isEqualTo(3);
        assertThat(inbox.get("items").get(0).get("detail").asString()).startsWith("ENTITY · ");
        JsonNode joins = body(get(steward, "/api/knowledge/inbox?type=JOIN&schemaId=" + schema), 200);
        assertThat(joins.get("total").asInt()).isEqualTo(pendingBefore);
        JsonNode join = null;
        for (JsonNode j : joins.get("items")) {
            if (j.get("title").asString().equals("orders.customer_id = customer.id")) {
                join = j;
            }
        }
        assertThat(join).as("the name-inferred join is in the inbox").isNotNull();
        assertThat(join.get("confidence").asDouble()).isBetween(0.1, 1.0);
        assertThat(join.get("detail").asString()).isEqualTo("Found by name inference");

        JsonNode decided = body(post(steward, "/api/knowledge/inbox/decide", Map.of("decision", "APPROVE",
                "items", List.of(Map.of("type", "DESCRIPTION", "id", customer),
                        Map.of("type", "JOIN", "id", join.get("id").asLong()),
                        Map.of("type", "DESCRIPTION", "id", 999999)))), 200);
        assertThat(decided.get("done").asInt()).isEqualTo(2);
        assertThat(decided.get("failed")).hasSize(1);
        assertThat(decided.get("failed").get(0).get("id").asLong()).isEqualTo(999999);
        JsonNode again = body(post(steward, "/api/knowledge/inbox/decide", Map.of("decision", "REJECT",
                "items", List.of(Map.of("type", "DESCRIPTION", "id", customer)))), 200);
        assertThat(again.get("done").asInt()).isZero();
        assertThat(again.get("failed").get(0).get("error").asString()).contains("Nothing");

        JsonNode after = body(get(steward, "/api/knowledge/readiness?schemaId=" + schema), 200).get(0);
        assertThat(after.get("described").asInt()).isEqualTo(2);
        assertThat(after.get("reviewed").asInt()).isEqualTo(1);
        assertThat(after.get("columnsReviewed").asInt()).isEqualTo(3);
        assertThat(after.get("joinsPending").asInt()).isEqualTo(pendingBefore - 1);
        assertThat(after.get("joinsVerified").asInt()).isEqualTo(verifiedBefore + 1);
        assertThat(after.get("score").asInt()).isGreaterThan(scoreBefore);
        assertThat(body(get(steward, "/api/knowledge/inbox?schemaId=" + schema), 200).get("total").asInt())
                .isEqualTo(1);
    }

    @Test
    void aColumnNameGetsOneMeaningEverywhereAndTheAiUseSwitchHidesDrafts() {
        reset();
        MockHttpSession steward = dataAdmin();
        long schema = schemaId();
        long customer = tableId("graphknow", "customer");
        long orders = tableId("graphknow", "orders");
        draft(customer, "People who buy");
        draft(orders, "Orders placed");
        platform.sql("update bi_column set ai_status = 'APPROVED' where table_id = ? and name = 'status'")
                .param(customer).update();

        JsonNode names = body(get(steward, "/api/knowledge/column-names?schemaId=" + schema), 200);
        assertThat(names.get("items")).extracting(n -> n.get("name").asString()).containsExactly("id", "status");
        JsonNode id = names.get("items").get(0);
        assertThat(id.get("columns").asInt()).isEqualTo(3);
        assertThat(id.get("described").asInt()).isEqualTo(2);
        assertThat(id.get("meanings").get(0).get("description").asString()).isEqualTo("Draft of id");
        assertThat(id.get("meanings").get(0).get("columns").asInt()).isEqualTo(2);
        assertThat(body(get(steward, "/api/knowledge/column-names?schemaId=" + schema + "&q=STAT"), 200)
                .get("total").asInt()).isEqualTo(1);

        JsonNode applied = body(post(steward, "/api/knowledge/column-names/apply", Map.of("schemaId", schema,
                "name", "status", "description", " Where the record stands ", "role", "CODE",
                "values", List.of(Map.of("value", "open", "meaning", "Not yet done")))), 200);
        assertThat(applied.get("columns").asInt()).as("the approved one is kept").isEqualTo(1);
        assertThat(knowledge.table(orders).column("status").description()).isEqualTo("Where the record stands");
        assertThat(knowledge.table(orders).column("status").values()).hasSize(1);
        assertThat(knowledge.table(customer).column("status").description()).isEqualTo("Draft of status");
        assertThat(body(post(steward, "/api/knowledge/column-names/apply", Map.of("schemaId", schema,
                "name", "status", "description", "Where it stands", "overwriteReviewed", true,
                "tableIds", List.of(customer))), 200).get("columns").asInt()).isEqualTo(1);
        assertThat(knowledge.table(customer).column("status").description()).isEqualTo("Where it stands");
        assertThat(knowledge.table(customer).column("status").role()).as("no role given: each column keeps its own")
                .isEqualTo(ColumnRole.CODE);
        assertThat(post(steward, "/api/knowledge/column-names/apply", Map.of("schemaId", schema,
                "name", "status", "description", " "))).hasStatus(400);

        TableKnowledge drafts = knowledge.table(orders);
        assertThat(drafts.description()).isEqualTo("Orders placed");
        assertThat(drafts.kind()).isNotNull();
        JsonNode set = body(put(steward, "/api/knowledge/schemas/" + schema + "/ai-use",
                Map.of("aiUse", "APPROVED_ONLY")), 200);
        assertThat(set.get("aiUse").asString()).isEqualTo("APPROVED_ONLY");
        TableKnowledge approvedOnly = knowledge.table(orders);
        assertThat(approvedOnly.description()).as("the table text is a draft").isNull();
        assertThat(approvedOnly.kind()).isNull();
        assertThat(approvedOnly.draftsAllowed()).isFalse();
        assertThat(approvedOnly.aiUsable("SUGGESTED")).isFalse();
        assertThat(approvedOnly.column("status").description()).as("approved above").isEqualTo(
                "Where the record stands");
        assertThat(approvedOnly.column("id").description()).isNull();
        assertThat(put(steward, "/api/knowledge/schemas/" + schema + "/ai-use", Map.of())).hasStatus(400);
        body(put(steward, "/api/knowledge/schemas/" + schema + "/ai-use", Map.of("aiUse", "DRAFTS")), 200);
        assertThat(knowledge.table(orders).description()).isEqualTo("Orders placed");
    }

    @Test
    void joinsCanBeTypedAsText() {
        MockHttpSession steward = dataAdmin();
        long schema = schemaId();
        JsonNode created = body(post(steward, "/api/knowledge/joins", Map.of("schemaId", schema,
                "text", "order_line.qty = graphknow.customer.id")), 201);
        assertThat(created.get("method").asString()).isEqualTo("HUMAN_DEFINED");
        assertThat(created.get("state").asString()).isEqualTo("VERIFIED");
        assertThat(created.get("note").asString()).isEqualTo("Typed: order_line.qty = graphknow.customer.id");
        assertThat(created.get("source").get("columns").get(0).asString()).isEqualTo("qty");

        assertThat(detail(post(steward, "/api/knowledge/joins", Map.of("schemaId", schema,
                "text", "nothing.id = customer.id")), 400)).contains("no table 'nothing'");
        assertThat(detail(post(steward, "/api/knowledge/joins", Map.of("text", "orders.id = customer.id")), 400))
                .contains("Choose a schema");
        assertThat(detail(post(steward, "/api/knowledge/joins", Map.of("schemaId", schema,
                "text", "orders.nope = customer.id")), 400)).isNotBlank();
        assertThat(post(steward, "/api/knowledge/joins", Map.of("schemaId", schema, "text", "orders"))).hasStatus(400);
    }

    @Test
    void theWorkspaceIsForStewardsAndAdministrators() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        assertThat(get(analyst, "/api/knowledge/readiness")).hasStatus(403);
        String name = unique("steward");
        createUser(admin, name, "DATA_STEWARD");
        MockHttpSession steward = login(name, TEST_PASSWORD);
        JsonNode all = body(get(steward, "/api/knowledge/readiness"), 200);
        assertThat(all).extracting(r -> r.get("schema").asString()).contains("graphknow")
                .as("only schemas in the graph scope").doesNotContain("analytics");
        assertThat(get(steward, "/api/knowledge/inbox?type=JOIN")).hasStatus(200);
        assertThat(post(steward, "/api/knowledge/inbox/decide", Map.of("decision", "APPROVE",
                "items", List.of()))).hasStatus(403);
        assertThat(put(steward, "/api/knowledge/schemas/" + schemaId() + "/ai-use",
                Map.of("aiUse", "DRAFTS"))).hasStatus(403);
        assertThat(get(steward, "/api/knowledge/readiness?schemaId=999999")).hasStatus(404);
    }
}
