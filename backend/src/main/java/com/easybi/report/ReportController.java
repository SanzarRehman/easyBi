package com.easybi.report;

import com.easybi.identity.AppUser;
import com.easybi.library.LibraryApi.ItemType;
import com.easybi.library.LibraryService;
import com.easybi.query.QueryResult;
import com.easybi.report.ReportApi.DuplicateRequest;
import com.easybi.report.ReportApi.PublishRequest;
import com.easybi.report.ReportApi.ReportDetail;
import com.easybi.report.ReportApi.ReportRequest;
import com.easybi.report.ReportApi.ReportSummary;
import com.easybi.report.ReportApi.RunRequest;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportApi.VersionSummary;
import com.easybi.report.ReportApi.VersionView;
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

/**
 * Reports. Workspace viewers read and run published versions; contributors create, save drafts, restore and
 * duplicate; administrators publish and delete.
 */
@RestController
@RequestMapping("/api/reports")
public class ReportController {

    private final ReportService reports;
    private final LibraryService library;
    private final DrillThroughService drillThrough;

    public ReportController(ReportService reports, LibraryService library, DrillThroughService drillThrough) {
        this.reports = reports;
        this.library = library;
        this.drillThrough = drillThrough;
    }

    @GetMapping
    public List<ReportSummary> list(@AuthenticationPrincipal AppUser user,
                                    @RequestParam(required = false) Long workspaceId,
                                    @RequestParam(required = false) Long datasetId,
                                    @RequestParam(required = false) String q) {
        return reports.list(user, workspaceId, datasetId, q);
    }

    @GetMapping("/{id}")
    public ReportDetail get(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                            @RequestParam(required = false) VersionChoice version) {
        ReportDetail detail = reports.detail(user, id, version);
        library.recordView(user, ItemType.REPORT, id);
        return detail;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> create(@AuthenticationPrincipal AppUser user, @RequestBody ReportRequest body) {
        return Map.of("id", reports.create(user, body));
    }

    /** Saves a new draft version. */
    @PutMapping("/{id}")
    public Map<String, Integer> save(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                     @RequestBody ReportRequest body) {
        return Map.of("versionNo", reports.save(user, id, body));
    }

    @PostMapping("/{id}/publish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void publish(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                        @RequestBody(required = false) PublishRequest body) {
        reports.publish(user, id, body == null ? null : body.versionId());
    }

    @PostMapping("/{id}/unpublish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unpublish(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        reports.unpublish(user, id);
    }

    @GetMapping("/{id}/versions")
    public List<VersionSummary> versions(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        return reports.versions(user, id);
    }

    @GetMapping("/{id}/versions/{versionId}")
    public VersionView version(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                               @PathVariable long versionId) {
        return reports.version(user, id, versionId);
    }

    @PostMapping("/{id}/versions/{versionId}/restore")
    public Map<String, Integer> restore(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                        @PathVariable long versionId) {
        return Map.of("versionNo", reports.restore(user, id, versionId));
    }

    @PostMapping("/{id}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> duplicate(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                                       @RequestBody(required = false) DuplicateRequest body) {
        return Map.of("id", reports.duplicate(user, id, body));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AppUser user, @PathVariable long id) {
        reports.delete(user, id);
    }

    /** Runs the report's query with optional extra filters. */
    @PostMapping("/{id}/run")
    public QueryResult run(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                           @RequestBody(required = false) RunRequest body) {
        return reports.run(user, id, body);
    }

    /**
     * The reports a point of this report can drill through to (see {@link DrillThroughService}); with
     * {@code dashboardId}, for the report shown as a tile of that dashboard.
     */
    @GetMapping("/{id}/drillthrough-targets")
    public List<ReportApi.DrillThroughTarget> drillThroughTargets(@AuthenticationPrincipal AppUser user,
                                                                  @PathVariable long id,
                                                                  @RequestParam(required = false) Long dashboardId,
                                                                  @RequestParam(required = false)
                                                                  VersionChoice version) {
        return drillThrough.targets(user, id, dashboardId, version);
    }

    /** The underlying rows of a data point (see {@link ReportApi.DetailsRequest}), with the caller's security. */
    @PostMapping("/{id}/details")
    public QueryResult details(@AuthenticationPrincipal AppUser user, @PathVariable long id,
                               @RequestBody(required = false) ReportApi.DetailsRequest body) {
        return reports.details(user, id, body);
    }
}
