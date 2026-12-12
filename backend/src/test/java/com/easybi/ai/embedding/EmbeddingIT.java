package com.easybi.ai.embedding;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Embedding jobs, status and hybrid retrieval, against the stub embedder (never a real model). */
class EmbeddingIT extends AiIntegrationTest {

    @Autowired
    private EmbeddingJobService jobs;

    @BeforeEach
    void fastJobsAndNothingEmbedded() {
        jobs.pacing(millis -> { }, 0);
        removeEmbeddings();
    }

    /** Other AI tests must stay keyword-only. */
    @AfterEach
    void removeEmbeddings() {
        platform.sql("delete from ai_embedding").update();
    }

    private JsonNode status() {
        return body(get(admin, "/api/ai/embeddings/status"), 200);
    }

    private JsonNode rebuild(boolean full) {
        JsonNode job = body(post(admin, "/api/ai/embeddings/rebuild", Map.of("full", full)), 202);
        return finished(job.get("id").asLong());
    }

    private JsonNode finished(long jobId) {
        long until = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < until) {
            JsonNode job = body(get(admin, "/api/ai/embeddings/jobs/" + jobId), 200);
            if (!"RUNNING".equals(job.get("status").asString())) {
                return job;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("embedding job " + jobId + " did not finish");
    }

    private void embeddingsReply(java.util.function.Function<StubAiServer.Received, Reply> embeddings) {
        STUB.fallback(r -> r.path().endsWith("/embeddings") ? embeddings.apply(r) : defaultReply(r));
    }

    @Test
    void rebuildsEmbedOnlyWhatChangedAndSwitchAskToHybrid() {
        JsonNode before = status();
        assertThat(before.get("available").asBoolean()).isTrue();
        assertThat(before.get("retrievalMode").asString()).isEqualTo("KEYWORD_ONLY");
        assertThat(before.get("reason").asString()).isEqualTo("NOT_EMBEDDED");
        assertThat(before.get("pgvector").asBoolean()).isTrue();
        assertThat(before.get("model").asString()).isEqualTo("stub-embed");
        assertThat(before.get("provider").asString()).isEqualTo("OPENAI_COMPATIBLE");
        assertThat(before.get("retrieval").get("rrfK").asInt()).isEqualTo(60);
        assertThat(before.toString()).doesNotContain("127.0.0.1", "stub-key-123");

        JsonNode first = rebuild(false);
        assertThat(first.get("status").asString()).isEqualTo("SUCCEEDED");
        int total = first.get("total").asInt();
        assertThat(total).isPositive();
        assertThat(first.get("embedded").asInt()).isEqualTo(total);
        assertThat(first.get("processed").asInt()).isEqualTo(total);
        assertThat(first.get("requests").asInt()).isPositive();
        assertThat(first.get("dimension").asInt()).isEqualTo(StubAiServer.EMBEDDING_DIMENSION);
        StubAiServer.Received request = STUB.received().stream().filter(r -> r.path().equals("/v1/embeddings"))
                .findFirst().orElseThrow();
        assertThat(json.readTree(request.body()).get("model").asString()).isEqualTo("stub-embed");
        assertThat(request.header("Authorization")).isEqualTo("Bearer stub-key-123");

        JsonNode after = status();
        assertThat(after.get("retrievalMode").asString()).isEqualTo("HYBRID");
        assertThat(after.get("reason").isNull()).isTrue();
        assertThat(after.get("dimension").asInt()).isEqualTo(StubAiServer.EMBEDDING_DIMENSION);
        assertThat(after.get("indexPresent").asBoolean()).isTrue();
        assertThat(after.get("lastJob").get("id").asLong()).isEqualTo(first.get("id").asLong());
        JsonNode tables = null;
        for (JsonNode o : after.get("objects")) {
            if (o.get("type").asString().equals("TABLE")) {
                tables = o;
            }
        }
        assertThat(tables).isNotNull();
        assertThat(tables.get("embedded").asInt()).isPositive().isEqualTo(tables.get("total").asInt());
        String audit = platform.sql("""
                        select details::text from audit_event where action = 'AI_REQUEST' and object_id = 'EMBEDDING'
                        order by id desc limit 1""").query(String.class).single();
        assertThat(audit).contains("\"task\": \"DOCUMENT\"").doesNotContain("sales_order");

        JsonNode again = rebuild(false);
        assertThat(again.get("unchanged").asInt()).isEqualTo(total);
        assertThat(again.get("embedded").asInt()).isZero();
        assertThat(again.get("requests").asInt()).isZero();

        long customer = tableId("sales", "customer");
        String comment = platform.sql("select db_comment from bi_table where id = ?").param(customer)
                .query(String.class).single();
        platform.sql("update bi_table set db_comment = 'Buyers, with their sales territory' where id = ?")
                .param(customer).update();
        try {
            JsonNode changed = rebuild(false);
            assertThat(changed.get("embedded").asInt()).isEqualTo(1);
            assertThat(changed.get("unchanged").asInt()).isEqualTo(total - 1);
        } finally {
            platform.sql("update bi_table set db_comment = ? where id = ?").params(comment, customer).update();
        }

        JsonNode full = rebuild(true);
        assertThat(full.get("fullRebuild").asBoolean()).isTrue();
        assertThat(full.get("embedded").asInt()).isEqualTo(total);

        JsonNode list = body(get(admin, "/api/ai/embeddings/jobs?limit=3"), 200);
        assertThat(list).hasSize(3);
        assertThat(list.get(0).get("id").asLong()).isEqualTo(full.get("id").asLong());
        assertThat(get(admin, "/api/ai/embeddings/jobs/99999999")).hasStatus(404);
        assertThat(detail(post(admin, "/api/ai/embeddings/jobs/" + full.get("id").asLong() + "/cancel", Map.of()),
                409)).contains("not running");
    }

    private String proposal() {
        return """
                {"dataset": {"name": "Orders by region",
                  "tables": [{"alias": "orders", "tableId": %d}, {"alias": "customer", "tableId": %d}],
                  "fields": [{"name": "region", "tableAlias": "customer", "column": "region"},
                             {"name": "total_amount", "tableAlias": "orders", "column": "total_amount",
                              "aggregation": "SUM"}]},
                 "query": {"dimensions": [{"field": "region"}],
                           "measures": [{"field": "total_amount", "aggregation": "SUM"}], "filters": []},
                 "visual": {"type": "BAR"}, "title": "Purchases per area", "explanation": "Sums per region.",
                 "assumptions": []}""".formatted(tableId("sales", "sales_order"), tableId("sales", "customer"));
    }

    private Map<String, Object> ask(String question) {
        return Map.of("workspaceId", workspace, "question", question, "run", false);
    }

    @Test
    void hybridAskFindsTablesByMeaningAndFallsBackToKeywords() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        String chat = StubAiServer.chat(proposal());
        // Many tables are near: the model first picks from the compact list (step one), then proposes (step two).
        String pick = StubAiServer.chat("{\"tableIds\": [%d, %d]}".formatted(tableId("sales", "sales_order"),
                tableId("sales", "customer")));
        java.util.function.Function<StubAiServer.Received, Reply> model = r -> r.body().contains("table_list")
                ? Reply.ok(pick) : Reply.ok(chat);
        STUB.fallback(r -> r.path().endsWith("/embeddings") ? Reply.ok(StubAiServer.embeddings(r.body()))
                : r.path().endsWith("/chat/completions") ? model.apply(r) : defaultReply(r));

        rebuild(false);
        int before = STUB.received().size();
        JsonNode draft = body(post(analyst, "/api/ai/ask", ask("purchases per area")), 200);
        assertThat(draft.get("proposedDataset").get("tables")).hasSize(2);
        List<StubAiServer.Received> sent = STUB.received().subList(before, STUB.received().size());
        assertThat(sent.getFirst().path()).isEqualTo("/v1/embeddings");
        assertThat(sent.getFirst().body()).contains("purchases per area");
        String candidates = sent.stream().filter(r -> r.body().contains("candidate_tables")).findFirst()
                .orElseThrow().body();
        assertThat(candidates).contains("candidate_tables").contains("sales_order").contains("customer");

        // The embedding service failing never breaks Ask: retrieval is keyword-only for that question.
        STUB.fallback(r -> r.path().endsWith("/embeddings") ? Reply.status(500, "{}")
                : r.path().endsWith("/chat/completions") ? model.apply(r) : defaultReply(r));
        JsonNode keyword = body(post(analyst, "/api/ai/ask", ask("Sales order total amount by customer region")),
                200);
        assertThat(keyword.get("proposedDataset").get("tables")).hasSize(2);
        assertThat(status().get("retrievalMode").asString()).isEqualTo("HYBRID");
    }

    @Test
    void rateLimitsAreRetriedAndBadCredentialsStopTheJob() {
        AtomicInteger calls = new AtomicInteger();
        embeddingsReply(r -> calls.getAndIncrement() == 0
                ? Reply.status(429, "{\"error\":{\"message\":\"slow down\"}}")
                : Reply.ok(StubAiServer.embeddings(r.body())));
        JsonNode retried = rebuild(true);
        assertThat(retried.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(retried.get("failed").asInt()).isZero();
        assertThat(retried.get("embedded").asInt()).isEqualTo(retried.get("total").asInt());
        int batches = (retried.get("total").asInt() + 63) / 64;
        assertThat(retried.get("requests").asInt()).isEqualTo(batches + 1);

        embeddingsReply(r -> Reply.status(401, "{\"error\":{\"message\":\"bad key stub-key-123\"}}"));
        JsonNode stopped = rebuild(true);
        assertThat(stopped.get("status").asString()).isEqualTo("FAILED");
        assertThat(stopped.get("lastError").asString()).startsWith("Stopped: ").doesNotContain("stub-key-123");
        assertThat(stopped.get("embedded").asInt()).isZero();
        assertThat(stopped.get("requests").asInt()).isEqualTo(1);

        embeddingsReply(r -> Reply.status(500, "{}"));
        JsonNode failing = rebuild(true);
        assertThat(failing.get("embedded").asInt()).isZero();
        assertThat(failing.get("failed").asInt()).isPositive();
        assertThat(failing.get("lastError").asString()).isNotBlank();
        assertThat(status().get("retrievalMode").asString()).as("the old vectors were replaced by nothing")
                .isIn("HYBRID", "KEYWORD_ONLY");
    }

    @Test
    void aRunningJobBlocksAnotherAndCanBeCancelled() {
        embeddingsReply(r -> new Reply(200, StubAiServer.embeddings(r.body()), Duration.ofMillis(700)));
        JsonNode job = body(post(admin, "/api/ai/embeddings/rebuild", Map.of("full", true)), 202);
        assertThat(job.get("status").asString()).isEqualTo("RUNNING");
        assertThat(detail(post(admin, "/api/ai/embeddings/rebuild", Map.of()), 409)).contains("already running");
        JsonNode cancelling = body(post(admin, "/api/ai/embeddings/jobs/" + job.get("id").asLong() + "/cancel",
                Map.of()), 200);
        assertThat(cancelling.get("cancelRequested").asBoolean()).isTrue();
        assertThat(finished(job.get("id").asLong()).get("status").asString()).isEqualTo("CANCELLED");
    }

    @Test
    void onlyAdministratorsManageEmbeddingsAndRestartsFailRunningJobs() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        assertThat(get(analyst, "/api/ai/embeddings/status")).hasStatus(403);
        assertThat(post(analyst, "/api/ai/embeddings/rebuild", Map.of())).hasStatus(403);

        long id = platform.sql("insert into ai_embedding_job (status, model, full_rebuild, triggered_by) "
                + "values ('RUNNING', 'stub-embed', false, 'test') returning id").query(Long.class).single();
        jobs.failInterruptedJobs();
        JsonNode job = body(get(admin, "/api/ai/embeddings/jobs/" + id), 200);
        assertThat(job.get("status").asString()).isEqualTo("FAILED");
        assertThat(job.get("lastError").asString()).contains("restart");
    }

    @Test
    void vectorsOfAnotherModelAreIgnoredUntilARebuild() {
        platform.sql("""
                        insert into ai_embedding (object_key, object_type, model, dimension, content_hash, embedding)
                        values ('TABLE:0', 'TABLE', 'old-local-embed', 3, 'h', cast('[1,2,3]' as vector))""")
                .update();
        JsonNode stale = status();
        assertThat(stale.get("retrievalMode").asString()).isEqualTo("KEYWORD_ONLY");
        assertThat(stale.get("reason").asString()).isEqualTo("REINDEX_REQUIRED");
        assertThat(stale.get("message").asString()).contains("old-local-embed").contains("stub-embed");
        assertThat(stale.get("dimension").isNull()).isTrue();

        JsonNode rebuilt = rebuild(false);
        assertThat(rebuilt.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(rebuilt.get("removed").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(platform.sql("select count(*) from ai_embedding where model = 'old-local-embed'")
                .query(Integer.class).single()).isZero();
        assertThat(status().get("retrievalMode").asString()).isEqualTo("HYBRID");
    }
}
