package com.easybi.report;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService;
import com.easybi.query.QueryService.Origin;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.query.Subtotals;
import com.easybi.dataset.DatasetApi.FieldAccess;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.report.ReportApi.DetailsRequest;
import com.easybi.report.ReportApi.Drill;
import com.easybi.report.ReportApi.DuplicateRequest;
import com.easybi.report.ReportApi.ReportDetail;
import com.easybi.report.ReportApi.ReportRequest;
import com.easybi.report.ReportApi.ReportSummary;
import com.easybi.report.ReportApi.RunRequest;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportApi.VersionSummary;
import com.easybi.report.ReportApi.VersionView;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.report.ReportRepository.ReportRow;
import com.easybi.share.ItemAccess;
import com.easybi.share.ShareApi.ItemType;
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reports: a visual spec plus a report query definition against one dataset of the same workspace. Every save is
 * a new version; publishing picks the version viewers get (RPT-10, RPT-18, LIFE-01..03, LIFE-07).
 */
@Service
public class ReportService {

    static final int MAX_OPTIONS_BYTES = 64 * 1024;
    /** "Show details" returns at most this many rows... */
    static final int DETAIL_ROWS = 500;
    /** ...of at most this many fields (the query engine's dimension limit). */
    static final int DETAIL_FIELDS = 50;

    /** A report version the caller may see, with their role and the report row. */
    public record Visible(ReportRow report, VersionView version, MemberRole role) {
    }

    private final ReportRepository repository;
    private final DatasetService datasets;
    private final QueryService queries;
    private final WorkspaceAccess access;
    private final ItemAccess items;
    private final AuditService audit;
    private final JsonMapper json;

    public ReportService(ReportRepository repository, DatasetService datasets, QueryService queries,
                         WorkspaceAccess access, ItemAccess items, AuditService audit, JsonMapper json) {
        this.repository = repository;
        this.datasets = datasets;
        this.queries = queries;
        this.access = access;
        this.items = items;
        this.audit = audit;
        this.json = json;
    }

    public List<ReportSummary> list(AppUser user, Long workspaceId, Long datasetId, String query) {
        if (query != null && query.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Search text is too long");
        }
        return repository.list(user, workspaceId, datasetId, query);
    }

    public ReportDetail detail(AppUser user, long id, VersionChoice choice) {
        Visible v = visible(user, id, choice);
        ReportRow r = v.report();
        return new ReportDetail(r.id(), r.workspaceId(), v.role().name(), v.version(), r.latestVersionNo(),
                r.publishedVersionNo(), r.createdBy(), r.createdAt(), r.updatedBy(), r.updatedAt(), r.publishedBy(),
                r.publishedAt(), r.key());
    }

    /**
     * The version the caller gets: viewers only ever the published one (404 when there is none); editors the
     * latest, or the published one when they ask for it.
     */
    public Visible visible(AppUser user, long id, VersionChoice choice) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        MemberRole role = items.require(user, ItemType.REPORT, id, report.workspaceId(), MemberRole.VIEWER);
        boolean editor = WorkspaceAccess.canEdit(role);
        Long versionId = editor && choice != VersionChoice.PUBLISHED ? Long.valueOf(report.latestVersionId())
                : report.publishedVersionId();
        if (versionId == null) {
            throw editor ? new ApiException(HttpStatus.NOT_FOUND, "This report has no published version")
                    : notFound();
        }
        return new Visible(report, repository.version(id, versionId).orElseThrow(), role);
    }

    /**
     * A report shown as a tile of a dashboard the caller may see (checked by the caller of this method). Their own
     * access decides first; without any, a dashboard shared with them still shows the report's published version,
     * as a viewer, provided it belongs to the dashboard's workspace. This is the only way a dashboard share reaches
     * its reports: they cannot be opened, listed or detailed on their own.
     */
    public Visible visibleOnDashboard(AppUser user, long id, VersionChoice choice, long dashboardWorkspaceId) {
        try {
            return visible(user, id, choice);
        } catch (ApiException e) {
            if (e.status() != HttpStatus.NOT_FOUND) {
                throw e;
            }
            ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
            if (report.workspaceId() != dashboardWorkspaceId || report.publishedVersionId() == null) {
                throw notFound();
            }
            return new Visible(report, repository.version(id, report.publishedVersionId()).orElseThrow(),
                    MemberRole.VIEWER);
        }
    }

    /** The published version for a run as a viewer would see it (embeds), whatever the caller's own role. */
    public Visible publishedAsViewer(AppUser user, long id) {
        Visible v = visible(user, id, VersionChoice.PUBLISHED);
        if (!v.version().published()) {
            throw notFound();
        }
        return new Visible(v.report(), v.version(), MemberRole.VIEWER);
    }

    @Transactional
    public long create(AppUser user, ReportRequest request) {
        if (request.workspaceId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the workspace of the report");
        }
        access.require(user, request.workspaceId(), MemberRole.CONTRIBUTOR, "Workspace");
        Validated valid = validate(user, request.workspaceId(), request, null);
        long id = repository.insertReport(request.workspaceId(), valid.name(), valid.description(), user.id());
        repository.addVersion(id, valid.name(), valid.description(), valid.dataset().id(), request.visual(),
                valid.query(), note(request.note()), user.id());
        audit.record(user.username(), "REPORT_CREATED", "REPORT", id, Map.of("name", valid.name(),
                "workspaceId", request.workspaceId(), "datasetId", valid.dataset().id()));
        return id;
    }

    /** Saves a new draft version; the published version, if any, stays what viewers see. */
    @Transactional
    public int save(AppUser user, long id, ReportRequest request) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        items.require(user, ItemType.REPORT, id, report.workspaceId(), MemberRole.CONTRIBUTOR);
        repository.lock(id);
        Validated valid = validate(user, report.workspaceId(), request, id);
        repository.addVersion(id, valid.name(), valid.description(), valid.dataset().id(), request.visual(),
                valid.query(), note(request.note()), user.id());
        int versionNo = repository.find(id).orElseThrow().latestVersionNo();
        audit.record(user.username(), "REPORT_SAVED", "REPORT", id, Map.of("name", valid.name(),
                "version", versionNo, "datasetId", valid.dataset().id()));
        return versionNo;
    }

    @Transactional
    public void publish(AppUser user, long id, Long versionId) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        access.require(user, report.workspaceId(), MemberRole.ADMIN, "Report");
        long chosen = versionId == null ? report.latestVersionId() : versionId;
        VersionView version = repository.version(id, chosen)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Version not found"));
        repository.setPublished(id, chosen, user.id());
        audit.record(user.username(), "REPORT_PUBLISHED", "REPORT", id, Map.of("name", version.name(),
                "version", version.versionNo()));
    }

    public void unpublish(AppUser user, long id) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        access.require(user, report.workspaceId(), MemberRole.ADMIN, "Report");
        repository.setPublished(id, null, user.id());
        audit.record(user.username(), "REPORT_UNPUBLISHED", "REPORT", id, Map.of("name", report.name()));
    }

    public List<VersionSummary> versions(AppUser user, long id) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        items.require(user, ItemType.REPORT, id, report.workspaceId(), MemberRole.CONTRIBUTOR);
        return repository.versions(id);
    }

    public VersionView version(AppUser user, long id, long versionId) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        items.require(user, ItemType.REPORT, id, report.workspaceId(), MemberRole.CONTRIBUTOR);
        return repository.version(id, versionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Version not found"));
    }

    /** Makes an old version the latest again, as a new version, so history is never rewritten. */
    @Transactional
    public int restore(AppUser user, long id, long versionId) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        items.require(user, ItemType.REPORT, id, report.workspaceId(), MemberRole.CONTRIBUTOR);
        repository.lock(id);
        VersionView old = repository.version(id, versionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Version not found"));
        if (repository.nameTaken(report.workspaceId(), old.name(), id)) {
            throw new ApiException(HttpStatus.CONFLICT, "Another report in the workspace now uses the name '"
                    + old.name() + "'");
        }
        repository.addVersion(id, old.name(), old.description(), old.datasetId(), old.visual(), old.query(),
                "Restored from version " + old.versionNo(), user.id());
        int versionNo = repository.find(id).orElseThrow().latestVersionNo();
        audit.record(user.username(), "REPORT_RESTORED", "REPORT", id, Map.of("fromVersion", old.versionNo(),
                "version", versionNo));
        return versionNo;
    }

    /** Copies the version the caller sees into a new draft report in the same workspace. */
    @Transactional
    public long duplicate(AppUser user, long id, DuplicateRequest request) {
        Visible source = visible(user, id, VersionChoice.LATEST);
        access.require(user, source.report().workspaceId(), MemberRole.CONTRIBUTOR, "Report");
        VersionView v = source.version();
        String name = request == null || request.name() == null || request.name().isBlank()
                ? copyName(source.report().workspaceId(), v.name()) : request.name().trim();
        checkName(source.report().workspaceId(), name, null);
        long copy = repository.insertReport(source.report().workspaceId(), name, v.description(), user.id());
        repository.addVersion(copy, name, v.description(), v.datasetId(), v.visual(), v.query(),
                "Copied from report " + id + " version " + v.versionNo(), user.id());
        audit.record(user.username(), "REPORT_DUPLICATED", "REPORT", copy, Map.of("name", name, "sourceReportId", id,
                "sourceVersion", v.versionNo()));
        return copy;
    }

    @Transactional
    public void delete(AppUser user, long id) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        access.require(user, report.workspaceId(), MemberRole.ADMIN, "Report");
        List<String> dashboards = repository.dashboardsUsing(id);
        if (!dashboards.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "This report is shown on dashboards ("
                    + String.join(", ", dashboards) + "); remove it from them first");
        }
        repository.delete(id);
        audit.record(user.username(), "REPORT_DELETED", "REPORT", id, Map.of("name", report.name()));
    }

    /** Runs the report's query, with extra filters AND-ed on (RPT-09, RPT-14). */
    public QueryResult run(AppUser user, long id, RunRequest request) {
        RunRequest r = request == null ? new RunRequest(List.of(), null) : request;
        return run(user, visible(user, id, r.version()), r.filters(), r.drill(), null, true, new PlanCache(user));
    }

    /** Runs a report version without a drill. */
    public QueryResult run(AppUser user, Visible visible, List<Filter> extraFilters, Long dashboardId,
                           boolean warnSkipped, PlanCache cache) {
        return run(user, visible, extraFilters, null, dashboardId, warnSkipped, cache);
    }

    /**
     * Runs a report version the caller may see; used for single reports and dashboard tiles. Extra filters on
     * fields the dataset lacks are skipped, with a warning when {@code warnSkipped}.
     */
    public QueryResult run(AppUser user, Visible visible, List<Filter> extraFilters, Drill drill, Long dashboardId,
                           boolean warnSkipped, PlanCache cache) {
        return run(user, visible, extraFilters, drill, dashboardId, warnSkipped, cache, null);
    }

    /**
     * As {@link #run(AppUser, Visible, List, Drill, Long, boolean, PlanCache)}; with {@code exportRows}, for an
     * export: a report without its own row limit returns up to {@code exportRows} rows, and its own limit is capped
     * at it.
     */
    public QueryResult run(AppUser user, Visible visible, List<Filter> extraFilters, Drill drill, Long dashboardId,
                           boolean warnSkipped, PlanCache cache, Integer exportRows) {
        Dataset dataset = datasets.load(visible.version().datasetId());
        List<Filter> applicable = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<Filter> extra = extraFilters == null ? List.of() : extraFilters;
        Set<String> hidden = extra.isEmpty() ? Set.of() : hiddenFields(user, dataset);
        for (Filter f : extra) {
            if (f != null && f.field() != null && hidden.contains(f.field())) {
                // A field hidden from the caller cannot filter this report (as if the dataset had no such field);
                // its row policies still apply, so nothing more is shown than the caller may see.
                if (warnSkipped) {
                    skipped.add("Filter on '" + f.field() + "' was not applied: you cannot use this field");
                }
            } else if (f != null && f.field() != null && dataset.field(f.field()).isPresent()) {
                applicable.add(f);
            } else if (warnSkipped) {
                skipped.add("Filter on '" + (f == null || f.field() == null ? "?" : f.field()) + "' was not applied: "
                        + "this report's dataset has no such field");
            }
        }
        QueryDefinition query = withMatrixTotals(visible.version().visual(),
                drilled(dataset, visible.version().query(), drill).withExtraFilters(applicable));
        Origin origin = new Origin(visible.report().id(), dashboardId);
        QueryResult result;
        if (exportRows == null) {
            result = queries.execute(user, dataset, query, origin, cache);
        } else {
            int rows = query.limit() == null ? exportRows : Math.min(query.limit(), exportRows);
            result = queries.execute(user, dataset, query.withLimit(rows), origin, cache, exportRows);
        }
        if (skipped.isEmpty()) {
            return result;
        }
        List<String> warnings = new ArrayList<>(skipped);
        warnings.addAll(result.warnings());
        return result.withWarnings(warnings);
    }

    /**
     * A matrix saved without totals (by the AI or through the API) still gets its subtotals and grand totals: the
     * defaults of {@link Subtotals#matrixDefaults}. Other visuals and matrices with totals run as saved.
     */
    static QueryDefinition withMatrixTotals(VisualSpec visual, QueryDefinition query) {
        if (visual == null || visual.type() != ReportApi.VisualType.MATRIX || query.totals() != null) {
            return query;
        }
        return query.withTotals(Subtotals.matrixDefaults(query));
    }

    /** The fields and calculated fields of {@code dataset} hidden from {@code user}. */
    private Set<String> hiddenFields(AppUser user, Dataset dataset) {
        Set<String> hidden = new HashSet<>();
        datasets.fieldViews(user, dataset.tables(), dataset.fields()).stream()
                .filter(f -> f.access() == FieldAccess.HIDDEN).forEach(f -> hidden.add(f.name()));
        datasets.calculatedFieldViews(user, dataset).stream()
                .filter(c -> c.access() == FieldAccess.HIDDEN).forEach(c -> hidden.add(c.name()));
        return hidden;
    }

    /**
     * The report's query at the drill's level: grouped by the drill's time grain, or with the dimension replaced by
     * another level of the hierarchy (see {@link HierarchyDrill}); a 400 when the drill does not fit the report.
     */
    static QueryDefinition drilled(Dataset dataset, QueryDefinition query, Drill drill) {
        if (drill == null) {
            return query;
        }
        boolean byHierarchy = drill.hierarchy() != null || drill.level() != null;
        if (drill.field() == null || (drill.timeGrain() == null) == !byHierarchy || byHierarchy
                && (drill.hierarchy() == null || drill.level() == null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A drill needs a field and a time grain, or a field, a "
                    + "hierarchy and a level");
        }
        if (byHierarchy) {
            return HierarchyDrill.apply(dataset, query, drill);
        }
        return query.withTimeGrain(drill.field(), drill.timeGrain()).orElseThrow(() -> new ApiException(
                HttpStatus.BAD_REQUEST, "Cannot drill on '" + drill.field() + "': it is not a date dimension with a "
                + "time grain in this report"));
    }

    /**
     * The rows behind a data point: distinct combinations of every field the caller may see, with the report's own
     * filters and the given ones (fields the dataset lacks are skipped), at most {@link #DETAIL_ROWS} rows.
     */
    public QueryResult details(AppUser user, long id, DetailsRequest request) {
        DetailsRequest r = request == null ? new DetailsRequest(List.of(), null, null) : request;
        Visible visible = visible(user, id, r.version());
        Dataset dataset = datasets.load(visible.version().datasetId());
        List<Dimension> dimensions = datasets.fieldViews(user, dataset.tables(), dataset.fields()).stream()
                .filter(f -> f.columnExists() && f.access() != FieldAccess.HIDDEN)
                .limit(DETAIL_FIELDS)
                .map(f -> new Dimension(f.name(), null))
                .toList();
        if (dimensions.isEmpty()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You cannot see any field of this report's dataset");
        }
        List<Filter> filters = new ArrayList<>(visible.version().query().filters());
        for (Filter f : r.filters() == null ? List.<Filter>of() : r.filters()) {
            if (f != null && f.field() != null && dataset.field(f.field()).isPresent()) {
                filters.add(f);
            }
        }
        int limit = r.limit() == null || r.limit() <= 0 ? DETAIL_ROWS : Math.min(r.limit(), DETAIL_ROWS);
        QueryDefinition query = new QueryDefinition(dataset.id(), dimensions, List.of(), filters, List.of(), limit);
        return queries.execute(user, dataset, query, new Origin(visible.report().id(), null), new PlanCache(user));
    }

    // ---- validation -------------------------------------------------------------------------------------------

    private record Validated(String name, String description, Dataset dataset, QueryDefinition query) {
    }

    private Validated validate(AppUser user, long workspaceId, ReportRequest request, Long reportId) {
        String name = request.name() == null ? "" : request.name().trim();
        if (name.isEmpty() || name.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A report needs a name of at most 200 characters");
        }
        if (request.description() != null && request.description().length() > 2000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The description is too long (max 2000 characters)");
        }
        checkName(workspaceId, name, reportId);
        if (request.datasetId() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the dataset of the report");
        }
        Dataset dataset = datasets.readable(user, request.datasetId()).dataset();
        if (dataset.workspaceId() != workspaceId) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The dataset must be in the report's workspace");
        }
        checkVisual(request.visual());
        DrillThroughOptions.validate(request.visual(), dataset);
        if (request.query() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A report needs a query");
        }
        QueryDefinition query = request.query().withDatasetId(dataset.id());
        queries.validate(dataset, query);
        String description = request.description() == null || request.description().isBlank() ? null
                : request.description().trim();
        return new Validated(name, description, dataset, query);
    }

    private void checkVisual(VisualSpec visual) {
        if (visual == null || visual.type() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Choose the visual type of the report");
        }
        if (visual.options() != null && json.writeValueAsString(visual.options()).length() > MAX_OPTIONS_BYTES) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The visual options are too large");
        }
    }

    private void checkName(long workspaceId, String name, Long reportId) {
        if (name.length() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "A report name is at most 200 characters");
        }
        if (repository.nameTaken(workspaceId, name, reportId)) {
            throw new ApiException(HttpStatus.CONFLICT, "A report with that name already exists in the workspace");
        }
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
            throw new ApiException(HttpStatus.BAD_REQUEST, "The version note is too long (max 500 characters)");
        }
        return note == null || note.isBlank() ? null : note.trim();
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "Report not found");
    }
}
