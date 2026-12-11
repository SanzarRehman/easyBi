package com.easybi.catalog.scan;

import com.easybi.audit.AuditService;
import com.easybi.catalog.scan.CatalogWriter.WriteResult;
import com.easybi.common.ApiException;
import com.easybi.connection.ConnectionRepository;
import com.easybi.connection.DataConnection;
import com.easybi.connection.SourceHandle;
import com.easybi.connection.SourceRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Starts metadata scans of a connection and tracks them as jobs (META-09, META-10, META-13, META-14, META-15).
 *
 * <p>A scan runs in the background; the caller gets the job id immediately and polls its status. A partial
 * unique index on running jobs guarantees two scans of the same connection never overlap, even across instances.
 * Jobs carry the connection key as {@code source_id}. The methods without a key scan the bootstrap source.
 */
@Service
public class ScanService {

    private static final Logger log = LoggerFactory.getLogger(ScanService.class);
    static final String SYSTEM_ACTOR = "system";

    public enum ScanType { FULL, INCREMENTAL }

    private final SourceRegistry sources;
    private final ConnectionRepository connections;
    private final CatalogWriter writer;
    private final JdbcClient jdbc;
    private final AuditService audit;
    private final Executor executor;
    private final FailedObjects failedObjects;
    private final ApplicationEventPublisher events;

    public ScanService(SourceRegistry sources, ConnectionRepository connections, CatalogWriter writer,
                       JdbcClient jdbc, AuditService audit, @Qualifier("applicationTaskExecutor") Executor executor,
                       FailedObjects failedObjects, ApplicationEventPublisher events) {
        this.sources = sources;
        this.connections = connections;
        this.writer = writer;
        this.jdbc = jdbc;
        this.audit = audit;
        this.executor = executor;
        this.failedObjects = failedObjects;
        this.events = events;
    }

    /**
     * Published after a scan succeeded, on the scanning thread, so follow-up steps (view lineage, relationship
     * discovery, graph sync) see the new catalog. {@code changed}: tables added, changed or removed.
     */
    public record CatalogScanned(String connectionKey, long scanJobId, String scanType, int changed) {
    }

    /** Thrown when a scan of the source is already running. */
    public static class ScanAlreadyRunningException extends RuntimeException {
        public ScanAlreadyRunningException() {
            super("A metadata scan is already running");
        }
    }

    /** Registers a scan job of the bootstrap source and starts it in the background. Returns the job id. */
    public long startScan(ScanType type, String actor) {
        return startScan(bootstrapKey(), type, actor);
    }

    /** Registers a scan job of the connection and starts it in the background. Returns the job id. */
    public long startScan(String connectionKey, ScanType type, String actor) {
        long jobId = createJob(connectionKey, type, actor);
        audit.record(actor, "METADATA_SCAN_STARTED", "SCAN_JOB", jobId,
                Map.of("type", type.name(), "connection", connectionKey));
        executor.execute(() -> runScan(connectionKey, jobId, type, actor));
        return jobId;
    }

    /** Scans the bootstrap source on the calling thread. Used by tests. */
    public long runScanNow(ScanType type, String actor) {
        return runScanNow(bootstrapKey(), type, actor);
    }

    /** Scans the connection on the calling thread (scheduler, imports, tests). */
    public long runScanNow(String connectionKey, ScanType type, String actor) {
        long jobId = createJob(connectionKey, type, actor);
        audit.record(actor, "METADATA_SCAN_STARTED", "SCAN_JOB", jobId,
                Map.of("type", type.name(), "connection", connectionKey));
        runScan(connectionKey, jobId, type, actor);
        return jobId;
    }

    private String bootstrapKey() {
        return sources.bootstrapKey().orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST,
                "No source is configured on the server; choose the connection to scan (connectionId)"));
    }

    private long createJob(String connectionKey, ScanType type, String actor) {
        return createJob(connectionKey, type.name(), actor);
    }

    private long createJob(String connectionKey, String type, String actor) {
        try {
            return jdbc.sql("""
                            insert into bi_scan_job (source_id, scan_type, status, triggered_by)
                            values (?, ?, 'RUNNING', ?) returning id""")
                    .params(connectionKey, type, actor)
                    .query(Long.class).single();
        } catch (DuplicateKeyException e) {
            throw new ScanAlreadyRunningException();
        }
    }

    void runScan(String connectionKey, long jobId, ScanType type, String actor) {
        Instant start = Instant.now();
        Long connectionId = null;
        try {
            SourceHandle source = sources.forKey(connectionKey);
            connectionId = source.connectionId();
            SourceSnapshot snapshot = source.metadataAdapter().readSnapshot(source.schemaFilter());
            WriteResult result = writer.apply(connectionKey, jobId, type == ScanType.FULL, snapshot);
            failedObjects.record(connectionKey, jobId, snapshot.issuesWithDerived(), FailedObjects.SCAN_STAGES, null);
            finishJob(connectionKey, jobId, type.name(), actor, start, snapshot, result);
            connections.recordHealth(connectionId, true, null);
        } catch (RuntimeException e) {
            fail(connectionKey, jobId, type.name(), actor, connectionId, e);
        }
    }

    /**
     * Rescans only objects that failed before (META-15): the schemas they live in are read again, and only the
     * failed schemas and tables are written back. Nothing else in the catalog changes. Returns the job id.
     */
    public long startRetry(String connectionKey, List<FailedObjects.FailedObject> objects, String actor) {
        if (objects.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "There are no failed objects to retry");
        }
        long jobId = createJob(connectionKey, "RETRY", actor);
        audit.record(actor, "METADATA_SCAN_STARTED", "SCAN_JOB", jobId, Map.of("type", "RETRY",
                "connection", connectionKey, "objects", objects.size()));
        executor.execute(() -> runRetry(connectionKey, jobId, objects, actor));
        return jobId;
    }

    void runRetry(String connectionKey, long jobId, List<FailedObjects.FailedObject> objects, String actor) {
        Instant start = Instant.now();
        Long connectionId = null;
        try {
            SourceHandle source = sources.forKey(connectionKey);
            connectionId = source.connectionId();
            Set<String> schemas = new TreeSet<>();
            Set<String> wholeSchemas = new HashSet<>();
            Set<String> ids = new HashSet<>();
            for (FailedObjects.FailedObject o : objects) {
                schemas.add(o.schema());
                ids.add(o.canonicalId());
                if (o.name() == null) {
                    wholeSchemas.add(o.schema());
                }
            }
            SchemaFilter onlyThese = new SchemaFilter(List.copyOf(schemas), List.of());
            SourceSnapshot read = source.metadataAdapter().readSnapshot(onlyThese);
            SourceSnapshot partial = new SourceSnapshot(read.sourceVersion(),
                    read.schemas().stream().filter(s -> schemas.contains(s.name())
                            && source.schemaFilter().accepts(s.name())).toList(),
                    read.tables().stream().filter(t -> wholeSchemas.contains(t.schema())
                            || ids.contains(CanonicalIds.table(connectionKey, t.schema(), t.name()))).toList(),
                    read.issues().stream().filter(i -> schemas.contains(i.schema())).toList());
            WriteResult result = writer.applyPartial(connectionKey, jobId, partial);
            Set<String> retried = new HashSet<>(ids);
            partial.tables().forEach(t -> retried.add(CanonicalIds.table(connectionKey, t.schema(), t.name())));
            List<SourceSnapshot.ObjectIssue> issues = partial.issuesWithDerived().stream()
                    .filter(i -> wholeSchemas.contains(i.schema())
                            || retried.contains(FailedObjects.canonicalId(connectionKey, i))).toList();
            failedObjects.record(connectionKey, jobId, issues, FailedObjects.SCAN_STAGES, retried);
            finishJob(connectionKey, jobId, "RETRY", actor, start, partial, result);
            connections.recordHealth(connectionId, true, null);
        } catch (RuntimeException e) {
            fail(connectionKey, jobId, "RETRY", actor, connectionId, e);
        }
    }

    private void finishJob(String connectionKey, long jobId, String type, String actor, Instant start,
                           SourceSnapshot snapshot, WriteResult result) {
        jdbc.sql("""
                        update bi_scan_job set status = 'SUCCEEDED', finished_at = now(), source_version = ?,
                               schemas_found = ?, tables_found = ?, columns_found = ?, added_count = ?,
                               changed_count = ?, removed_count = ?, unchanged_count = ?
                        where id = ?""")
                .params(truncate(snapshot.sourceVersion(), 200), snapshot.schemas().size(),
                        snapshot.tables().size(), snapshot.columnCount(), result.added(), result.changed(),
                        result.removed(), result.unchanged(), jobId)
                .update();
        long seconds = Duration.between(start, Instant.now()).toSeconds();
        log.info("Scan {} ({}) finished in {}s: {} tables, +{} ~{} -{}", jobId, type, seconds,
                snapshot.tables().size(), result.added(), result.changed(), result.removed());
        audit.record(actor, "METADATA_SCAN_SUCCEEDED", "SCAN_JOB", jobId, Map.of(
                "tables", snapshot.tables().size(), "added", result.added(), "changed", result.changed(),
                "removed", result.removed(), "seconds", seconds, "connection", connectionKey));
        try {
            events.publishEvent(new CatalogScanned(connectionKey, jobId, type,
                    result.added() + result.changed() + result.removed()));
        } catch (RuntimeException e) {
            // Follow-up steps record their own failures; they never fail the scan.
            log.warn("A step after scan {} of '{}' failed: {}", jobId, connectionKey, describe(e));
        }
    }

    private void fail(String connectionKey, long jobId, String type, String actor, Long connectionId,
                      RuntimeException e) {
        log.error("Scan {} ({}) of '{}' failed", jobId, type, connectionKey, e);
        failJob(jobId, describe(e));
        if (connectionId != null) {
            connections.recordHealth(connectionId, false, SourceRegistry.safeMessage(e, Map.of()));
        }
        audit.record(actor, "METADATA_SCAN_FAILED", "SCAN_JOB", jobId, AuditService.Outcome.FAILURE,
                Map.of("error", describe(e)));
    }

    private void failJob(long jobId, String message) {
        jdbc.sql("update bi_scan_job set status = 'FAILED', finished_at = now(), error_message = ? where id = ?")
                .params(message, jobId).update();
    }

    /** A restart kills in-flight scans; mark them failed so a new scan can start (and the failure is visible). */
    @EventListener(ApplicationReadyEvent.class)
    public void failInterruptedScans() {
        int count = jdbc.sql("""
                        update bi_scan_job set status = 'FAILED', finished_at = now(),
                               error_message = 'Interrupted by an application restart'
                        where status = 'RUNNING'""")
                .update();
        if (count > 0) {
            log.warn("Marked {} interrupted scan job(s) as failed", count);
        }
    }

    /**
     * Periodic incremental scan of every enabled live database connection (META-14). Disabled unless
     * easybi.scan.cron is set. Imported connections are rescanned after each load instead.
     */
    @Scheduled(cron = "${easybi.scan.cron:-}")
    public void scheduledScan() {
        for (DataConnection connection : connections.list()) {
            if (!connection.usable() || !sources.isLive(connection)) {
                continue;
            }
            try {
                runScanNow(connection.key(), ScanType.INCREMENTAL, SYSTEM_ACTOR);
            } catch (ScanAlreadyRunningException e) {
                log.info("Skipping scheduled scan of '{}': another scan is running", connection.key());
            }
        }
    }

    /** Error text safe to show administrators: the exception type and message, without stack or credentials. */
    static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage() == null ? "" : root.getMessage();
        return truncate(root.getClass().getSimpleName() + ": " + message, 2000);
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
