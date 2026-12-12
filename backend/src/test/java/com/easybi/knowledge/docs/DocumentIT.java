package com.easybi.knowledge.docs;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.catalog.scan.ScanService.ScanType;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DocumentIT extends AiIntegrationTest {

    private static final String BASE = "/api/knowledge/documents";

    private static final String CR = """
            Change request CR-42: billing

            An invoice is a bill sent to an account. The invoice table holds one row per bill sent to a customer
            account.

            Invoice status codes: P means paid, O means open.

            Each invoice belongs to an account through invoice.account_id = account.id.

            Billed revenue is the sum of the amount of paid invoices.

            We will add a refund table that records money returned to accounts.
            """;

    @BeforeAll
    void createFixture() {
        sourceFixture.execute("""
                drop schema if exists graphdocs cascade;
                create schema graphdocs;
                create table graphdocs.account (id int primary key, name text);
                create table graphdocs.invoice (id int primary key, account_id int, amount numeric(12,2),
                    status text);
                """);
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    @AfterAll
    void dropFixture() {
        platform.sql("delete from knowledge_document where schema_id = ?").param(schemaId()).update();
        platform.sql("delete from glossary_term where name in ('Invoice', 'Billed revenue', 'Paid invoices')")
                .update();
        sourceFixture.execute("drop schema if exists graphdocs cascade");
        scans.runScanNow(ScanType.INCREMENTAL, "test");
    }

    private JsonNode ok(MvcTestResult result) {
        return body(result, 200);
    }

    private long schemaId() {
        return platform.sql("select id from bi_schema where name = 'graphdocs'").query(Long.class).single();
    }

    private MvcTestResult upload(MockHttpSession session, String name, byte[] content, String kind) {
        return mvc.post().uri(BASE).multipart()
                .file(new MockMultipartFile("file", name, "application/octet-stream", content))
                .param("schemaId", String.valueOf(schemaId())).param("kind", kind)
                .session(session).with(csrf()).exchange();
    }

    private JsonNode finished(long id) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        while (true) {
            JsonNode doc = ok(get(admin, BASE + "/" + id));
            if (!"RUNNING".equals(doc.get("readStatus").asString()) || System.currentTimeMillis() > deadline) {
                return doc;
            }
            Thread.sleep(100);
        }
    }

    private Map<String, JsonNode> factsByKey(long id) {
        Map<String, JsonNode> facts = new HashMap<>();
        for (JsonNode f : ok(get(admin, BASE + "/" + id + "/facts")).get("items")) {
            facts.put(f.get("kind").asString() + ":" + f.get("payload").path("name").asString(
                    f.get("payload").path("table").asString("")), f);
        }
        return facts;
    }

    @Test
    void uploadsReadsReviewsAndShowsTheImpactOfAChangeRequest() throws InterruptedException {
        // Upload: text kept in chunks; the same file again, a wrong type and an analyst are refused.
        MvcTestResult uploaded = upload(admin, "cr-42.md", CR.getBytes(StandardCharsets.UTF_8), "CR");
        assertThat(uploaded).hasStatus(201);
        JsonNode doc = body(uploaded, 201);
        long id = doc.get("id").asLong();
        assertThat(doc.get("title").asString()).isEqualTo("cr-42");
        assertThat(doc.get("kind").asString()).isEqualTo("CR");
        assertThat(doc.get("contentType").asString()).isEqualTo("TEXT");
        assertThat(doc.get("chunks").asInt()).isEqualTo(1);
        assertThat(doc.get("readStatus").asString()).isEqualTo("NEW");
        assertThat(upload(admin, "copy.md", CR.getBytes(StandardCharsets.UTF_8), "CR")).hasStatus(409);
        assertThat(upload(admin, "cr.exe", new byte[] {1, 2}, "CR")).hasStatus(400);
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        assertThat(upload(analyst, "a.md", "x".getBytes(StandardCharsets.UTF_8), "CR")).hasStatus(403);
        assertThat(get(analyst, BASE)).hasStatus(403);
        assertThat(countAudit("KNOWLEDGE_DOCUMENT_UPLOADED", id)).isPositive();

        // Read: one model call; a fact whose quote is not in the document is dropped.
        answer("""
                {"facts": [
                  {"kind": "TERM", "chunk": 0, "quote": "An invoice is a bill sent to an account.",
                   "name": "Invoice", "definition": "A bill sent to a customer account.", "synonyms": ["Bill"]},
                  {"kind": "METRIC", "chunk": 0, "quote": "Billed revenue is the sum of the amount of paid invoices",
                   "name": "Billed revenue", "table": "INVOICE", "expression": "SUM([amount])",
                   "filter": "[status] = 'P'", "unit": "USD"},
                  {"kind": "METRIC", "chunk": 0, "quote": "Billed revenue is the sum of the amount of paid invoices",
                   "name": "Paid invoices", "table": "invoice", "expression": "[amount]"},
                  {"kind": "TABLE", "chunk": 0, "quote": "The invoice table holds one row per bill sent to a customer account",
                   "table": "graphdocs.invoice", "description": "One row per bill sent to a customer account."},
                  {"kind": "COLUMN", "chunk": 0, "quote": "Invoice status codes: P means paid, O means open.",
                   "table": "invoice", "column": "STATUS", "description": "Whether the invoice is paid.",
                   "values": [{"value": "P", "meaning": "paid"}, {"value": "O", "meaning": "open"}]},
                  {"kind": "JOIN", "chunk": 0, "quote": "Each invoice belongs to an account through invoice.account_id = account.id",
                   "fromTable": "invoice", "fromColumns": ["account_id"], "toTable": "account", "toColumns": ["id"]},
                  {"kind": "CHANGE", "chunk": 0, "quote": "We will add a refund table that records money returned to accounts.",
                   "action": "add", "summary": "A new refund table for money returned to accounts.",
                   "tables": ["refund", "account"]},
                  {"kind": "TERM", "chunk": 0, "quote": "Customers love invoices very much indeed",
                   "name": "Love", "definition": "Made up."}
                ]}""");
        assertThat(post(analyst, BASE + "/" + id + "/read", Map.of())).hasStatus(403);
        assertThat(post(admin, BASE + "/" + id + "/read", Map.of())).hasStatus(202);
        doc = finished(id);
        assertThat(doc.get("readStatus").asString()).isEqualTo("DONE");
        assertThat(doc.get("readCalls").asInt()).isEqualTo(1);
        assertThat(doc.get("factsFound").asInt()).isEqualTo(7);
        assertThat(doc.get("factsDropped").asInt()).isEqualTo(1);
        assertThat(doc.get("pending").asInt()).isEqualTo(7);
        String sent = everythingSent();
        assertThat(sent).contains("refund table", "\"table\":\"invoice\"", "graphdocs");

        Map<String, JsonNode> facts = factsByKey(id);
        assertThat(facts.get("METRIC:Billed revenue").get("payload").get("table").asString()).isEqualTo("invoice");
        assertThat(facts.get("METRIC:Billed revenue").get("problem").isNull()).isTrue();
        assertThat(facts.get("METRIC:Paid invoices").get("problem").asString()).startsWith("Formula:");
        assertThat(facts.get("TABLE:invoice").get("table").asString()).isEqualTo("invoice");
        assertThat(facts.get("COLUMN:invoice").get("payload").get("column").asString()).isEqualTo("status");
        assertThat(facts.get("CHANGE:").get("payload").get("action").asString()).isEqualTo("ADD");
        assertThat(facts.get("CHANGE:").get("problem").isNull()).isTrue();
        assertThat(facts.get("TERM:Invoice").get("page").isNull()).isTrue();

        JsonNode excerpt = ok(get(admin, BASE + "/" + id + "/excerpts/0"));
        assertThat(excerpt.get("text").asString()).contains("CR-42");
        assertThat(get(admin, BASE + "/" + id + "/excerpts/9")).hasStatus(404);

        // Review: approving applies the fact as the steward.
        MockHttpSession steward = member("VIEWER", "DATA_STEWARD");
        JsonNode term = ok(post(steward, "/api/knowledge/facts/" + facts.get("TERM:Invoice").get("id").asLong()
                + "/decision", Map.of("decision", "APPROVE")));
        assertThat(term.get("status").asString()).isEqualTo("APPROVED");
        assertThat(term.get("appliedRef").asString()).startsWith("term:");
        long termId = Long.parseLong(term.get("appliedRef").asString().substring(5));
        assertThat(platform.sql("select status from glossary_term where id = ?").param(termId).query(String.class)
                .single()).isEqualTo("DRAFT");
        assertThat(post(steward, "/api/knowledge/facts/" + facts.get("TERM:Invoice").get("id").asLong()
                + "/decision", Map.of("decision", "APPROVE"))).hasStatus(409);

        JsonNode metric = ok(post(admin, "/api/knowledge/facts/" + facts.get("METRIC:Billed revenue").get("id")
                .asLong() + "/decision", Map.of("decision", "APPROVE")));
        long metricTerm = Long.parseLong(metric.get("appliedRef").asString().substring(5));
        assertThat(platform.sql("select expression from glossary_term_rule where term_id = ?").param(metricTerm)
                .query(String.class).single()).isEqualTo("SUM([amount])");

        long bad = facts.get("METRIC:Paid invoices").get("id").asLong();
        assertThat(post(admin, "/api/knowledge/facts/" + bad + "/decision", Map.of("decision", "APPROVE")))
                .hasStatus(409);
        Map<String, Object> edited = Map.of("name", "Paid invoices", "table", "invoice",
                "expression", "COUNT()", "filter", "[status] = 'P'");
        JsonNode fixed = ok(post(admin, "/api/knowledge/facts/" + bad + "/decision",
                Map.of("decision", "APPROVE", "payload", edited, "note", "count, not sum")));
        assertThat(fixed.get("payload").get("expression").asString()).isEqualTo("COUNT()");
        assertThat(fixed.get("note").asString()).isEqualTo("count, not sum");

        ok(post(admin, "/api/knowledge/facts/" + facts.get("TABLE:invoice").get("id").asLong() + "/decision",
                Map.of("decision", "APPROVE")));
        assertThat(platform.sql("""
                select ai_description || '|' || ai_status from bi_table where schema_id = ? and name = 'invoice'""")
                .param(schemaId()).query(String.class).single())
                .isEqualTo("One row per bill sent to a customer account.|APPROVED");

        JsonNode decided = ok(post(admin, BASE + "/" + id + "/facts/decide", Map.of("decision", "APPROVE",
                "ids", List.of(facts.get("COLUMN:invoice").get("id").asLong(),
                        facts.get("JOIN:").get("id").asLong(), 999_999L))));
        assertThat(decided.get("done").asInt()).as(decided.toString()).isEqualTo(2);
        assertThat(decided.get("failed")).hasSize(1);
        assertThat(platform.sql("""
                select c.ai_values::text from bi_column c join bi_table t on t.id = c.table_id
                where t.schema_id = ? and t.name = 'invoice' and c.name = 'status'""")
                .param(schemaId()).query(String.class).single()).contains("\"value\": \"P\"", "paid");
        assertThat(platform.sql("""
                select count(*) from bi_relationship r join bi_table t on t.id = r.source_table_id
                where t.schema_id = ? and r.state = 'VERIFIED'""").param(schemaId()).query(Long.class).single())
                .as("the join the scan suggested is approved, not added twice").isEqualTo(1);

        JsonNode rejected = ok(post(admin, "/api/knowledge/facts/" + facts.get("CHANGE:").get("id").asLong()
                + "/decision", Map.of("decision", "REJECT", "note", "Not this release")));
        assertThat(rejected.get("status").asString()).isEqualTo("REJECTED");
        assertThat(countAudit("KNOWLEDGE_FACT_APPROVED", id)).isGreaterThanOrEqualTo(5);

        JsonNode pending = ok(get(admin, BASE + "/" + id + "/facts?status=PENDING"));
        assertThat(pending.get("total").asLong()).isZero();

        // Impact: the tables the facts name, known or not (the rejected change no longer counts).
        JsonNode impact = ok(get(admin, BASE + "/" + id + "/impact"));
        assertThat(impact.get("tables").findValuesAsString("name")).containsExactly("invoice", "account");
        assertThat(impact.get("terms").findValuesAsString("name")).contains("Billed revenue", "Paid invoices");

        // Delete: the facts go, what they created stays.
        assertThat(delete(steward, BASE + "/" + id)).hasStatus(204);
        assertThat(get(admin, BASE + "/" + id)).hasStatus(404);
        assertThat(platform.sql("select count(*) from glossary_term where id = ?").param(termId).query(Long.class)
                .single()).isEqualTo(1);
    }

    @Test
    void aFailedReadIsReportedAndCanBeRetried() throws InterruptedException {
        long id = body(upload(admin, "spec.txt", "The account table lists customer accounts by name."
                .getBytes(StandardCharsets.UTF_8), "SPEC"), 201).get("id").asLong();
        // Nothing queued: the stub answers 500, so the only call fails.
        assertThat(post(admin, BASE + "/" + id + "/read", Map.of())).hasStatus(202);
        JsonNode doc = finished(id);
        assertThat(doc.get("readStatus").asString()).isEqualTo("FAILED");
        assertThat(doc.get("readError").isNull()).isFalse();

        answer("{\"facts\": [{\"kind\": \"CHANGE\", \"chunk\": 0, \"quote\": \"lists customer accounts by name\","
                + " \"summary\": \"Accounts by name\", \"tables\": [\"account\"]}]}");
        assertThat(post(admin, BASE + "/" + id + "/read", Map.of())).hasStatus(202);
        doc = finished(id);
        assertThat(doc.get("readStatus").asString()).isEqualTo("DONE");
        assertThat(doc.get("pending").asInt()).isEqualTo(1);
        assertThat(get(admin, BASE + "?schemaId=" + schemaId())).hasStatus(200);
        assertThat(delete(admin, BASE + "/" + id)).hasStatus(204);
    }
}
