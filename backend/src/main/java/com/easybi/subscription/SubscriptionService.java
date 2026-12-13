package com.easybi.subscription;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import com.easybi.identity.AppUser;
import com.easybi.subscription.DeliveryItems.Item;
import com.easybi.subscription.SubscriptionApi.Frequency;
import com.easybi.subscription.SubscriptionApi.Recipient;
import com.easybi.subscription.SubscriptionApi.RunView;
import com.easybi.subscription.SubscriptionApi.Schedule;
import com.easybi.subscription.SubscriptionApi.SubscriptionRequest;
import com.easybi.subscription.SubscriptionApi.SubscriptionView;
import com.easybi.subscription.SubscriptionApi.Trigger;
import com.easybi.subscription.SubscriptionRepository.Definition;
import com.easybi.subscription.SubscriptionRepository.RecipientRow;
import com.easybi.subscription.SubscriptionRepository.Row;
import java.time.DateTimeException;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Subscriptions: a report or dashboard emailed on a schedule to EasyBI users who can open it. The owner (who made
 * it) manages it; recipients see it in their list and can take themselves off. At most
 * {@code easybi.subscriptions.max-per-user} per owner and {@code easybi.subscriptions.max-recipients} recipients.
 */
@Service
public class SubscriptionService {

    private static final Pattern TIME = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final SubscriptionRepository subscriptions;
    private final SubscriptionRunner runner;
    private final DeliveryItems items;
    private final AuditService audit;
    private final AppClock clock;
    private final int maxPerUser;
    private final int maxRecipients;

    public SubscriptionService(SubscriptionRepository subscriptions, SubscriptionRunner runner, DeliveryItems items,
                               AuditService audit, AppClock clock,
                               @Value("${easybi.subscriptions.max-per-user:20}") int maxPerUser,
                               @Value("${easybi.subscriptions.max-recipients:50}") int maxRecipients) {
        this.subscriptions = subscriptions;
        this.runner = runner;
        this.items = items;
        this.audit = audit;
        this.clock = clock;
        this.maxPerUser = maxPerUser;
        this.maxRecipients = maxRecipients;
    }

    public List<SubscriptionView> list(AppUser user) {
        return subscriptions.forUser(user.id()).stream().map(r -> view(user, r)).toList();
    }

    /** For the owner and the recipients; 404 for everyone else. */
    public SubscriptionView get(AppUser user, long id) {
        Row row = subscriptions.find(id).orElseThrow(SubscriptionService::notFound);
        if (row.ownerId() != user.id() && subscriptions.recipients(id).stream()
                .noneMatch(r -> r.userId() == user.id())) {
            throw notFound();
        }
        return view(user, row);
    }

    @Transactional
    public SubscriptionView create(AppUser user, SubscriptionRequest request) {
        if (request == null || request.itemType() == null || request.itemId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the report or dashboard (itemType and itemId)");
        }
        Item item = items.require(user, request.itemType(), request.itemId());
        Definition d = validate(user, item, request);
        if (subscriptions.count(user.id()) >= maxPerUser) {
            throw new ApiException(HttpStatus.CONFLICT, "You can have at most " + maxPerUser + " subscriptions");
        }
        long id = subscriptions.insert(user.id(), d, nextRun(d));
        audit.record(user.username(), "SUBSCRIPTION_CREATED", "SUBSCRIPTION", id, details(d));
        return get(user, id);
    }

    @Transactional
    public SubscriptionView update(AppUser user, long id, SubscriptionRequest request) {
        Row row = owned(user, id);
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The request is not valid");
        }
        if (request.itemType() != null && (request.itemType() != row.itemType()
                || request.itemId() != null && request.itemId() != row.itemId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A subscription cannot move to another item; create a "
                    + "new one");
        }
        Item item = items.require(user, row.itemType(), row.itemId());
        Definition d = validate(user, item, request);
        subscriptions.update(id, d, nextRun(d));
        audit.record(user.username(), "SUBSCRIPTION_UPDATED", "SUBSCRIPTION", id, details(d));
        return get(user, id);
    }

    public SubscriptionView setEnabled(AppUser user, long id, boolean enabled) {
        Row row = owned(user, id);
        OffsetDateTime next = enabled ? OffsetDateTime.ofInstant(row.nextAfter(clock.now()), ZoneOffset.UTC) : null;
        subscriptions.setEnabled(id, enabled, next);
        audit.record(user.username(), enabled ? "SUBSCRIPTION_RESUMED" : "SUBSCRIPTION_PAUSED", "SUBSCRIPTION", id,
                Map.of());
        return get(user, id);
    }

    public void delete(AppUser user, long id) {
        Row row = owned(user, id);
        subscriptions.delete(id);
        audit.record(user.username(), "SUBSCRIPTION_DELETED", "SUBSCRIPTION", id, Map.of("name", row.name(),
                "itemType", row.itemType().name(), "itemId", row.itemId()));
    }

    /** A recipient takes themselves off (the owner too); 404 when they were not one. */
    public void unsubscribe(AppUser user, long id) {
        subscriptions.find(id).orElseThrow(SubscriptionService::notFound);
        if (!subscriptions.removeRecipient(id, user.id())) {
            throw notFound();
        }
        audit.record(user.username(), "SUBSCRIPTION_UNSUBSCRIBED", "SUBSCRIPTION", id, Map.of());
    }

    /** Sends now (paused or not); the schedule is unchanged. */
    public RunView sendNow(AppUser user, long id) {
        return runner.run(user, owned(user, id), Trigger.MANUAL);
    }

    public List<RunView> runs(AppUser user, long id, int limit) {
        owned(user, id);
        if (limit < 1 || limit > SubscriptionRepository.RUNS_KEPT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit must be between 1 and "
                    + SubscriptionRepository.RUNS_KEPT);
        }
        return subscriptions.runs(id, limit);
    }

    private Row owned(AppUser user, long id) {
        return subscriptions.find(id).filter(r -> r.ownerId() == user.id())
                .orElseThrow(SubscriptionService::notFound);
    }

    private OffsetDateTime nextRun(Definition d) {
        if (!d.enabled()) {
            return null;
        }
        return OffsetDateTime.ofInstant(SubscriptionRules.next(d.frequency(), d.runAt(), d.dayOfWeek(),
                d.dayOfMonth(), ZoneId.of(d.timezone()), clock.now()), ZoneOffset.UTC);
    }

    private Definition validate(AppUser user, Item item, SubscriptionRequest r) {
        String name = r.name() == null || r.name().isBlank() ? item.name() : r.name().trim();
        if (name.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The subject is at most 200 characters");
        }
        Schedule s = r.schedule();
        if (s == null || s.frequency() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose how often it is sent (schedule.frequency: HOURLY, "
                    + "DAILY, WEEKLY or MONTHLY)");
        }
        String time = s.time() == null || s.time().isBlank() ? "08:00" : s.time().trim();
        if (!TIME.matcher(time).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "schedule.time must be HH:mm (00:00 to 23:59)");
        }
        if (s.frequency() == Frequency.WEEKLY && s.dayOfWeek() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A weekly subscription needs schedule.dayOfWeek");
        }
        if (s.frequency() == Frequency.MONTHLY && (s.dayOfMonth() == null || s.dayOfMonth() < 1
                || s.dayOfMonth() > 31)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A monthly subscription needs schedule.dayOfMonth (1 to 31)");
        }
        String zone = s.timezone() == null || s.timezone().isBlank() ? clock.zone().getId() : s.timezone().trim();
        try {
            ZoneId.of(zone);
        } catch (DateTimeException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown time zone; use an IANA name such as Europe/Berlin");
        }
        List<Long> recipients = items.checkRecipients(user, item, r.recipientIds(), maxRecipients);
        return new Definition(name, item.type(), item.id(), s.frequency(), LocalTime.parse(time),
                s.frequency() == Frequency.WEEKLY ? s.dayOfWeek() : null,
                s.frequency() == Frequency.MONTHLY ? s.dayOfMonth() : null, zone, Boolean.TRUE.equals(r.attachExcel()),
                !Boolean.FALSE.equals(r.enabled()), recipients);
    }

    private static Map<String, Object> details(Definition d) {
        Map<String, Object> details = new HashMap<>();
        details.put("name", d.name());
        details.put("itemType", d.itemType().name());
        details.put("itemId", d.itemId());
        details.put("frequency", d.frequency().name());
        details.put("recipients", d.recipientIds().size());
        details.put("attachExcel", d.attachExcel());
        details.put("enabled", d.enabled());
        return details;
    }

    private SubscriptionView view(AppUser user, Row r) {
        List<RecipientRow> rows = subscriptions.recipients(r.id());
        Map<Long, Boolean> hasEmail = items.haveEmail(rows.stream().map(RecipientRow::userId).toList());
        List<Recipient> recipients = rows.stream().map(x -> new Recipient(x.userId(), x.username(), x.displayName(),
                hasEmail.getOrDefault(x.userId(), false))).toList();
        return new SubscriptionView(r.id(), r.name(), r.itemType(), r.itemId(), r.itemName(), r.workspaceId(),
                new Schedule(r.frequency(), r.runAt().format(HH_MM), r.dayOfWeek(), r.dayOfMonth(), r.timezone()),
                recipients, r.attachExcel(), r.enabled(), r.ownerId() == user.id(), r.ownerName(), r.nextRunAt(),
                r.lastRunAt(), r.lastStatus(), r.consecutiveFailures(), r.createdAt(), r.updatedAt());
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Subscription not found");
    }
}
