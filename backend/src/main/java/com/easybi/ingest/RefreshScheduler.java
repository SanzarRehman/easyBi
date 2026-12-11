package com.easybi.ingest;

import com.easybi.common.AppClock;
import com.easybi.ingest.ImportRepository.ImportTable;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Refreshes scheduled API tables. Each poll claims due tables with {@code FOR UPDATE SKIP LOCKED} and moves their
 * next run forward in the same transaction, so with several instances each refresh runs once; the loads run after
 * the claim commits.
 */
@Component
public class RefreshScheduler {

    private static final Logger log = LoggerFactory.getLogger(RefreshScheduler.class);
    static final int CLAIM_BATCH = 10;
    static final int MAX_PER_POLL = 100;

    private final ImportRepository repository;
    private final ImportSchedules schedules;
    private final ImportService imports;
    private final AppClock clock;
    private final TransactionTemplate tx;
    private final boolean enabled;

    public RefreshScheduler(ImportRepository repository, ImportSchedules schedules, ImportService imports,
                            AppClock clock, TransactionTemplate tx,
                            @Value("${easybi.scheduler.enabled:true}") boolean enabled) {
        this.repository = repository;
        this.schedules = schedules;
        this.imports = imports;
        this.clock = clock;
        this.tx = tx;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${easybi.connectors.refresh.poll-millis:60000}",
            initialDelayString = "${easybi.connectors.refresh.initial-delay-millis:60000}")
    public void poll() {
        if (enabled) {
            runDue();
        }
    }

    /** Runs every due refresh; returns how many were started. */
    public int runDue() {
        int done = 0;
        while (done < MAX_PER_POLL) {
            List<ImportTable> claimed = claim();
            if (claimed.isEmpty()) {
                break;
            }
            for (ImportTable table : claimed) {
                try {
                    imports.refreshScheduled(table);
                } catch (RuntimeException e) {
                    log.warn("Scheduled refresh of table {} failed to start: {}", table.tableName(), e.getMessage());
                }
                done++;
            }
        }
        return done;
    }

    private List<ImportTable> claim() {
        return tx.execute(status -> {
            Instant now = clock.now();
            List<ImportTable> due = repository.claimDue(now, CLAIM_BATCH);
            for (ImportTable table : due) {
                repository.nextRun(table.id(), schedules.next(table, now));
            }
            return due;
        });
    }
}
