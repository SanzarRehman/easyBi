package com.easybi.feed;

import com.easybi.feed.FeedApi.FeedPage;
import com.easybi.feed.FeedApi.FollowView;
import com.easybi.feed.FeedApi.RefreshResult;
import com.easybi.feed.FeedApi.UnreadCount;
import com.easybi.identity.AppUser;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The caller's feed and followed reports. */
@RestController
public class FeedController {

    private final FeedService feed;
    private final FollowService follows;
    private final InsightEngine insights;

    public FeedController(FeedService feed, FollowService follows, InsightEngine insights) {
        this.feed = feed;
        this.follows = follows;
        this.insights = insights;
    }

    @GetMapping("/api/feed")
    public FeedPage page(@AuthenticationPrincipal AppUser user, @RequestParam(required = false) Long before,
                         @RequestParam(defaultValue = "20") int limit,
                         @RequestParam(defaultValue = "false") boolean unreadOnly) {
        return feed.page(user, before, limit, unreadOnly);
    }

    @GetMapping("/api/feed/unread-count")
    public UnreadCount unread(@AuthenticationPrincipal AppUser user) {
        return new UnreadCount(feed.unread(user));
    }

    @PostMapping("/api/feed/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        feed.markRead(user, id);
    }

    @PostMapping("/api/feed/read-all")
    public Map<String, Integer> readAll(@AuthenticationPrincipal AppUser user) {
        return Map.of("updated", feed.markAllRead(user));
    }

    /** Checks the caller's followed reports now (rate-limited per user). */
    @PostMapping("/api/feed/refresh")
    public RefreshResult refresh(@AuthenticationPrincipal AppUser user) {
        return insights.refresh(user);
    }

    @GetMapping("/api/follows")
    public List<FollowView> follows(@AuthenticationPrincipal AppUser user) {
        return follows.list(user);
    }

    @PutMapping("/api/follows/reports/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void follow(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        follows.follow(user, id);
    }

    @DeleteMapping("/api/follows/reports/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfollow(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        follows.unfollow(user, id);
    }
}
