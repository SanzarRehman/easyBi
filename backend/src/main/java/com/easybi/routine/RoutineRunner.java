package com.easybi.routine;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import com.easybi.feed.FeedApi.FeedType;
import com.easybi.feed.FeedApi.Metric;
import com.easybi.feed.FeedApi.NewItem;
import com.easybi.feed.FeedApi.Severity;
import com.easybi.feed.FeedService;
import com.easybi.feed.InsightAnalyzer;
import com.easybi.identity.AppUser;
import com.easybi.identity.UserRepository;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.report.ReportService;
import com.easybi.report.ReportService.Visible;
import com.easybi.routine.RoutineApi.RunStatus;
import com.easybi.routine.RoutineApi.RunView;
import com.easybi.routine.RoutineApi.Trigger;
import com.easybi.routine.RoutineRepository.RoutineRow;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs routines: every minute it claims due routines ({@code FOR UPDATE SKIP LOCKED}, so with several instances
 * each routine runs once) and runs each report <b>as the routine's owner</b>, loaded fresh (a disabled owner's
 * routines are skipped). Every run is recorded; a met condition gives a ROUTINE_ALERT feed item, a routine without
 * a condition a ROUTINE_DIGEST. After {@code easybi.routines.max-consecutive-failures} failures in a row the routine
 * is turned off and the owner gets a CRITICAL alert.
 */
@Service
public class RoutineRunner {

    private static final Logger log = LoggerFactory.getLogger(RoutineRunner.class);
    static final int CLAIM_BATCH = 10;
    static final int MAX_PER_POLL = 200;

    private final RoutineRepository routines;
    private final ReportService reports;
    private final UserRepository users;
    private final FeedService feed;
    private final AuditService audit;
    private final AlertMailer alertMailer;
    private final AppClock clock;
    private final TransactionTemplate tx;
    private final int maxFailures;
    private final boolean schedulerEnabled;

    public RoutineRunner(RoutineRepository routines, ReportService reports, UserRepository users, FeedService feed,
                         AuditService audit, AlertMailer alertMailer, AppClock clock, TransactionTemplate tx,
                         @Value("${easybi.routines.max-consecutive-failures:5}") int maxFailures,
                         @Value("${easybi.scheduler.enabled:true}") boolean schedulerEnabled) {
        this.routines = routines;
        this.reports = reports;
        this.users = users;
        this.feed = feed;
        this.audit = audit;
        this.alertMailer = alertMailer;
        this.clock = clock;
        this.tx = tx;
        this.maxFailures = Math.max(1, maxFailures);
        this.schedulerEnabled = schedulerEnabled;
    }

    @Scheduled(fixedDelayString = "${easybi.routines.poll-millis:60000}",
            initialDelayString = "${easybi.routines.initial-delay-millis:60000}")
    public void poll() {
        if (schedulerEnabled) {
            runDue();
        }
    }

    /** Runs every routine due now; returns how many were claimed. */
    public int runDue() {
        int claimedTotal = 0;
        while (claimedTotal < MAX_PER_POLL) {
            Instant now = clock.now();
            List<RoutineRow> claimed = tx.execute(status -> routines.claimDue(now, CLAIM_BATCH));
            if (claimed == null || claimed.isEmpty()) {
                break;
            }
            claimedTotal += claimed.size();
            for (RoutineRow routine : claimed) {
                try {
                    Optional<AppUser> owner = users.findById(routine.ownerId())
                            .map(row -> row.user().withoutPassword()).filter(AppUser::enabled);
                    if (owner.isEmpty()) {
                        log.info("Skipping routine {}: its owner is disabled", routine.id());
                        continue;
                    }
                    run(owner.get(), routine, Trigger.SCHEDULED);
                } catch (RuntimeException e) {
                    log.error("Routine {} could not be run", routine.id(), e);
                }
            }
        }
        return claimedTotal;
    }

    /** Runs a routine as {@code owner} now and records everything; returns the run. */
    public RunView run(AppUser owner, RoutineRow routine, Trigger trigger) {
        Instant start = clock.now();
        OffsetDateTime startedAt = clock.offsetNow();
        Integer rowCount = null;
        Boolean met = null;
        BigDecimal value = null;
        String error = null;
        QueryResult result = null;
        String reportName = routine.reportName();
        try {
            Visible visible = reports.visible(owner, routine.reportId(), null);
            reportName = visible.version().name();
            result = reports.run(owner, visible, List.of(), null, false, new PlanCache(owner));
            rowCount = result.rowCount();
            if (routine.conditionOperator() != null) {
                value = RoutineRules.observe(result.columns(), result.rows(), result.truncated(),
                        routine.conditionMeasure());
                met = RoutineRules.met(routine.conditionOperator(), routine.conditionThreshold(), value,
                        routine.lastValue());
            }
        } catch (ApiException e) {
            error = e.status() == HttpStatus.NOT_FOUND ? "The report is not available to the routine's owner"
                    : e.getMessage();
        } catch (RoutineRules.NotEvaluable e) {
            error = e.getMessage();
        }
        RunStatus status = error == null ? RunStatus.SUCCESS : RunStatus.FAILED;
        long millis = Duration.between(start, clock.now()).toMillis();
        long runId = routines.insertRun(routine.id(), trigger, startedAt, status, rowCount, millis, met, value,
                error == null ? null : error.length() > 1000 ? error.substring(0, 1000) : error);
        int failures = routines.recordOutcome(routine.id(), clock.offsetNow(), status, value);
        if (status == RunStatus.SUCCESS) {
            notifySuccess(owner, routine, reportName, result, value, met);
            if (routine.emailEnabled() && routine.conditionOperator() != null) {
                AlertMailer.Outcome emailed = alertMailer.deliver(owner, routine, String.valueOf(runId));
                routines.emailOutcome(runId, emailed.sent(), emailed.note());
            }
        } else if (failures >= maxFailures && routine.enabled()) {
            routines.disable(routine.id());
            feed.add(new NewItem(owner.id(), FeedType.ROUTINE_ALERT, "Routine “" + routine.name()
                    + "” was turned off", "It failed " + failures + " times in a row. Last error: " + error
                    + " Fix the problem and turn the routine on again.", Severity.CRITICAL, routine.reportId(),
                    null, routine.id(), null, false, null));
            audit.record(owner.username(), "ROUTINE_AUTO_DISABLED", "ROUTINE", routine.id(),
                    Map.of("failures", failures));
        }
        Map<String, Object> details = new HashMap<>();
        details.put("trigger", trigger.name());
        details.put("status", status.name());
        details.put("reportId", routine.reportId());
        if (met != null) {
            details.put("conditionMet", met);
        }
        audit.record(owner.username(), "ROUTINE_RUN", "ROUTINE", routine.id(),
                status == RunStatus.SUCCESS ? AuditService.Outcome.SUCCESS : AuditService.Outcome.FAILURE, details);
        return routines.run(runId);
    }

    private void notifySuccess(AppUser owner, RoutineRow routine, String reportName, QueryResult result,
                               BigDecimal value, Boolean met) {
        if (routine.conditionOperator() == null) {
            feed.add(new NewItem(owner.id(), FeedType.ROUTINE_DIGEST, routine.name() + ": " + reportName,
                    digest(reportName, result), Severity.INFO, routine.reportId(), null, routine.id(), null, false,
                    null));
            return;
        }
        if (!Boolean.TRUE.equals(met)) {
            return;
        }
        String label = label(result, routine.conditionMeasure());
        BigDecimal pct = InsightAnalyzer.changePct(value, routine.lastValue());
        String condition = RoutineRules.describe(routine.conditionOperator(), routine.conditionThreshold());
        String body = label + " in “" + reportName + "” is " + InsightAnalyzer.format(value)
                + (routine.lastValue() == null ? "" : " (last run: " + InsightAnalyzer.format(routine.lastValue())
                + ")") + ". The routine alerts on " + condition + ".";
        feed.add(new NewItem(owner.id(), FeedType.ROUTINE_ALERT, routine.name() + ": " + label + " is "
                + InsightAnalyzer.format(value), body, Severity.WARNING, routine.reportId(), null, routine.id(),
                new Metric(label, value, routine.lastValue(), pct, null), false, null));
    }

    /** "“Orders” returned 3 rows. Revenue: 1,234; Orders: 12." (measure values only for one-row results). */
    static String digest(String reportName, QueryResult result) {
        StringBuilder text = new StringBuilder("“" + reportName + "” returned " + result.rowCount()
                + (result.rowCount() == 1 ? " row" : " rows") + (result.truncated() ? " (more existed)" : "") + ".");
        if (result.rowCount() == 1) {
            List<String> values = new ArrayList<>();
            for (int i = 0; i < result.columns().size(); i++) {
                ResultColumn c = result.columns().get(i);
                BigDecimal v = InsightAnalyzer.number(result.rows().getFirst().get(i));
                if (c.role() == com.easybi.dataset.DatasetModel.FieldRole.MEASURE && v != null) {
                    values.add(c.label() + ": " + InsightAnalyzer.format(v));
                }
            }
            if (!values.isEmpty()) {
                text.append(' ').append(String.join("; ", values)).append('.');
            }
        }
        return text.toString();
    }

    private static String label(QueryResult result, String measure) {
        return result.columns().stream().filter(c -> c.name().equals(measure)).map(ResultColumn::label).findFirst()
                .orElse(measure);
    }
}
