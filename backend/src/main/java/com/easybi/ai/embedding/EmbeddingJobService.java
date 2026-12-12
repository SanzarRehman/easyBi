package com.easybi.ai.embedding;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.embedding.EmbeddingApi.JobView;
import com.easybi.ai.embedding.EmbeddingDocuments.Document;
import com.easybi.ai.embedding.EmbeddingStore.Stored;
import com.easybi.ai.provider.AiException;
import com.easybi.ai.provider.EmbeddingTask;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Embeds the catalog, glossary and datasets in the background. One job runs at a time (enforced by the database).
 * A job collects every object in scope, embeds only those whose text changed since they were last embedded with
 * the current model (all of them with {@code full}), in batches of {@code batch-size} texts, at most
 * {@code requests-per-minute} requests a minute. A rate-limited or failed batch is retried with a growing pause;
 * configuration errors (credentials, model) stop the job. Embeddings of objects that are gone, and of other models,
 * are removed. Finally the vector index for the dimension is created if missing.
 */
@Service
public class EmbeddingJobService {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingJobService.class);
    static final int MAX_CONSECUTIVE_FAILED_BATCHES = 3;
    private static final Set<String> FATAL = Set.of("NOT_CONFIGURED", "PROVIDER_AUTH", "PROVIDER_REJECTED",
            "UNSUPPORTED", "DECLINED");

    /** Pauses between requests; tests replace it so they need not wait. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final JdbcClient jdbc;
    private final AiGateway ai;
    private final EmbeddingDocuments documents;
    private final EmbeddingStore store;
    private final VectorSupport vectors;
    private final EmbeddingProperties properties;
    private final AuditService audit;
    private final Executor executor;
    private volatile Sleeper sleeper = Thread::sleep;
    private volatile long retryPauseMillis = 2_000;

    public EmbeddingJobService(JdbcClient jdbc, AiGateway ai, EmbeddingDocuments documents, EmbeddingStore store,
                               VectorSupport vectors, EmbeddingProperties properties, AuditService audit,
                               @Qualifier("applicationTaskExecutor") Executor executor) {
        this.jdbc = jdbc;
        this.ai = ai;
        this.documents = documents;
        this.store = store;
        this.vectors = vectors;
        this.properties = properties;
        this.audit = audit;
        this.executor = executor;
    }

    void pacing(Sleeper sleeper, long retryPauseMillis) {
        this.sleeper = sleeper;
        this.retryPauseMillis = retryPauseMillis;
    }

    public JobView start(AppUser user, boolean full) {
        ai.requireEnabled(Feature.EMBEDDING);
        if (!ai.embeddingsConfigured()) {
            throw new ApiException(HttpStatus.CONFLICT, "No embedding model is configured on the metadata AI channel "
                    + "(easybi.ai.metadata.embedding-model or easybi.ai.embedding-model), or its provider cannot embed");
        }
        if (!vectors.available()) {
            throw new ApiException(HttpStatus.CONFLICT, "The platform database has no pgvector extension; "
                    + "embeddings cannot be stored");
        }
        String model = ai.embeddingModel();
        long id;
        try {
            id = jdbc.sql("""
                            insert into ai_embedding_job (status, model, full_rebuild, triggered_by,
                                                          triggered_by_user_id)
                            values ('RUNNING', ?, ?, ?, ?) returning id""")
                    .params(model, full, user.username(), user.id()).query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "An embedding job is already running");
        }
        audit.record(user.username(), "AI_EMBEDDING_JOB_STARTED", "AI_EMBEDDING_JOB", id,
                Map.of("model", model, "full", full));
        executor.execute(() -> run(id));
        return get(id);
    }

    void run(long jobId) {
        JobView job = get(jobId);
        String outcome = "SUCCEEDED";
        String lastError = null;
        try {
            lastError = embedAll(job);
            if (cancelRequested(jobId)) {
                outcome = "CANCELLED";
            } else if (lastError != null && lastError.startsWith(STOPPED)) {
                outcome = "FAILED";
            }
        } catch (RuntimeException e) {
            log.error("Embedding job {} failed", jobId, e);
            outcome = "FAILED";
            lastError = "Unexpected error: " + e.getClass().getSimpleName();
        }
        jdbc.sql("""
                        update ai_embedding_job set status = ?, finished_at = now(),
                               last_error = coalesce(?, last_error) where id = ?""")
                .params(outcome, truncate(lastError), jobId).update();
        JobView done = get(jobId);
        audit.record(job.triggeredBy(), "AI_EMBEDDING_JOB_FINISHED", "AI_EMBEDDING_JOB", jobId,
                "FAILED".equals(outcome) ? AuditService.Outcome.FAILURE : AuditService.Outcome.SUCCESS,
                Map.of("status", outcome, "embedded", done.embedded(), "unchanged", done.unchanged(),
                        "removed", done.removed(), "failed", done.failed(), "requests", done.requests()));
    }

    static final String STOPPED = "Stopped: ";

    /** Does the work; returns the last error (prefixed {@link #STOPPED} when the job had to stop), or null. */
    private String embedAll(JobView job) {
        String model = job.model();
        List<Document> all = documents.collect();
        Map<String, Stored> stored = store.existing(model);
        Set<String> keys = new HashSet<>();
        List<Document> todo = new ArrayList<>();
        int unchanged = 0;
        for (Document d : all) {
            keys.add(d.key());
            Stored s = stored.get(d.key());
            boolean dimensionOk = s != null && (properties.dimensions() == null
                    || s.dimension() == properties.dimensions());
            if (!job.fullRebuild() && s != null && s.hash().equals(d.hash()) && dimensionOk) {
                unchanged++;
            } else {
                todo.add(d);
            }
        }
        int removed = store.removeExcept(model, keys) + store.removeOtherModels(model);
        jdbc.sql("update ai_embedding_job set total = ?, unchanged = ?, processed = ?, removed = ? where id = ?")
                .params(all.size(), unchanged, unchanged, removed, job.id()).update();

        String lastError = null;
        int failedInRow = 0;
        long minInterval = 60_000L / properties.requestsPerMinute();
        long lastRequest = 0;
        Integer dimension = null;
        for (int i = 0; i < todo.size(); i += properties.batchSize()) {
            if (cancelRequested(job.id())) {
                return lastError;
            }
            List<Document> batch = todo.subList(i, Math.min(todo.size(), i + properties.batchSize()));
            List<float[]> result = null;
            for (int attempt = 0; attempt <= properties.maxRetries() && result == null; attempt++) {
                lastRequest = pace(lastRequest, minInterval);
                jdbc.sql("update ai_embedding_job set requests = requests + 1 where id = ?").param(job.id())
                        .update();
                try {
                    result = ai.embed(job.triggeredBy(), batch.stream().map(Document::text).toList(),
                            EmbeddingTask.DOCUMENT, properties.dimensions(), Map.of("jobId", job.id()));
                } catch (ApiException e) {
                    lastError = "Batch at " + i + ": " + e.getMessage();
                    if (e instanceof AiException a && FATAL.contains(a.reason())) {
                        progress(job.id(), 0, batch.size(), lastError);
                        return STOPPED + e.getMessage();
                    }
                    if (attempt < properties.maxRetries()) {
                        sleep(retryPauseMillis << attempt);
                    }
                }
            }
            if (result == null) {
                progress(job.id(), 0, batch.size(), lastError);
                if (++failedInRow >= MAX_CONSECUTIVE_FAILED_BATCHES) {
                    return STOPPED + MAX_CONSECUTIVE_FAILED_BATCHES + " batches in a row failed. " + lastError;
                }
                continue;
            }
            failedInRow = 0;
            for (int j = 0; j < batch.size(); j++) {
                store.save(batch.get(j), model, result.get(j));
                dimension = result.get(j).length;
            }
            progress(job.id(), batch.size(), 0, lastError);
        }
        Integer stored2 = dimension != null ? dimension : store.dimension(model);
        if (stored2 != null) {
            jdbc.sql("update ai_embedding_job set dimension = ? where id = ?").params(stored2, job.id()).update();
            int rows = store.counts(model).values().stream().mapToInt(Integer::intValue).sum();
            try {
                vectors.ensureIndex(stored2, properties.indexType(), rows);
            } catch (RuntimeException e) {
                log.warn("Could not create the vector index for dimension {}: {}", stored2, e.getMessage());
                lastError = "The vector index could not be created; search works without it";
            }
        }
        return lastError;
    }

    private long pace(long lastRequest, long minInterval) {
        long wait = lastRequest + minInterval - System.currentTimeMillis();
        if (lastRequest > 0 && wait > 0) {
            sleep(wait);
        }
        return System.currentTimeMillis();
    }

    private void sleep(long millis) {
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void progress(long jobId, int embedded, int failed, String lastError) {
        jdbc.sql("""
                        update ai_embedding_job set processed = processed + ?, embedded = embedded + ?,
                               failed = failed + ?, last_error = ? where id = ?""")
                .params(embedded + failed, embedded, failed, truncate(lastError), jobId).update();
    }

    private boolean cancelRequested(long jobId) {
        return jdbc.sql("select cancel_requested from ai_embedding_job where id = ?").param(jobId)
                .query(Boolean.class).single();
    }

    public JobView cancel(AppUser user, long jobId) {
        JobView job = get(jobId);
        if (!"RUNNING".equals(job.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "This job is not running");
        }
        jdbc.sql("update ai_embedding_job set cancel_requested = true where id = ?").param(jobId).update();
        audit.record(user.username(), "AI_EMBEDDING_JOB_CANCELLED", "AI_EMBEDDING_JOB", jobId, Map.of());
        return get(jobId);
    }

    public JobView get(long jobId) {
        return jdbc.sql(SELECT + " where id = ?").param(jobId).query(this::map).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Embedding job not found"));
    }

    public List<JobView> list(int limit) {
        return jdbc.sql(SELECT + " order by id desc limit ?").param(Math.clamp(limit, 1, 100)).query(this::map)
                .list();
    }

    public JobView latest() {
        return jdbc.sql(SELECT + " order by id desc limit 1").query(this::map).optional().orElse(null);
    }

    /** A restart stops a running job; it is marked failed so a new one can start (and skip what is done). */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedJobs() {
        int count = jdbc.sql("""
                        update ai_embedding_job set status = 'FAILED', finished_at = now(),
                               last_error = 'Interrupted by restart' where status = 'RUNNING'""").update();
        if (count > 0) {
            log.warn("Marked {} interrupted embedding job(s) as failed", count);
        }
    }

    private static final String SELECT = """
            select id, status, model, full_rebuild, triggered_by, total, processed, embedded, unchanged, removed,
                   failed, requests, dimension, cancel_requested, started_at, finished_at, last_error
            from ai_embedding_job""";

    private JobView map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new JobView(rs.getLong("id"), rs.getString("status"), rs.getString("model"),
                rs.getBoolean("full_rebuild"), rs.getString("triggered_by"), rs.getInt("total"),
                rs.getInt("processed"), rs.getInt("embedded"), rs.getInt("unchanged"), rs.getInt("removed"),
                rs.getInt("failed"), rs.getInt("requests"), rs.getObject("dimension", Integer.class),
                rs.getBoolean("cancel_requested"), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class), rs.getString("last_error"));
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
