package com.easybi.feed;

import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import com.easybi.feed.FeedApi.FeedItem;
import com.easybi.feed.FeedApi.FeedPage;
import com.easybi.feed.FeedApi.NewItem;
import com.easybi.identity.AppUser;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** The caller's own feed: paging, read state, and adding items (insights, routines). Items are never shared. */
@Service
public class FeedService {

    private static final Logger log = LoggerFactory.getLogger(FeedService.class);
    static final int MAX_LIMIT = 100;

    private final FeedRepository repository;
    private final AppClock clock;
    private final int retentionDays;
    private final boolean schedulerEnabled;

    public FeedService(FeedRepository repository, AppClock clock,
                       @Value("${easybi.feed.retention-days:90}") int retentionDays,
                       @Value("${easybi.scheduler.enabled:true}") boolean schedulerEnabled) {
        if (retentionDays < 1) {
            throw new IllegalStateException("easybi.feed.retention-days must be at least 1");
        }
        this.repository = repository;
        this.clock = clock;
        this.retentionDays = retentionDays;
        this.schedulerEnabled = schedulerEnabled;
    }

    public FeedPage page(AppUser user, Long before, int limit, boolean unreadOnly) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit must be between 1 and " + MAX_LIMIT);
        }
        List<FeedItem> items = repository.page(user.id(), before, limit + 1, unreadOnly);
        if (items.size() <= limit) {
            return new FeedPage(items, null);
        }
        List<FeedItem> shown = items.subList(0, limit);
        return new FeedPage(List.copyOf(shown), shown.getLast().id());
    }

    public void markRead(AppUser user, long id) {
        if (!repository.markRead(user.id(), id)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Feed item not found");
        }
    }

    public int markAllRead(AppUser user) {
        return repository.markAllRead(user.id());
    }

    public long unread(AppUser user) {
        return repository.unread(user.id());
    }

    /** Adds an item (stamped with the current time) unless its dedupe key exists; returns the new id. */
    public Optional<Long> add(NewItem item) {
        return repository.insert(item, clock.offsetNow());
    }

    /** Daily: removes items older than {@code easybi.feed.retention-days}. */
    @Scheduled(cron = "${easybi.feed.cleanup-cron:0 30 3 * * *}", zone = "${easybi.timezone:}")
    public void scheduledCleanup() {
        if (schedulerEnabled) {
            cleanup();
        }
    }

    public int cleanup() {
        int deleted = repository.deleteOlderThan(clock.offsetNow().minusDays(retentionDays));
        if (deleted > 0) {
            log.info("Retention: deleted {} feed item(s) older than {} days", deleted, retentionDays);
        }
        return deleted;
    }
}
