package com.easybi.dashboard;

import com.easybi.dashboard.DashboardApi.DashboardDetail;
import com.easybi.dashboard.DashboardApi.DashboardRequest;
import com.easybi.dashboard.DashboardApi.DashboardRun;
import com.easybi.dashboard.DashboardApi.DashboardSummary;
import com.easybi.dashboard.DashboardApi.RunRequest;
import com.easybi.dashboard.DashboardApi.VersionSummary;
import com.easybi.identity.AppUser;
import com.easybi.library.LibraryApi.ItemType;
import com.easybi.library.LibraryService;
import com.easybi.report.ReportApi.DuplicateRequest;
import com.easybi.report.ReportApi.PublishRequest;
import com.easybi.report.ReportApi.VersionChoice;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Dashboards: same permission model as reports, plus a batch endpoint that runs every tile at once. */
@RestController
@RequestMapping("/api/dashboards")
public class DashboardController {

    private final DashboardService dashboards;
    private final DashboardRunner runner;
    private final LibraryService library;

    public DashboardController(DashboardService dashboards, DashboardRunner runner, LibraryService library) {
        this.dashboards = dashboards;
        this.runner = runner;
        this.library = library;
    }

    @GetMapping
    public List<DashboardSummary> list(@AuthenticationPrincipal AppUser user,
                                       @RequestParam(required = false) Long workspaceId,
                                       @RequestParam(required = false) String q) {
        return dashboards.list(user, workspaceId, q);
    }

    /** The dashboard with every report tile's spec (visual + query), in the version the caller gets. */
    @GetMapping("/{id}")
    public DashboardDetail get(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                               @RequestParam(required = false) VersionChoice version) {
        DashboardDetail detail = dashboards.detail(user, id, version);
        library.recordView(user, ItemType.DASHBOARD, id);
        return detail;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> create(@AuthenticationPrincipal AppUser user, @RequestBody DashboardRequest body) {
        return Map.of("id", dashboards.create(user, body));
    }

    @PutMapping("/{id}")
    public Map<String, Integer> save(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                     @RequestBody DashboardRequest body) {
        return Map.of("versionNo", dashboards.save(user, id, body));
    }

    @PostMapping("/{id}/publish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void publish(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                        @RequestBody(required = false) PublishRequest body) {
        dashboards.publish(user, id, body == null ? null : body.versionId());
    }

    @PostMapping("/{id}/unpublish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unpublish(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        dashboards.unpublish(user, id);
    }

    @GetMapping("/{id}/versions")
    public List<VersionSummary> versions(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return dashboards.versions(user, id);
    }

    @PostMapping("/{id}/versions/{versionId}/restore")
    public Map<String, Integer> restore(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                        @PathVariable long versionId) {
        return Map.of("versionNo", dashboards.restore(user, id, versionId));
    }

    @PostMapping("/{id}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> duplicate(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                       @RequestBody(required = false) DuplicateRequest body) {
        return Map.of("id", dashboards.duplicate(user, id, body == null ? null : body.name()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        dashboards.delete(user, id);
    }

    /** Runs every report tile with the dashboard filters (or the given selections) in one request. */
    @PostMapping("/{id}/run")
    public DashboardRun run(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                            @RequestBody(required = false) RunRequest body) {
        return runner.run(user, id, body);
    }
}
