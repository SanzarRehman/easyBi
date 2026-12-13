package com.easybi.dashboard;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardApi.DashboardDetail;
import com.easybi.dashboard.DashboardApi.DashboardFilter;
import com.easybi.dashboard.DashboardApi.DashboardRequest;
import com.easybi.dashboard.DashboardApi.DashboardSummary;
import com.easybi.dashboard.DashboardApi.Layout;
import com.easybi.dashboard.DashboardApi.Page;
import com.easybi.dashboard.DashboardApi.Tile;
import com.easybi.dashboard.DashboardApi.TileReport;
import com.easybi.dashboard.DashboardApi.TileType;
import com.easybi.dashboard.DashboardApi.VersionSummary;
import com.easybi.dashboard.DashboardApi.VersionView;
import com.easybi.dashboard.DashboardRepository.DashboardRow;
import com.easybi.dataset.FieldSuggester;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportService;
import com.easybi.share.ItemAccess;
import com.easybi.share.ShareApi.ItemType;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dashboards: a grid of report and text tiles with dashboard-level filters, versioned like reports (DB-01, DB-02,
 * DB-04, DB-09). Running the tiles is {@link DashboardRunner}'s job.
 */
@Service
public class DashboardService {

    static final int MAX_TILES = 100;
    static final int MAX_FILTERS = 30;
    static final int MAX_MARKDOWN = 20_000;
    static final int MAX_PAGES = 20;
    static final int MAX_PAGE_NAME = 100;
    private static final java.util.regex.Pattern PAGE_ID = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{1,60}");

    /** A dashboard version the caller may see, with their role. */
    public record Visible(DashboardRow dashboard, VersionView version, MemberRole role) {
        public VersionChoice reportVersions() {
            return WorkspaceAccess.canEdit(role) ? VersionChoice.LATEST : VersionChoice.PUBLISHED;
        }
    }

    private final DashboardRepository repository;
    private final ReportService reports;
    private final WorkspaceAccess access;
    private final ItemAccess items;
    private final AuditService audit;

    public DashboardService(DashboardRepository repository, ReportService reports, WorkspaceAccess access,
                            ItemAccess items, AuditService audit) {
        this.repository = repository;
        this.reports = reports;
        this.access = access;
        this.items = items;
        this.audit = audit;
    }

    public List<DashboardSummary> list(AppUser user, Long workspaceId, String query) {
        if (query != null && query.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Search text is too long");
        }
        return repository.list(user, workspaceId, query);
    }

    public Visible visible(AppUser user, long id, VersionChoice choice) {
        DashboardRow dashboard = repository.find(id).orElseThrow(DashboardService::notFound);
        MemberRole role = items.require(user, ItemType.DASHBOARD, id, dashboard.workspaceId(), MemberRole.VIEWER);
        boolean editor = WorkspaceAccess.canEdit(role);
        Long versionId = editor && choice != VersionChoice.PUBLISHED ? Long.valueOf(dashboard.latestVersionId())
                : dashboard.publishedVersionId();
        if (versionId == null) {
            throw editor ? new ApiException(HttpStatus.NOT_FOUND, "This dashboard has no published version")
                    : notFound();
        }
        return new Visible(dashboard, repository.version(id, versionId).orElseThrow(), role);
    }

    /** The dashboard with the report spec of every report tile, as the caller may see it (one request, no N+1). */
    public DashboardDetail detail(AppUser user, long id, VersionChoice choice) {
        Visible v = visible(user, id, choice);
        List<TileReport> tileReports = tileReports(user, v);
        DashboardRow d = v.dashboard();
        return new DashboardDetail(d.id(), d.workspaceId(), v.role().name(), v.version(), d.latestVersionNo(),
                d.publishedVersionNo(), tileReports, d.createdBy(), d.createdAt(), d.updatedBy(), d.updatedAt(),
                d.publishedBy(), d.publishedAt(), d.key());
    }

    /**
     * The published dashboard as a viewer gets it, for a run on behalf of {@code user} (embeds): their data rights,
     * but never drafts, whatever their own role.
     */
    public Visible publishedAsViewer(AppUser user, long id) {
        Visible v = visible(user, id, VersionChoice.PUBLISHED);
        if (!v.version().published()) {
            throw notFound();
        }
        return new Visible(v.dashboard(), v.version(), MemberRole.VIEWER);
    }

    /** The spec of every report tile of a visible dashboard version, once per report. */
    public List<TileReport> tileReports(AppUser user, Visible v) {
        Set<Long> reportIds = new LinkedHashSet<>();
        v.version().layout().tiles().stream().filter(t -> t.type() == TileType.REPORT)
                .forEach(t -> reportIds.add(t.reportId()));
        List<TileReport> tileReports = new ArrayList<>();
        for (long reportId : reportIds) {
            tileReports.add(tileReport(user, reportId, v.reportVersions(), v.dashboard().workspaceId()));
        }
        return tileReports;
    }

    private TileReport tileReport(AppUser user, long reportId, VersionChoice choice, long workspaceId) {
        try {
            ReportService.Visible r = reports.visibleOnDashboard(user, reportId, choice, workspaceId);
            return new TileReport(reportId, true, null, r.version().name(), r.version().description(),
                    r.version().datasetId(), r.version().versionNo(), r.version().visual(), r.version().query());
        } catch (ApiException e) {
            String reason = e.status() == HttpStatus.NOT_FOUND ? "This report is not available to you"
                    : e.getMessage();
            return new TileReport(reportId, false, reason, null, null, null, null, null, null);
        }
    }

    @Transactional
    public long create(AppUser user, DashboardRequest request) {
        if (request.workspaceId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the workspace of the dashboard");
        }
        access.require(user, request.workspaceId(), MemberRole.CONTRIBUTOR, "Workspace");
        Validated valid = validate(request.workspaceId(), request, null);
        long id = repository.insertDashboard(request.workspaceId(), valid.name(), valid.description(), user.id());
        repository.addVersion(id, valid.name(), valid.description(), valid.layout(), valid.filters(),
                note(request.note()), user.id());
        audit.record(user.username(), "DASHBOARD_CREATED", "DASHBOARD", id, Map.of("name", valid.name(),
                "workspaceId", request.workspaceId(), "tiles", valid.layout().tiles().size()));
        return id;
    }

    @Transactional
    public int save(AppUser user, long id, DashboardRequest request) {
        DashboardRow dashboard = repository.find(id).orElseThrow(DashboardService::notFound);
        items.require(user, ItemType.DASHBOARD, id, dashboard.workspaceId(), MemberRole.CONTRIBUTOR);
        repository.lock(id);
        Validated valid = validate(dashboard.workspaceId(), request, id);
        repository.addVersion(id, valid.name(), valid.description(), valid.layout(), valid.filters(),
                note(request.note()), user.id());
        int versionNo = repository.find(id).orElseThrow().latestVersionNo();
        audit.record(user.username(), "DASHBOARD_SAVED", "DASHBOARD", id, Map.of("name", valid.name(),
                "version", versionNo, "tiles", valid.layout().tiles().size()));
        return versionNo;
    }

    @Transactional
    public void publish(AppUser user, long id, Long versionId) {
        DashboardRow dashboard = repository.find(id).orElseThrow(DashboardService::notFound);
        access.require(user, dashboard.workspaceId(), MemberRole.ADMIN, "Dashboard");
        long chosen = versionId == null ? dashboard.latestVersionId() : versionId;
        VersionView version = repository.version(id, chosen)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Version not found"));
        repository.setPublished(id, chosen, user.id());
        audit.record(user.username(), "DASHBOARD_PUBLISHED", "DASHBOARD", id, Map.of("name", version.name(),
                "version", version.versionNo()));
    }

    public void unpublish(AppUser user, long id) {
        DashboardRow dashboard = repository.find(id).orElseThrow(DashboardService::notFound);
        access.require(user, dashboard.workspaceId(), MemberRole.ADMIN, "Dashboard");
        repository.setPublished(id, null, user.id());
        audit.record(user.username(), "DASHBOARD_UNPUBLISHED", "DASHBOARD", id, Map.of("name", dashboard.name()));
    }

    public List<VersionSummary> versions(AppUser user, long id) {
        DashboardRow dashboard = repository.find(id).orElseThrow(DashboardService::notFound);
        items.require(user, ItemType.DASHBOARD, id, dashboard.workspaceId(), MemberRole.CONTRIBUTOR);
        return repository.versions(id);
    }

    @Transactional
    public int restore(AppUser user, long id, long versionId) {
        DashboardRow dashboard = repository.find(id).orElseThrow(DashboardService::notFound);
        items.require(user, ItemType.DASHBOARD, id, dashboard.workspaceId(), MemberRole.CONTRIBUTOR);
        repository.lock(id);
        VersionView old = repository.version(id, versionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Version not found"));
        if (repository.nameTaken(dashboard.workspaceId(), old.name(), id)) {
            throw new ApiException(HttpStatus.CONFLICT, "Another dashboard in the workspace now uses the name '"
                    + old.name() + "'");
        }
        repository.addVersion(id, old.name(), old.description(), old.layout(), old.filters(),
                "Restored from version " + old.versionNo(), user.id());
        int versionNo = repository.find(id).orElseThrow().latestVersionNo();
        audit.record(user.username(), "DASHBOARD_RESTORED", "DASHBOARD", id, Map.of("fromVersion", old.versionNo(),
                "version", versionNo));
        return versionNo;
    }

    @Transactional
    public long duplicate(AppUser user, long id, String requestedName) {
        Visible source = visible(user, id, VersionChoice.LATEST);
        long workspaceId = source.dashboard().workspaceId();
        access.require(user, workspaceId, MemberRole.CONTRIBUTOR, "Dashboard");
        VersionView v = source.version();
        String name = requestedName == null || requestedName.isBlank() ? copyName(workspaceId, v.name())
                : requestedName.trim();
        if (name.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A dashboard name is at most 200 characters");
        }
        if (repository.nameTaken(workspaceId, name, null)) {
            throw new ApiException(HttpStatus.CONFLICT, "A dashboard with that name already exists in the workspace");
        }
        long copy = repository.insertDashboard(workspaceId, name, v.description(), user.id());
        repository.addVersion(copy, name, v.description(), v.layout(), v.filters(),
                "Copied from dashboard " + id + " version " + v.versionNo(), user.id());
        audit.record(user.username(), "DASHBOARD_DUPLICATED", "DASHBOARD", copy, Map.of("name", name,
                "sourceDashboardId", id, "sourceVersion", v.versionNo()));
        return copy;
    }

    @Transactional
    public void delete(AppUser user, long id) {
        DashboardRow dashboard = repository.find(id).orElseThrow(DashboardService::notFound);
        access.require(user, dashboard.workspaceId(), MemberRole.ADMIN, "Dashboard");
        repository.delete(id);
        audit.record(user.username(), "DASHBOARD_DELETED", "DASHBOARD", id, Map.of("name", dashboard.name()));
    }

    // ---- validation -------------------------------------------------------------------------------------------

    private record Validated(String name, String description, Layout layout, List<DashboardFilter> filters) {
    }

    private Validated validate(long workspaceId, DashboardRequest request, Long dashboardId) {
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty() || name.length() > 200) {
            throw bad("A dashboard needs a name of at most 200 characters");
        }
        if (request.description() != null && request.description().length() > 2000) {
            throw bad("The description is too long (max 2000 characters)");
        }
        if (repository.nameTaken(workspaceId, name, dashboardId)) {
            throw new ApiException(HttpStatus.CONFLICT, "A dashboard with that name already exists in the workspace");
        }
        Layout layout = validatePages(request.layout());
        validateTiles(workspaceId, layout.tiles());
        List<DashboardFilter> filters = request.filters() == null ? List.of() : List.copyOf(request.filters());
        validateFilters(filters);
        String description = request.description() == null || request.description().isBlank() ? null
                : request.description().trim();
        return new Validated(name, description, layout, filters);
    }

    /**
     * Checks the pages (1 to {@link #MAX_PAGES}; none means one empty page): unique ids of letters, digits, '-' and
     * '_' (at most 60), names of 1 to {@link #MAX_PAGE_NAME} characters. Returns the layout with names trimmed.
     */
    static Layout validatePages(Layout requested) {
        if (requested == null || requested.pages().isEmpty()) {
            return Layout.ofTiles(List.of());
        }
        if (requested.pages().size() > MAX_PAGES) {
            throw bad("A dashboard can have at most " + MAX_PAGES + " pages");
        }
        Set<String> ids = new HashSet<>();
        List<Page> pages = new ArrayList<>();
        for (Page p : requested.pages()) {
            if (p == null || p.id() == null || !PAGE_ID.matcher(p.id()).matches()) {
                throw bad("Every page needs an id of at most 60 letters, digits, '-' or '_'");
            }
            if (!ids.add(p.id())) {
                throw bad("Two pages have the id '" + p.id() + "'");
            }
            String name = p.name() == null ? "" : p.name().trim();
            if (name.isEmpty() || name.length() > MAX_PAGE_NAME) {
                throw bad("Every page needs a name of at most " + MAX_PAGE_NAME + " characters");
            }
            pages.add(new Page(p.id(), name, p.tiles()));
        }
        return new Layout(pages);
    }

    private void validateTiles(long workspaceId, List<Tile> tiles) {
        if (tiles.size() > MAX_TILES) {
            throw bad("A dashboard can have at most " + MAX_TILES + " tiles (on all pages)");
        }
        Set<String> ids = new HashSet<>();
        List<Long> reportIds = new ArrayList<>();
        for (Tile t : tiles) {
            if (t == null || t.id() == null || t.id().isBlank() || t.id().length() > 60) {
                throw bad("Every tile needs an id of at most 60 characters");
            }
            if (!ids.add(t.id())) {
                throw bad("Two tiles have the id '" + t.id() + "' (tile ids are unique across pages)");
            }
            if (t.type() == null) {
                throw bad("Tile '" + t.id() + "' needs a type (REPORT or TEXT)");
            }
            if (t.x() == null || t.y() == null || t.w() == null || t.h() == null || t.x() < 0 || t.x() > 11
                    || t.w() < 1 || t.x() + t.w() > 12 || t.y() < 0 || t.y() > 10_000 || t.h() < 1 || t.h() > 100) {
                throw bad("Tile '" + t.id() + "' does not fit the 12-column grid (x 0-11, w 1-12, x + w <= 12, "
                        + "y >= 0, h 1-100)");
            }
            if (t.titleOverride() != null && t.titleOverride().length() > 200) {
                throw bad("The title of tile '" + t.id() + "' is too long");
            }
            if (t.type() == TileType.REPORT) {
                if (t.reportId() == null || t.markdown() != null) {
                    throw bad("Report tile '" + t.id() + "' needs a reportId and no markdown");
                }
                reportIds.add(t.reportId());
            } else if (t.reportId() != null || t.markdown() == null || t.markdown().length() > MAX_MARKDOWN) {
                throw bad("Text tile '" + t.id() + "' needs markdown (at most " + MAX_MARKDOWN
                        + " characters) and no reportId");
            }
        }
        Set<Long> found = new HashSet<>(repository.reportsInWorkspace(workspaceId, reportIds));
        for (Long reportId : reportIds) {
            if (!found.contains(reportId)) {
                throw bad("Report " + reportId + " is not a report of this workspace");
            }
        }
    }

    static void validateFilters(List<DashboardFilter> filters) {
        if (filters.size() > MAX_FILTERS) {
            throw bad("A dashboard can have at most " + MAX_FILTERS + " filters");
        }
        for (DashboardFilter f : filters) {
            if (f == null || f.field() == null || !FieldSuggester.FIELD_NAME.matcher(f.field()).matches()) {
                throw bad("Every dashboard filter needs a valid field name");
            }
            if (f.operator() == null) {
                throw bad("The filter on '" + f.field() + "' needs an operator");
            }
            if (f.values() != null && f.values().size() > 1000 || f.appliesTo() != null && f.appliesTo().size() > 100
                    || f.label() != null && f.label().length() > 200 || f.id() != null && f.id().length() > 60) {
                throw bad("The filter on '" + f.field() + "' is too large");
            }
        }
    }

    /** Whether the filter has what its operator needs; one with no selection applies to nothing. */
    public static boolean active(DashboardFilter f) {
        boolean noValues = f.values() == null || f.values().isEmpty();
        return f.operator() == Operator.IS_NULL || f.operator() == Operator.IS_NOT_NULL || !noValues;
    }

    private String copyName(long workspaceId, String name) {
        String base = "Copy of " + name;
        String candidate = base;
        for (int n = 2; repository.nameTaken(workspaceId, candidate, null); n++) {
            candidate = base + " (" + n + ")";
        }
        return candidate.length() > 200 ? candidate.substring(0, 200) : candidate;
    }

    private static String note(String note) {
        if (note != null && note.length() > 500) {
            throw bad("The version note is too long (max 500 characters)");
        }
        return note == null || note.isBlank() ? null : note.trim();
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Dashboard not found");
    }
}
