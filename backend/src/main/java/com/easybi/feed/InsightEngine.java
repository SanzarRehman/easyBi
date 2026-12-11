package com.easybi.feed;

import com.easybi.ai.explain.ExplainService;
import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import com.easybi.feed.FeedApi.FeedItem;
import com.easybi.feed.FeedApi.FeedType;
import com.easybi.feed.FeedApi.Metric;
import com.easybi.feed.FeedApi.NewItem;
import com.easybi.feed.FeedApi.RefreshResult;
import com.easybi.feed.FeedApi.Severity;
import com.easybi.feed.FollowRepository.FollowRow;
import com.easybi.feed.InsightAnalyzer.Analysis;
import com.easybi.feed.InsightAnalyzer.Finding;
import com.easybi.feed.InsightAnalyzer.Kind;
import com.easybi.identity.AppUser;
import com.easybi.identity.UserRepository;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.report.ReportService;
import com.easybi.report.ReportService.Visible;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Turns followed reports into feed items. Each followed report is run <b>as its follower</b> (loaded fresh, so a
 * disabled user is skipped and lost access ends the check), with their row and column security, and the result is
 * compared by {@link InsightAnalyzer}. Item text only uses numbers from that result. When the AI assistant is on,
 * the item body is a short narrative written by {@link ExplainService} as the follower; otherwise (or when it
 * fails) EasyBi's own sentence. Each run ends with the follower's daily briefing (one per day, refreshed when more
 * items arrive).
 */
@Service
public class InsightEngine {

    private static final Logger log = LoggerFactory.getLogger(InsightEngine.class);
    static final int BRIEFING_LINES = 10;

    private final FollowRepository follows;
    private final FeedRepository feed;
    private final UserRepository users;
    private final ReportService reports;
    private final ExplainService explain;
    private final AppClock clock;
    private final BigDecimal threshold;
    private final Duration refreshInterval;
    private final boolean schedulerEnabled;
    private final Map<Long, Instant> lastRefresh = new ConcurrentHashMap<>();

    public InsightEngine(FollowRepository follows, FeedRepository feed, UserRepository users, ReportService reports,
                         ExplainService explain, AppClock clock,
                         @Value("${easybi.feed.change-threshold-pct:10}") BigDecimal threshold,
                         @Value("${easybi.feed.refresh-min-interval-seconds:300}") long refreshSeconds,
                         @Value("${easybi.scheduler.enabled:true}") boolean schedulerEnabled) {
        if (threshold.signum() <= 0) {
            throw new IllegalStateException("easybi.feed.change-threshold-pct must be positive");
        }
        this.follows = follows;
        this.feed = feed;
        this.users = users;
        this.reports = reports;
        this.explain = explain;
        this.clock = clock;
        this.threshold = threshold;
        this.refreshInterval = Duration.ofSeconds(Math.max(0, refreshSeconds));
        this.schedulerEnabled = schedulerEnabled;
    }

    @Scheduled(cron = "${easybi.feed.insights-cron:0 0 6 * * *}", zone = "${easybi.timezone:}")
    public void scheduledRun() {
        if (schedulerEnabled) {
            runAll();
        }
    }

    /** Checks every follower's reports; one user's failure never stops the others. Returns items created. */
    public int runAll() {
        int created = 0;
        for (long userId : follows.followers()) {
            try {
                created += runForUser(userId).created();
            } catch (RuntimeException e) {
                log.error("Insight run for user {} failed", userId, e);
            }
        }
        log.info("Insight run created {} feed item(s)", created);
        return created;
    }

    /** {@code POST /api/feed/refresh}: the caller's own reports, at most once per configured interval. */
    public RefreshResult refresh(AppUser user) {
        Instant now = clock.now();
        Instant previous = lastRefresh.get(user.id());
        if (previous != null && previous.plus(refreshInterval).isAfter(now)) {
            long wait = Duration.between(now, previous.plus(refreshInterval)).toSeconds() + 1;
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "The feed was refreshed recently; try again in "
                    + wait + " seconds");
        }
        lastRefresh.put(user.id(), now);
        return runForUser(user.id());
    }

    public RefreshResult runForUser(long userId) {
        Optional<AppUser> loaded = users.findById(userId).map(row -> row.user().withoutPassword())
                .filter(AppUser::enabled);
        if (loaded.isEmpty()) {
            return new RefreshResult(0, 0);
        }
        AppUser user = loaded.get();
        int checked = 0;
        int created = 0;
        for (FollowRow follow : follows.forUser(userId)) {
            created += check(user, follow);
            checked++;
        }
        briefing(user);
        return new RefreshResult(checked, created);
    }

    private int check(AppUser user, FollowRow follow) {
        Visible visible;
        QueryResult result;
        try {
            visible = reports.visible(user, follow.reportId(), null);
            result = reports.run(user, visible, List.of(), null, false, new PlanCache(user));
        } catch (ApiException e) {
            follows.checked(follow.id(), clock.offsetNow(), e.status() == HttpStatus.NOT_FOUND
                    ? "This report is no longer available to you" : e.getMessage());
            return 0;
        }
        LocalDate today = clock.today();
        Analysis analysis = InsightAnalyzer.analyze(result.columns(), result.rows(), result.truncated(), today,
                threshold, follows.snapshots(follow.id()));
        if (!analysis.timeSeries() && !analysis.totals().isEmpty()) {
            follows.storeSnapshots(follow.id(), analysis.totals(), clock.offsetNow());
        }
        String reportName = visible.version().name();
        int created = 0;
        for (Finding finding : analysis.findings()) {
            String key = (finding.kind() == Kind.CHANGE ? "METRIC_CHANGE" : "METRIC_RECORD") + ":r" + follow.reportId()
                    + ":" + finding.measure() + ":" + (finding.kind() == Kind.CHANGE ? "" : finding.kind() + ":")
                    + finding.periodKey();
            if (feed.exists(user.id(), key)) {
                continue;
            }
            String facts = facts(reportName, finding);
            Optional<String> narrative = explain.narrate(user, follow.reportId(), reportName, result,
                    "In one or two sentences, explain this " + (finding.kind() == Kind.CHANGE ? "change" : "record")
                            + " for the person who follows the report: " + facts);
            NewItem item = new NewItem(user.id(), finding.kind() == Kind.CHANGE ? FeedType.METRIC_CHANGE
                    : FeedType.METRIC_RECORD, title(finding), narrative.orElse(facts), severity(finding),
                    follow.reportId(), null, null, new Metric(finding.label(), finding.current(),
                    finding.previous(), finding.changePct(), finding.period()), narrative.isPresent(), key);
            if (feed.insert(item, clock.offsetNow()).isPresent()) {
                created++;
            }
        }
        follows.checked(follow.id(), clock.offsetNow(), null);
        return created;
    }

    /** The day's briefing: written once there are items today, rewritten when more arrive. */
    void briefing(AppUser user) {
        List<FeedItem> today = feed.since(user.id(), clock.startOfToday());
        if (today.isEmpty()) {
            return;
        }
        String key = "DAILY_BRIEFING:" + clock.today();
        String title = "Your daily briefing: " + today.size() + (today.size() == 1 ? " update" : " updates");
        Optional<FeedItem> existing = feed.byKey(user.id(), key);
        if (existing.isPresent() && existing.get().title().equals(title)) {
            return;
        }
        List<String> titles = today.stream().map(FeedItem::title).toList();
        StringBuilder lines = new StringBuilder();
        titles.stream().limit(BRIEFING_LINES).forEach(t -> lines.append("• ").append(t).append('\n'));
        if (titles.size() > BRIEFING_LINES) {
            lines.append("…and ").append(titles.size() - BRIEFING_LINES).append(" more\n");
        }
        Optional<String> narrative = explain.briefing(user, titles);
        String body = narrative.map(n -> n + "\n\n").orElse("") + lines.toString().trim();
        feed.upsert(new NewItem(user.id(), FeedType.DAILY_BRIEFING, title, body, Severity.INFO, null, null, null,
                null, narrative.isPresent(), key), clock.offsetNow());
    }

    static String title(Finding f) {
        return switch (f.kind()) {
            case CHANGE -> f.label() + (f.changePct().signum() >= 0 ? " up " : " down ")
                    + InsightAnalyzer.formatPct(f.changePct()) + " " + f.comparison();
            case RECORD_HIGH -> f.label() + " reached an all-time high";
            case RECORD_LOW -> f.label() + " fell to an all-time low";
        };
    }

    /** EasyBi's own sentence about a finding. */
    static String facts(String reportName, Finding f) {
        String in = f.label() + " in “" + reportName + "”";
        String now = InsightAnalyzer.format(f.current());
        String before = InsightAnalyzer.format(f.previous());
        return switch (f.kind()) {
            case CHANGE -> "now".equals(f.period())
                    ? in + " is " + now + ", compared with " + before + " at the last check ("
                            + signed(f.changePct()) + ")."
                    : in + " was " + now + " in " + f.period() + ", compared with " + before + " in "
                            + f.previousPeriod() + " (" + signed(f.changePct()) + ").";
            case RECORD_HIGH -> in + ("now".equals(f.period()) ? " is " + now + ", above every earlier check (best "
                    + "before: " + before + ")." : " was " + now + " in " + f.period() + ", the highest of the "
                    + f.comparedPeriods() + " periods in the report (previous high: " + before + ").");
            case RECORD_LOW -> in + ("now".equals(f.period()) ? " is " + now + ", below every earlier check (lowest "
                    + "before: " + before + ")." : " was " + now + " in " + f.period() + ", the lowest of the "
                    + f.comparedPeriods() + " periods in the report (previous low: " + before + ").");
        };
    }

    static Severity severity(Finding f) {
        if (f.kind() == Kind.CHANGE && f.changePct().abs().compareTo(BigDecimal.valueOf(50)) >= 0) {
            return Severity.WARNING;
        }
        return Severity.INFO;
    }

    private static String signed(BigDecimal pct) {
        return (pct.signum() >= 0 ? "+" : "−") + InsightAnalyzer.formatPct(pct);
    }
}
