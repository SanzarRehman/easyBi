package com.easybi.subscription;

import java.time.DayOfWeek;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of subscriptions (scheduled emails of a report or dashboard). */
public final class SubscriptionApi {

    private SubscriptionApi() {
    }

    public enum ItemType { REPORT, DASHBOARD }

    public enum Frequency { HOURLY, DAILY, WEEKLY, MONTHLY }

    /** SUCCESS: every recipient got the email; PARTIAL: some did; FAILED: nobody did. */
    public enum RunStatus { SUCCESS, PARTIAL, FAILED }

    public enum Trigger { SCHEDULED, MANUAL }

    public enum DeliveryStatus { SENT, SKIPPED, FAILED }

    /**
     * When the email goes out: {@code time} is "HH:mm" in {@code timezone} (IANA; default the server's). HOURLY uses
     * only the minutes; WEEKLY needs {@code dayOfWeek}; MONTHLY needs {@code dayOfMonth} (1..31; in shorter months
     * the last day).
     */
    public record Schedule(Frequency frequency, String time, DayOfWeek dayOfWeek, Integer dayOfMonth,
                           String timezone) {
    }

    /**
     * Create or replace a subscription. {@code recipientIds} are EasyBI users who can read the item (default: the
     * caller only); adding anyone else needs edit rights on the item's workspace. {@code name} is the email subject
     * (default: the item's name). {@code enabled} defaults to true.
     */
    public record SubscriptionRequest(String name, ItemType itemType, Long itemId, Schedule schedule,
                                      List<Long> recipientIds, Boolean attachExcel, Boolean enabled) {
    }

    /** {@code hasEmail}: an address is known for the user (addresses themselves are never shown). */
    public record Recipient(long userId, String username, String displayName, boolean hasEmail) {
    }

    /** {@code owned}: the caller manages it; otherwise the caller is only a recipient. */
    public record SubscriptionView(long id, String name, ItemType itemType, long itemId, String itemName,
                                   long workspaceId, Schedule schedule, List<Recipient> recipients,
                                   boolean attachExcel, boolean enabled, boolean owned, String ownerName,
                                   OffsetDateTime nextRunAt, OffsetDateTime lastRunAt, RunStatus lastStatus,
                                   int consecutiveFailures, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    /** What happened for one recipient; {@code reason} explains a skip or failure (never data or addresses). */
    public record Delivery(long userId, String username, DeliveryStatus status, String reason) {
    }

    public record RunView(long id, long subscriptionId, Trigger trigger, OffsetDateTime startedAt, RunStatus status,
                          int recipients, int sent, Long millis, String error, List<Delivery> deliveries) {
    }
}
