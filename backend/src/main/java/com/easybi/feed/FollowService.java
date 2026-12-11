package com.easybi.feed;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.feed.FeedApi.FollowView;
import com.easybi.identity.AppUser;
import com.easybi.library.LibraryApi.ItemType;
import com.easybi.library.LibraryApi.LibraryItem;
import com.easybi.library.LibraryRepository;
import com.easybi.report.ReportService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Following reports: any user who may read a report may follow it; the list shows only reports still readable. */
@Service
public class FollowService {

    private final FollowRepository follows;
    private final ReportService reports;
    private final LibraryRepository library;
    private final AuditService audit;
    private final int maxFollows;

    public FollowService(FollowRepository follows, ReportService reports, LibraryRepository library,
                         AuditService audit, @Value("${easybi.feed.max-follows-per-user:100}") int maxFollows) {
        this.follows = follows;
        this.reports = reports;
        this.library = library;
        this.audit = audit;
        this.maxFollows = maxFollows;
    }

    public void follow(AppUser user, long reportId) {
        reports.visible(user, reportId, null);
        if (follows.count(user.id()) >= maxFollows) {
            throw new ApiException(HttpStatus.CONFLICT, "You can follow at most " + maxFollows + " reports");
        }
        if (follows.add(user.id(), reportId)) {
            audit.record(user.username(), "REPORT_FOLLOWED", "REPORT", reportId, Map.of());
        }
    }

    public void unfollow(AppUser user, long reportId) {
        if (follows.remove(user.id(), reportId)) {
            audit.record(user.username(), "REPORT_UNFOLLOWED", "REPORT", reportId, Map.of());
        }
    }

    public List<FollowView> list(AppUser user) {
        List<FollowView> views = new ArrayList<>();
        for (FollowRepository.FollowRow f : follows.forUser(user.id())) {
            Optional<LibraryItem> readable = library.find(user, ItemType.REPORT, f.reportId());
            readable.ifPresent(item -> views.add(new FollowView(f.reportId(), item.name(), f.workspaceId(),
                    f.workspaceName(), f.createdAt(), f.lastCheckedAt(), f.lastError())));
        }
        return views;
    }
}
