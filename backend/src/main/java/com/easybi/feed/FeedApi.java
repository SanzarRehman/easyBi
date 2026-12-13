package com.easybi.feed;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** Shapes of the Feed and of followed reports. */
public final class FeedApi {

    private FeedApi() {
    }

    public enum FeedType {
        METRIC_CHANGE, METRIC_RECORD, ROUTINE_ALERT, ROUTINE_DIGEST, DAILY_BRIEFING, DATA_REFRESH_FAILED,
        KNOWLEDGE_CHANGE, DELIVERY_FAILED
    }

    public enum Severity { INFO, GOOD, WARNING, CRITICAL }

    /**
     * The numbers behind an item, all from the user's own query result. {@code changePct} is null for records and
     * routine items; {@code previous} is the earlier period's value (changes) or the previous best (records).
     */
    public record Metric(String label, BigDecimal current, BigDecimal previous, BigDecimal changePct,
                         String period) {
    }

    /** {@code aiGenerated}: the body was written by the AI assistant (else it is EasyBi's own text). */
    public record FeedItem(long id, FeedType type, String title, String body, Severity severity, Long reportId,
                           Long dashboardId, Long routineId, Metric metric, boolean aiGenerated,
                           OffsetDateTime createdAt, boolean read) {
    }

    /** Newest first; pass {@code nextBefore} as {@code before} for the next page (null when there is none). */
    public record FeedPage(List<FeedItem> items, Long nextBefore) {
    }

    public record UnreadCount(long count) {
    }

    /** {@code checked}: followed reports run; {@code created}: new feed items. */
    public record RefreshResult(int checked, int created) {
    }

    public record FollowView(long reportId, String name, long workspaceId, String workspaceName,
                             OffsetDateTime followedAt, OffsetDateTime lastCheckedAt, String lastError) {
    }

    /** An item to add; {@code dedupeKey} (optional) makes a second item with the same key a no-op. */
    public record NewItem(long userId, FeedType type, String title, String body, Severity severity, Long reportId,
                          Long dashboardId, Long routineId, Metric metric, boolean aiGenerated, String dedupeKey) {
    }
}
