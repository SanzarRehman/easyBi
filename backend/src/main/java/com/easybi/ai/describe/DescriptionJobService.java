package com.easybi.ai.describe;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.AiProperties;
import com.easybi.ai.describe.DescriptionApi.JobMode;
import com.easybi.ai.describe.DescriptionApi.JobRequest;
import com.easybi.ai.describe.DescriptionApi.JobView;
import com.easybi.ai.embedding.EmbeddingJobService;
import com.easybi.ai.provider.AiException;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.UserRepository;
import com.easybi.profile.ProfileService;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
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
 * Describes many tables in the background: a schema, or every schema. One job runs at a time (enforced by the
 * database, across instances). A job first profiles the tables in scope that have no profile yet (when
 * {@code profileFirst}), so descriptions can draw on statistics, then describes them, a few at a time
 * ({@code easybi.ai.descriptions.job-concurrency}), one prompt per table, in id order. MISSING jobs take the tables
 * still without an AI description; REFRESH_DRAFTS jobs also redo unreviewed drafts written before the job started.
 * Jobs are idempotent and resumable: a table that got a description meanwhile is skipped, and a new job after an
 * interruption carries on with whatever is left. Per-table failures are counted and the job moves on; it stops on
 * configuration errors (credentials, model), after {@value #MAX_CONSECUTIVE_FAILURES} failures in a row, or once
 * the model has used the job's token budget. When it described anything and an embedding model is set, it starts
 * an incremental embedding rebuild so search sees the new text.
 */
@Service
public class DescriptionJobService {

    private static final Logger log = LoggerFactory.getLogger(DescriptionJobService.class);
    static final int MAX_CONSECUTIVE_FAILURES = 5;
    static final long MIN_TOKEN_BUDGET = 1_000;
    private static final Set<String> FATAL = Set.of("NOT_CONFIGURED", "PROVIDER_AUTH", "PROVIDER_REJECTED");

    private final JdbcClient jdbc;
    private final DescriptionService descriptions;
    private final AiGateway ai;
    private final UserRepository users;
    private final AuditService audit;
    private final Executor executor;
    private final ProfileService profiles;
    private final EmbeddingJobService embeddings;
    private final int concurrency;
    private final boolean refreshSearch;

    public DescriptionJobService(JdbcClient jdbc, DescriptionService descriptions, AiGateway ai, UserRepository users,
                                 AuditService audit, @Qualifier("applicationTaskExecutor") Executor executor,
                                 ProfileService profiles, EmbeddingJobService embeddings, AiProperties properties) {
        this.jdbc = jdbc;
        this.descriptions = descriptions;
        this.ai = ai;
        this.users = users;
        this.audit = audit;
        this.executor = executor;
        this.profiles = profiles;
        this.embeddings = embeddings;
        this.concurrency = properties.descriptions().jobConcurrency();
        this.refreshSearch = properties.descriptions().refreshSearch();
    }

    public long start(AppUser user, Long schemaId, Boolean onlyWithoutComment) {
        return start(user, new JobRequest(schemaId, onlyWithoutComment));
    }

    public long start(AppUser user, JobRequest request) {
        ai.requireEnabled(Feature.TABLE_DESCRIPTION);
        Long schemaId = request.schemaId();
        boolean uncommentedOnly = request.onlyWithoutComment() == null || request.onlyWithoutComment();
        JobMode mode = request.mode() == null ? JobMode.MISSING : request.mode();
        boolean profileFirst = request.profileFirst() == null || request.profileFirst();
        Long budget = request.tokenBudget();
        if (budget != null && budget < MIN_TOKEN_BUDGET) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The token budget must be at least " + MIN_TOKEN_BUDGET);
        }
        if (schemaId != null && !jdbc.sql("select exists (select 1 from bi_schema where id = ? and status = 'ACTIVE')")
                .param(schemaId).query(Boolean.class).single()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Schema not found");
        }
        int total = jdbc.sql("select count(*) from bi_table t where " + SCOPE)
                .param("last", 0L).param("schemaId", schemaId).param("uncommentedOnly", uncommentedOnly)
                .param("refresh", mode == JobMode.REFRESH_DRAFTS).param("since", OffsetDateTime.now())
                .query(Integer.class).single();
        long id;
        try {
            id = jdbc.sql("""
                            insert into bi_ai_description_job (schema_id, only_without_comment, status, triggered_by,
                                                               triggered_by_user_id, total_tables, mode,
                                                               profile_first, token_budget)
                            values (?, ?, 'RUNNING', ?, ?, ?, ?, ?, ?) returning id""")
                    .params(schemaId, uncommentedOnly, user.username(), user.id(), total, mode.name(), profileFirst,
                            budget)
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A description job is already running");
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("schemaId", schemaId == null ? "ALL" : schemaId);
        details.put("onlyWithoutComment", uncommentedOnly);
        details.put("mode", mode.name());
        details.put("profileFirst", profileFirst);
        details.put("tokenBudget", budget == null ? "NONE" : budget);
        details.put("tables", total);
        audit.record(user.username(), "AI_DESCRIPTION_JOB_STARTED", "AI_DESCRIPTION_JOB", id, details);
        executor.execute(() -> run(id));
        return id;
    }

    /** Tables still to describe, after {@code :last} in id order. */
    private static final String SCOPE = """
            t.status = 'ACTIVE' and t.id > :last
            and (t.ai_status = 'NONE' or (:refresh and t.ai_status = 'SUGGESTED'
                 and (t.ai_generated_at is null or t.ai_generated_at < :since)))
            and (cast(:schemaId as bigint) is null or t.schema_id = :schemaId)
            and (not :uncommentedOnly or t.db_comment is null or btrim(t.db_comment) = '')""";

    void run(long jobId) {
        JobView job = get(jobId);
        String actor = job.triggeredBy();
        AppUser owner = jdbc.sql("select triggered_by_user_id from bi_ai_description_job where id = ?").param(jobId)
                .query((rs, i) -> rs.getObject(1, Long.class)).optional()
                .flatMap(Optional::ofNullable)
                .flatMap(users::findById).map(UserRepository.UserRow::user).orElse(null);
        Run state = new Run(job);
        try {
            if (job.profileFirst()) {
                try {
                    profiles.profileMissing(actor, eligible(job, 0L, Integer.MAX_VALUE));
                } catch (RuntimeException e) {
                    log.warn("Profiling before description job {} failed: {}", jobId, e.getMessage());
                }
            }
            ConcurrentLinkedQueue<Long> queue = new ConcurrentLinkedQueue<>(eligible(job, 0L, Integer.MAX_VALUE));
            try (ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor()) {
                for (int i = 0; i < concurrency; i++) {
                    workers.execute(() -> {
                        try {
                            work(jobId, job, owner, actor, queue, state);
                        } catch (RuntimeException | Error e) {
                            log.error("Description job {} worker failed", jobId, e);
                            state.stop("FAILED", "Unexpected error: " + e.getClass().getSimpleName());
                        }
                    });
                }
            }
        } catch (RuntimeException e) {
            log.error("Description job {} failed", jobId, e);
            state.stop("FAILED", "Unexpected error: " + e.getClass().getSimpleName());
        }
        String outcome = state.outcome.get() == null ? "SUCCEEDED" : state.outcome.get();
        finish(jobId, outcome, state.lastError.get());
        JobView done = get(jobId);
        audit.record(actor, "AI_DESCRIPTION_JOB_FINISHED", "AI_DESCRIPTION_JOB", jobId,
                "FAILED".equals(outcome) ? AuditService.Outcome.FAILURE : AuditService.Outcome.SUCCESS,
                Map.of("status", outcome, "processed", done.processed(), "described", done.described(),
                        "failed", done.failed(), "tokensUsed", done.tokensUsed()));
        if (done.described() > 0) {
            refreshSearch(owner, jobId);
        }
    }

    /** Shared state of one job's workers. The first stop wins. */
    private static final class Run {
        final AtomicReference<String> outcome = new AtomicReference<>();
        final AtomicReference<String> lastError = new AtomicReference<>();
        final AtomicInteger consecutiveFailures = new AtomicInteger();
        final AtomicLong tokens = new AtomicLong();
        final Long budget;

        Run(JobView job) {
            this.budget = job.tokenBudget();
            this.tokens.set(job.tokensUsed());
        }

        void stop(String status, String error) {
            if (outcome.compareAndSet(null, status) && error != null) {
                lastError.set(error);
            }
        }

        boolean stopped() {
            return outcome.get() != null;
        }
    }

    private void work(long jobId, JobView job, AppUser owner, String actor, ConcurrentLinkedQueue<Long> queue,
                      Run state) {
        Long next;
        while (!state.stopped() && (next = queue.poll()) != null) {
            if (cancelRequested(jobId)) {
                state.stop("CANCELLED", null);
                return;
            }
            if (state.budget != null && state.tokens.get() >= state.budget) {
                state.stop("BUDGET_REACHED", "Stopped at the token budget of " + state.budget);
                return;
            }
            if (!stillEligible(job, next)) {
                continue;
            }
            boolean ok;
            long used = 0;
            String error = null;
            try {
                used = descriptions.describe(owner, actor, next);
                ok = true;
                state.consecutiveFailures.set(0);
            } catch (ApiException e) {
                ok = false;
                error = "Table " + next + ": " + e.getMessage();
                state.lastError.set(error);
                if (e instanceof AiException ai && FATAL.contains(ai.reason())) {
                    progress(jobId, false, 0, error);
                    state.stop("FAILED", error);
                    return;
                }
                if (e instanceof AiException ai && "PROVIDER_RATE_LIMIT".equals(ai.reason())) {
                    pause();
                }
                if (state.consecutiveFailures.incrementAndGet() >= MAX_CONSECUTIVE_FAILURES) {
                    progress(jobId, false, 0, error);
                    state.stop("FAILED", "Stopped after " + MAX_CONSECUTIVE_FAILURES + " failures in a row. "
                            + error);
                    return;
                }
            } catch (RuntimeException e) {
                // A database or source error on one table: count it and move on, like a model error.
                log.warn("Describing table {} failed", next, e);
                ok = false;
                error = "Table " + next + ": unexpected " + e.getClass().getSimpleName();
                state.lastError.set(error);
                if (state.consecutiveFailures.incrementAndGet() >= MAX_CONSECUTIVE_FAILURES) {
                    progress(jobId, false, 0, error);
                    state.stop("FAILED", "Stopped after " + MAX_CONSECUTIVE_FAILURES + " failures in a row. "
                            + error);
                    return;
                }
            }
            state.tokens.addAndGet(used);
            progress(jobId, ok, used, error);
        }
    }

    /** Ids of the tables in the job's scope, in id order. */
    private List<Long> eligible(JobView job, long last, int limit) {
        return jdbc.sql("select t.id from bi_table t where " + SCOPE + " order by t.id limit :limit")
                .param("last", last).param("schemaId", job.schemaId())
                .param("uncommentedOnly", job.onlyWithoutComment())
                .param("refresh", job.mode() == JobMode.REFRESH_DRAFTS).param("since", job.startedAt())
                .param("limit", limit)
                .query(Long.class).list();
    }

    private boolean stillEligible(JobView job, long tableId) {
        return jdbc.sql("select exists (select 1 from bi_table t where t.id = :id and " + SCOPE + ")")
                .param("id", tableId).param("last", 0L).param("schemaId", job.schemaId())
                .param("uncommentedOnly", job.onlyWithoutComment())
                .param("refresh", job.mode() == JobMode.REFRESH_DRAFTS).param("since", job.startedAt())
                .query(Boolean.class).single();
    }

    /** New descriptions change what search should find: re-embed what changed, when an embedding model is set. */
    private void refreshSearch(AppUser owner, long jobId) {
        if (!refreshSearch || owner == null || !ai.embeddingsConfigured()) {
            return;
        }
        try {
            embeddings.start(owner, false);
        } catch (ApiException e) {
            log.info("Description job {}: search index not refreshed: {}", jobId, e.getMessage());
        }
    }

    private void progress(long jobId, boolean described, long tokens, String lastError) {
        jdbc.sql("""
                        update bi_ai_description_job set processed = processed + 1,
                               described = described + case when ? then 1 else 0 end,
                               failed = failed + case when ? then 0 else 1 end,
                               tokens_used = tokens_used + ?, last_error = coalesce(?, last_error)
                        where id = ?""")
                .params(described, described, tokens, truncate(lastError), jobId).update();
    }

    private void finish(long jobId, String status, String lastError) {
        jdbc.sql("""
                        update bi_ai_description_job set status = ?, finished_at = now(),
                               last_error = coalesce(?, last_error)
                        where id = ?""")
                .params(status, truncate(lastError), jobId).update();
    }

    private boolean cancelRequested(long jobId) {
        return jdbc.sql("select cancel_requested from bi_ai_description_job where id = ?").param(jobId)
                .query(Boolean.class).single();
    }

    private static void pause() {
        try {
            Thread.sleep(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void cancel(AppUser user, long jobId) {
        JobView job = get(jobId);
        if (!"RUNNING".equals(job.status())) {
            throw new ApiException(HttpStatus.CONFLICT, "This job is not running");
        }
        jdbc.sql("update bi_ai_description_job set cancel_requested = true where id = ?").param(jobId).update();
        audit.record(user.username(), "AI_DESCRIPTION_JOB_CANCELLED", "AI_DESCRIPTION_JOB", jobId, Map.of());
    }

    public JobView get(long jobId) {
        return jdbc.sql(SELECT + " where j.id = ?").param(jobId).query(this::map).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Job not found"));
    }

    public List<JobView> list(int limit) {
        return jdbc.sql(SELECT + " order by j.id desc limit ?").param(Math.clamp(limit, 1, 100)).query(this::map)
                .list();
    }

    static final String INTERRUPTED = "Interrupted by restart";

    /**
     * A restart (or a killed process) stops a running job; mark it failed so a new one can start and carry on with
     * the tables still left. Progress counters are kept.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedJobs() {
        int count = jdbc.sql("""
                        update bi_ai_description_job set status = 'FAILED', finished_at = now(), last_error = ?
                        where status = 'RUNNING'""").param(INTERRUPTED).update();
        if (count > 0) {
            log.warn("Marked {} interrupted AI description job(s) as failed", count);
        }
    }

    private static final String SELECT = """
            select j.id, j.schema_id, s.name as schema_name, j.only_without_comment, j.status, j.triggered_by,
                   j.total_tables, j.processed, j.described, j.failed, j.cancel_requested, j.started_at,
                   j.finished_at, j.last_error, j.mode, j.profile_first, j.token_budget, j.tokens_used
            from bi_ai_description_job j left join bi_schema s on s.id = j.schema_id""";

    private JobView map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new JobView(rs.getLong("id"), rs.getObject("schema_id", Long.class), rs.getString("schema_name"),
                rs.getBoolean("only_without_comment"), rs.getString("status"), rs.getString("triggered_by"),
                rs.getInt("total_tables"), rs.getInt("processed"), rs.getInt("described"), rs.getInt("failed"),
                rs.getBoolean("cancel_requested"), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class), rs.getString("last_error"),
                JobMode.valueOf(rs.getString("mode")), rs.getBoolean("profile_first"),
                rs.getObject("token_budget", Long.class), rs.getLong("tokens_used"));
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
