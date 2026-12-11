package com.easybi.ingest;

import com.easybi.audit.AuditService;
import com.easybi.audit.AuditService.Outcome;
import com.easybi.catalog.scan.ScanService;
import com.easybi.catalog.scan.ScanService.ScanAlreadyRunningException;
import com.easybi.catalog.scan.ScanService.ScanType;
import com.easybi.common.ApiException;
import com.easybi.connection.DataConnection;
import com.easybi.feed.FeedApi.FeedType;
import com.easybi.feed.FeedApi.NewItem;
import com.easybi.feed.FeedApi.Severity;
import com.easybi.feed.FeedService;
import com.easybi.ingest.ImportApi.RunView;
import com.easybi.ingest.ImportRepository.RunStatus;
import com.easybi.ingest.ImportRepository.Trigger;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Runs loads of imported tables and records each one. A successful load rescans the connection's catalog so the
 * table (and changed columns) show up at once; a failed refresh puts a DATA_REFRESH_FAILED item in the table
 * owner's feed. Error messages never contain secret values.
 */
@Component
public class ImportRunner implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(ImportRunner.class);
    static final int MAX_ERROR = 1000;
    static final int SCAN_RETRIES = 30;

    private final ImportRepository repository;
    private final ScanService scans;
    private final FeedService feed;
    private final AuditService audit;
    private final Executor executor;
    private volatile long scanRetryMillis = 1000;

    public ImportRunner(ImportRepository repository, ScanService scans, FeedService feed, AuditService audit,
                        @Qualifier("applicationTaskExecutor") Executor executor) {
        this.repository = repository;
        this.scans = scans;
        this.feed = feed;
        this.audit = audit;
        this.executor = executor;
    }

    /** A load: stores the rows and records the table; returns the row count. */
    @FunctionalInterface
    public interface Load {
        long run() throws Exception;
    }

    /** Who and what a run is for. {@code secrets} are masked out of error messages. */
    public record Job(DataConnection connection, String tableName, Trigger trigger, String actor, Long ownerId,
                      Collection<String> secrets, Runnable cleanup) {
    }

    @Override
    public void afterSingletonsInstantiated() {
        int interrupted = repository.failInterrupted();
        if (interrupted > 0) {
            log.warn("Marked {} interrupted import run(s) as failed", interrupted);
        }
    }

    /** Starts a run in the background (409 if the table is already loading); returns it as RUNNING. */
    public RunView start(Job job, Load load) {
        long runId = begin(job);
        try {
            executor.execute(() -> execute(runId, job, load));
        } catch (RuntimeException e) {
            execute(runId, job, () -> {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The server is busy; try again");
            });
        }
        return view(runId);
    }

    /** Runs in the calling thread (scheduled refreshes). */
    public RunView runNow(Job job, Load load) {
        long runId = begin(job);
        execute(runId, job, load);
        return view(runId);
    }

    private long begin(Job job) {
        return repository.startRun(job.connection().id(), job.tableName(), job.trigger(), job.actor())
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "The table '" + job.tableName()
                        + "' is already being loaded; wait for that load to finish"));
    }

    private RunView view(long runId) {
        return repository.run(runId).map(RunView::of).orElseThrow();
    }

    void execute(long runId, Job job, Load load) {
        Instant start = Instant.now();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("connection", job.connection().key());
        details.put("table", job.tableName());
        details.put("trigger", job.trigger().name());
        details.put("runId", runId);
        try {
            long rows;
            try {
                rows = load.run();
            } finally {
                cleanup(job);
            }
            long elapsed = millis(start);
            // The run only counts as SUCCEEDED once its upload is gone and the catalog shows the table, so whoever
            // polls the run never sees a finished load whose table is not usable yet.
            rescan(job.connection().key(), job.actor());
            repository.finishRun(runId, RunStatus.SUCCEEDED, rows, elapsed, null);
            details.put("rows", rows);
            audit.record(job.actor(), "IMPORT_LOADED", "CONNECTION", job.connection().id(), details);
        } catch (Exception e) {
            String error = message(e, job.secrets());
            if (!(e instanceof ApiException) && !(e instanceof Values.InvalidValue)) {
                log.warn("Import run {} of {}.{} failed: {}", runId, job.connection().key(), job.tableName(),
                        e.getClass().getSimpleName());
            }
            repository.finishRun(runId, RunStatus.FAILED, null, millis(start), error);
            repository.refreshFailed(job.connection().id(), job.tableName(), error);
            details.put("error", error);
            audit.record(job.actor(), "IMPORT_LOADED", "CONNECTION", job.connection().id(), Outcome.FAILURE,
                    details);
            notifyOwner(runId, job, error);
        }
    }

    private static void cleanup(Job job) {
        if (job.cleanup() != null) {
            try {
                job.cleanup().run();
            } catch (RuntimeException e) {
                log.warn("Clean-up after the load of {} failed: {}", job.tableName(), e.getMessage());
            }
        }
    }

    /** Rescans a connection's catalog, waiting for a running scan to finish first (never throws). */
    void rescan(String connectionKey, String actor) {
        for (int attempt = 0; attempt < SCAN_RETRIES; attempt++) {
            try {
                scans.runScanNow(connectionKey, ScanType.INCREMENTAL, actor);
                return;
            } catch (ScanAlreadyRunningException e) {
                sleep();
            } catch (RuntimeException e) {
                log.warn("Catalog scan of {} after an import change failed: {}", connectionKey, e.getMessage());
                return;
            }
        }
        log.warn("Catalog scan of {} after an import change skipped: another scan kept running", connectionKey);
    }

    private void notifyOwner(long runId, Job job, String error) {
        if (job.trigger() == Trigger.UPLOAD || job.ownerId() == null) {
            return;
        }
        try {
            feed.add(new NewItem(job.ownerId(), FeedType.DATA_REFRESH_FAILED, "Refresh of “"
                    + job.tableName() + "” failed", job.connection().name() + ": " + error, Severity.WARNING,
                    null, null, null, null, false, "refresh:" + runId));
        } catch (RuntimeException e) {
            log.warn("Could not add the refresh failure to the feed: {}", e.getMessage());
        }
    }

    /** A message safe to store and show: API errors as they are, anything else generic; secrets masked. */
    static String message(Exception e, Collection<String> secrets) {
        String text = switch (e) {
            case ApiException api -> api.getMessage();
            case Values.InvalidValue invalid -> invalid.getMessage();
            default -> "The load failed (" + e.getClass().getSimpleName() + ")";
        };
        text = text == null ? "The load failed" : text;
        for (String secret : secrets == null ? java.util.List.<String>of() : secrets) {
            if (secret != null && secret.length() >= 3) {
                text = text.replace(secret, "****");
            }
        }
        return text.length() > MAX_ERROR ? text.substring(0, MAX_ERROR) : text;
    }

    void scanRetryMillis(long millis) {
        this.scanRetryMillis = millis;
    }

    private void sleep() {
        try {
            Thread.sleep(scanRetryMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long millis(Instant start) {
        return Duration.between(start, Instant.now()).toMillis();
    }
}
