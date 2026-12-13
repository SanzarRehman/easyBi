package com.easybi.subscription;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import com.easybi.export.ExportService;
import com.easybi.export.Snapshot;
import com.easybi.export.SnapshotService;
import com.easybi.feed.FeedApi.FeedType;
import com.easybi.feed.FeedApi.NewItem;
import com.easybi.feed.FeedApi.Severity;
import com.easybi.feed.FeedService;
import com.easybi.identity.AppUser;
import com.easybi.mail.MailMessage;
import com.easybi.mail.Mailer;
import com.easybi.mail.UserEmails;
import com.easybi.subscription.SubscriptionApi.Delivery;
import com.easybi.subscription.SubscriptionApi.DeliveryStatus;
import com.easybi.subscription.SubscriptionApi.ItemType;
import com.easybi.subscription.SubscriptionApi.RunStatus;
import com.easybi.subscription.SubscriptionApi.RunView;
import com.easybi.subscription.SubscriptionApi.Trigger;
import com.easybi.subscription.SubscriptionRepository.RecipientRow;
import com.easybi.subscription.SubscriptionRepository.Row;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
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
 * Sends subscriptions: every minute it claims due ones ({@code FOR UPDATE SKIP LOCKED}, so with several instances
 * each goes out once) and emails every recipient <b>their own</b> snapshot of the item, made with their row and
 * column security (never the owner's data). Recipients who are disabled, have no address or can no longer open the
 * item are skipped. Each run is recorded with one line per recipient; a run that did not reach everyone gives the
 * owner a DELIVERY_FAILED feed item, and after {@code easybi.subscriptions.max-consecutive-failures} failed runs in
 * a row the subscription is paused.
 */
@Service
public class SubscriptionRunner {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionRunner.class);
    static final int CLAIM_BATCH = 10;
    static final int MAX_PER_POLL = 200;
    private static final DateTimeFormatter AS_OF = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z", Locale.ROOT);
    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final SubscriptionRepository subscriptions;
    private final DeliveryItems items;
    private final SnapshotService snapshots;
    private final ExportService exports;
    private final Mailer mailer;
    private final UserEmails emails;
    private final PublicLinks links;
    private final FeedService feed;
    private final AuditService audit;
    private final AppClock clock;
    private final TransactionTemplate tx;
    private final int maxFailures;
    private final boolean schedulerEnabled;

    public SubscriptionRunner(SubscriptionRepository subscriptions, DeliveryItems items, SnapshotService snapshots,
                              ExportService exports, Mailer mailer, UserEmails emails, PublicLinks links,
                              FeedService feed, AuditService audit, AppClock clock, TransactionTemplate tx,
                              @Value("${easybi.subscriptions.max-consecutive-failures:5}") int maxFailures,
                              @Value("${easybi.scheduler.enabled:true}") boolean schedulerEnabled) {
        this.subscriptions = subscriptions;
        this.items = items;
        this.snapshots = snapshots;
        this.exports = exports;
        this.mailer = mailer;
        this.emails = emails;
        this.links = links;
        this.feed = feed;
        this.audit = audit;
        this.clock = clock;
        this.tx = tx;
        this.maxFailures = Math.max(1, maxFailures);
        this.schedulerEnabled = schedulerEnabled;
    }

    @Scheduled(fixedDelayString = "${easybi.subscriptions.poll-millis:60000}",
            initialDelayString = "${easybi.subscriptions.initial-delay-millis:60000}")
    public void poll() {
        if (schedulerEnabled) {
            runDue();
        }
    }

    /** Sends every subscription due now; returns how many were claimed. */
    public int runDue() {
        int claimedTotal = 0;
        while (claimedTotal < MAX_PER_POLL) {
            Instant now = clock.now();
            List<Row> claimed = tx.execute(status -> subscriptions.claimDue(now, CLAIM_BATCH));
            if (claimed == null || claimed.isEmpty()) {
                break;
            }
            claimedTotal += claimed.size();
            for (Row row : claimed) {
                try {
                    Optional<AppUser> owner = items.user(row.ownerId());
                    if (owner.isEmpty()) {
                        log.info("Skipping subscription {}: its owner is disabled", row.id());
                        continue;
                    }
                    run(owner.get(), row, Trigger.SCHEDULED);
                } catch (RuntimeException e) {
                    log.error("Subscription {} could not be sent", row.id(), e);
                }
            }
        }
        return claimedTotal;
    }

    /** Sends the subscription now, as configured, and records the run. */
    public RunView run(AppUser owner, Row row, Trigger trigger) {
        Instant start = clock.now();
        OffsetDateTime startedAt = clock.offsetNow();
        List<RecipientRow> recipients = subscriptions.recipients(row.id());
        List<Delivery> deliveries = new ArrayList<>();
        String error = null;
        if (recipients.isEmpty()) {
            error = "The subscription has no recipients";
        } else if (!mailer.enabled()) {
            error = "Email is off: no SMTP server is set (Admin, Email settings)";
            recipients.forEach(r -> deliveries.add(new Delivery(r.userId(), r.username(), DeliveryStatus.SKIPPED,
                    "Email is off")));
        } else if (items.find(owner, row.itemType(), row.itemId()).isEmpty()) {
            error = "The " + kind(row.itemType()) + " is no longer available to the subscription's owner";
        } else {
            for (RecipientRow r : recipients) {
                deliveries.add(deliver(owner, row, r));
            }
        }
        int sent = (int) deliveries.stream().filter(d -> d.status() == DeliveryStatus.SENT).count();
        RunStatus status = error == null && sent == recipients.size() ? RunStatus.SUCCESS
                : sent > 0 ? RunStatus.PARTIAL : RunStatus.FAILED;
        if (status == RunStatus.FAILED && error == null) {
            error = "No recipient got the email";
        }
        long millis = Duration.between(start, clock.now()).toMillis();
        long runId = subscriptions.insertRun(row.id(), trigger, startedAt, status, recipients.size(), sent, millis,
                cap(error), deliveries);
        int failures = subscriptions.recordOutcome(row.id(), clock.offsetNow(), status);
        if (status != RunStatus.SUCCESS) {
            tellOwner(owner, row, runId, status, error, deliveries);
        }
        if (status == RunStatus.FAILED && failures >= maxFailures && row.enabled()) {
            subscriptions.setEnabled(row.id(), false, null);
            feed.add(new NewItem(owner.id(), FeedType.DELIVERY_FAILED, "Subscription “" + row.name()
                    + "” was paused", "It failed " + failures + " times in a row. Last error: " + error
                    + " Fix the problem and resume it.", Severity.CRITICAL, reportId(row), dashboardId(row), null,
                    null, false, null));
            audit.record(owner.username(), "SUBSCRIPTION_AUTO_PAUSED", "SUBSCRIPTION", row.id(),
                    Map.of("failures", failures));
        }
        Map<String, Object> details = new HashMap<>();
        details.put("trigger", trigger.name());
        details.put("status", status.name());
        details.put("recipients", recipients.size());
        details.put("sent", sent);
        details.put("itemType", row.itemType().name());
        details.put("itemId", row.itemId());
        audit.record(owner.username(), "SUBSCRIPTION_SENT", "SUBSCRIPTION", row.id(),
                status == RunStatus.FAILED ? AuditService.Outcome.FAILURE : AuditService.Outcome.SUCCESS, details);
        return subscriptions.run(runId);
    }

    /** One recipient: their own snapshot (their security), rendered and sent to their address. */
    private Delivery deliver(AppUser owner, Row row, RecipientRow r) {
        Optional<AppUser> user = r.userId() == owner.id() ? Optional.of(owner) : items.user(r.userId());
        if (user.isEmpty()) {
            return new Delivery(r.userId(), r.username(), DeliveryStatus.SKIPPED, "The account is disabled");
        }
        Optional<String> address = emails.of(r.userId());
        if (address.isEmpty()) {
            return new Delivery(r.userId(), r.username(), DeliveryStatus.SKIPPED, "No email address is known");
        }
        AppUser recipient = user.get();
        try {
            Snapshot snapshot = row.itemType() == ItemType.REPORT
                    ? snapshots.report(recipient, row.itemId(), null, SnapshotEmail.MAX_ROWS)
                    : snapshots.dashboard(recipient, row.itemId(), null, null, SnapshotEmail.MAX_ROWS);
            String asOf = clock.zonedNow().withZoneSameInstant(ZoneId.of(row.timezone())).format(AS_OF);
            String manage = links.subscriptions();
            String footer = (recipient.id() == owner.id() ? "You subscribed to “" + row.name() + "” in EasyBI."
                    : owner.displayName() + " subscribed you to “" + row.name() + "” in EasyBI.")
                    + " The data is what your own access allows." + (manage == null ? ""
                    : " Manage your subscriptions: " + manage);
            SnapshotEmail.Rendered email = SnapshotEmail.render(snapshot, row.name(),
                    links.item(row.itemType(), row.itemId()), asOf, footer);
            MailMessage message = MailMessage.of(address.get(), email.subject(), email.html(), email.text());
            if (row.attachExcel()) {
                ExportService.Export export = row.itemType() == ItemType.REPORT
                        ? exports.report(recipient, row.itemId(), null, ExportService.Channel.SUBSCRIPTION)
                        : exports.dashboard(recipient, row.itemId(), null, ExportService.Channel.SUBSCRIPTION);
                message = message.withAttachment(export.fileName(), export.bytes(), XLSX);
            }
            mailer.send(message);
            return new Delivery(r.userId(), r.username(), DeliveryStatus.SENT, null);
        } catch (ApiException e) {
            String reason = e.status() == HttpStatus.NOT_FOUND || e.status() == HttpStatus.FORBIDDEN
                    ? "Cannot open the " + kind(row.itemType()) + " any more" : cap(e.getMessage());
            return new Delivery(r.userId(), r.username(), DeliveryStatus.SKIPPED, reason);
        } catch (Mailer.MailOff | Mailer.SendFailed e) {
            return new Delivery(r.userId(), r.username(), DeliveryStatus.FAILED, cap(e.getMessage()));
        } catch (RuntimeException e) {
            log.error("Subscription {} could not be rendered for user {}", row.id(), r.userId(), e);
            return new Delivery(r.userId(), r.username(), DeliveryStatus.FAILED, "The email could not be prepared");
        }
    }

    private void tellOwner(AppUser owner, Row row, long runId, RunStatus status, String error,
                           List<Delivery> deliveries) {
        List<String> lines = new ArrayList<>();
        for (Delivery d : deliveries) {
            if (d.status() != DeliveryStatus.SENT) {
                lines.add(d.username() + ": " + d.reason());
            }
        }
        String title = status == RunStatus.PARTIAL ? "Subscription “" + row.name() + "” did not reach everyone"
                : "Subscription “" + row.name() + "” failed";
        String body = (error == null ? "" : error + ". ") + (lines.isEmpty() ? "" : String.join("; ", lines) + ".");
        feed.add(new NewItem(owner.id(), FeedType.DELIVERY_FAILED, cap(title, 300), cap(body, 4000),
                status == RunStatus.PARTIAL ? Severity.WARNING : Severity.CRITICAL, reportId(row), dashboardId(row),
                null, null, false, "subscription-run:" + runId));
    }

    private static Long reportId(Row row) {
        return row.itemType() == ItemType.REPORT ? row.itemId() : null;
    }

    private static Long dashboardId(Row row) {
        return row.itemType() == ItemType.DASHBOARD ? row.itemId() : null;
    }

    static String kind(ItemType type) {
        return type == ItemType.REPORT ? "report" : "dashboard";
    }

    private static String cap(String text) {
        return cap(text, 1000);
    }

    private static String cap(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
