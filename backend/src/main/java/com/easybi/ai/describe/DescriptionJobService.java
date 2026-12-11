package com.easybi.ai.describe;

import com.easybi.ai.AiGateway;
import com.easybi.ai.AiGateway.Feature;
import com.easybi.ai.describe.DescriptionApi.JobView;
import com.easybi.ai.provider.AiException;
import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.identity.AppUser;
import com.easybi.identity.UserRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * Describes many tables in the background: a schema, or every schema. One job runs at a time (enforced by the
 * database, across instances). A job works through the tables still in status NONE, one prompt per table, in id
 * order; it is idempotent and resumable: a table that got a description meanwhile is skipped, and a new job after
 * an interruption carries on with whatever is left. Per-table failures are counted and the job moves on; it stops
 * on configuration errors (credentials, model) or after {@value #MAX_CONSECUTIVE_FAILURES} failures in a row.
 */
@Service
public class DescriptionJobService {

    private static final Logger log = LoggerFactory.getLogger(DescriptionJobService.class);
    static final int MAX_CONSECUTIVE_FAILURES = 5;
    private static final Set<String> FATAL = Set.of("NOT_CONFIGURED", "PROVIDER_AUTH", "PROVIDER_REJECTED");

    private final JdbcClient jdbc;
    private final DescriptionService descriptions;
    private final AiGateway ai;
    private final UserRepository users;
    private final AuditService audit;
    private final Executor executor;

    public DescriptionJobService(JdbcClient jdbc, DescriptionService descriptions, AiGateway ai, UserRepository users,
                                 AuditService audit, @Qualifier("applicationTaskExecutor") Executor executor) {
        this.jdbc = jdbc;
        this.descriptions = descriptions;
        this.ai = ai;
        this.users = users;
        this.audit = audit;
        this.executor = executor;
    }

    public long start(AppUser user, Long schemaId, Boolean onlyWithoutComment) {
        ai.requireEnabled(Feature.TABLE_DESCRIPTION);
        boolean uncommentedOnly = onlyWithoutComment == null || onlyWithoutComment;
        if (schemaId != null && !jdbc.sql("select exists (select 1 from bi_schema where id = ? and status = 'ACTIVE')")
                .param(schemaId).query(Boolean.class).single()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Schema not found");
        }
        int total = jdbc.sql("select count(*) from bi_table t where " + SCOPE)
                .param("last", 0L).param("schemaId", schemaId).param("uncommentedOnly", uncommentedOnly)
                .query(Integer.class).single();
        long id;
        try {
            id = jdbc.sql("""
                            insert into bi_ai_description_job (schema_id, only_without_comment, status, triggered_by,
                                                               triggered_by_user_id, total_tables)
                            values (?, ?, 'RUNNING', ?, ?, ?) returning id""")
                    .params(schemaId, uncommentedOnly, user.username(), user.id(), total)
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "A description job is already running");
        }
        audit.record(user.username(), "AI_DESCRIPTION_JOB_STARTED", "AI_DESCRIPTION_JOB", id, Map.of(
                "schemaId", schemaId == null ? "ALL" : schemaId, "onlyWithoutComment", uncommentedOnly,
                "tables", total));
        executor.execute(() -> run(id));
        return id;
    }

    /** Tables still to describe, after {@code :last} in id order. */
    private static final String SCOPE = """
            t.status = 'ACTIVE' and t.ai_status = 'NONE' and t.id > :last
            and (cast(:schemaId as bigint) is null or t.schema_id = :schemaId)
            and (not :uncommentedOnly or t.db_comment is null or btrim(t.db_comment) = '')""";

    void run(long jobId) {
        JobView job = get(jobId);
        String actor = job.triggeredBy();
        AppUser owner = jdbc.sql("select triggered_by_user_id from bi_ai_description_job where id = ?").param(jobId)
                .query((rs, i) -> rs.getObject(1, Long.class)).optional()
                .flatMap(Optional::ofNullable)
                .flatMap(users::findById).map(UserRepository.UserRow::user).orElse(null);
        long last = 0;
        int consecutiveFailures = 0;
        String outcome = "SUCCEEDED";
        String lastError = null;
        try {
            while (true) {
                if (cancelRequested(jobId)) {
                    outcome = "CANCELLED";
                    break;
                }
                Long next = jdbc.sql("select t.id from bi_table t where " + SCOPE + " order by t.id limit 1")
                        .param("last", last).param("schemaId", job.schemaId())
                        .param("uncommentedOnly", job.onlyWithoutComment())
                        .query(Long.class).optional().orElse(null);
                if (next == null) {
                    break;
                }
                last = next;
                boolean ok;
                try {
                    descriptions.describe(owner, actor, next);
                    ok = true;
                    consecutiveFailures = 0;
                } catch (ApiException e) {
                    ok = false;
                    consecutiveFailures++;
                    lastError = "Table " + next + ": " + e.getMessage();
                    if (e instanceof AiException ai && FATAL.contains(ai.reason())) {
                        outcome = "FAILED";
                        progress(jobId, false, lastError);
                        break;
                    }
                    if (e instanceof AiException ai && "PROVIDER_RATE_LIMIT".equals(ai.reason())) {
                        pause();
                    }
                }
                progress(jobId, ok, lastError);
                if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    outcome = "FAILED";
                    lastError = "Stopped after " + MAX_CONSECUTIVE_FAILURES + " failures in a row. " + lastError;
                    break;
                }
            }
        } catch (RuntimeException e) {
            log.error("Description job {} failed", jobId, e);
            outcome = "FAILED";
            lastError = "Unexpected error: " + e.getClass().getSimpleName();
        }
        finish(jobId, outcome, lastError);
        JobView done = get(jobId);
        audit.record(actor, "AI_DESCRIPTION_JOB_FINISHED", "AI_DESCRIPTION_JOB", jobId,
                "SUCCEEDED".equals(outcome) || "CANCELLED".equals(outcome) ? AuditService.Outcome.SUCCESS
                        : AuditService.Outcome.FAILURE,
                Map.of("status", outcome, "processed", done.processed(), "described", done.described(),
                        "failed", done.failed()));
    }

    private void progress(long jobId, boolean described, String lastError) {
        jdbc.sql("""
                        update bi_ai_description_job set processed = processed + 1,
                               described = described + case when ? then 1 else 0 end,
                               failed = failed + case when ? then 0 else 1 end, last_error = ?
                        where id = ?""")
                .params(described, described, truncate(lastError), jobId).update();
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
                   j.finished_at, j.last_error
            from bi_ai_description_job j left join bi_schema s on s.id = j.schema_id""";

    private JobView map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new JobView(rs.getLong("id"), rs.getObject("schema_id", Long.class), rs.getString("schema_name"),
                rs.getBoolean("only_without_comment"), rs.getString("status"), rs.getString("triggered_by"),
                rs.getInt("total_tables"), rs.getInt("processed"), rs.getInt("described"), rs.getInt("failed"),
                rs.getBoolean("cancel_requested"), rs.getObject("started_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class), rs.getString("last_error"));
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
