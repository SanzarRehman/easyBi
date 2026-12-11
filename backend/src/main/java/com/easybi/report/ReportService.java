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
import com.easybi.workspace.WorkspaceAccess;
import com.easybi.workspace.WorkspaceService.MemberRole;
import java.util.ArrayList;
import java.util.List;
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

    /** A report version the caller may see, with their role and the report row. */
    public record Visible(ReportRow report, VersionView version, MemberRole role) {
    }

    private final ReportRepository repository;
    private final DatasetService datasets;
    private final QueryService queries;
    private final WorkspaceAccess access;
    private final AuditService audit;
    private final JsonMapper json;

    public ReportService(ReportRepository repository, DatasetService datasets, QueryService queries,
                         WorkspaceAccess access, AuditService audit, JsonMapper json) {
        this.repository = repository;
        this.datasets = datasets;
        this.queries = queries;
        this.access = access;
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
        MemberRole role = access.require(user, report.workspaceId(), MemberRole.VIEWER, "Report");
        boolean editor = WorkspaceAccess.canEdit(role);
        Long versionId = editor && choice != VersionChoice.PUBLISHED ? Long.valueOf(report.latestVersionId())
                : report.publishedVersionId();
        if (versionId == null) {
            throw editor ? new ApiException(HttpStatus.NOT_FOUND, "This report has no published version")
                    : notFound();
        }
        return new Visible(report, repository.version(id, versionId).orElseThrow(), role);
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
        access.require(user, report.workspaceId(), MemberRole.CONTRIBUTOR, "Report");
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
        access.require(user, report.workspaceId(), MemberRole.CONTRIBUTOR, "Report");
        return repository.versions(id);
    }

    public VersionView version(AppUser user, long id, long versionId) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        access.require(user, report.workspaceId(), MemberRole.CONTRIBUTOR, "Report");
        return repository.version(id, versionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Version not found"));
    }

    /** Makes an old version the latest again, as a new version, so history is never rewritten. */
    @Transactional
    public int restore(AppUser user, long id, long versionId) {
        ReportRow report = repository.find(id).orElseThrow(ReportService::notFound);
        access.require(user, report.workspaceId(), MemberRole.CONTRIBUTOR, "Report");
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
        return run(user, visible(user, id, r.version()), r.filters(), null, true, new PlanCache(user));
    }

    /**
     * Runs a report version the caller may see; used for single reports and dashboard tiles. Extra filters on
     * fields the dataset lacks are skipped, with a warning when {@code warnSkipped}.
     */
    public QueryResult run(AppUser user, Visible visible, List<Filter> extraFilters, Long dashboardId,
                           boolean warnSkipped, PlanCache cache) {
        Dataset dataset = datasets.load(visible.version().datasetId());
        List<Filter> applicable = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (Filter f : extraFilters == null ? List.<Filter>of() : extraFilters) {
            if (f != null && f.field() != null && dataset.field(f.field()).isPresent()) {
                applicable.add(f);
            } else if (warnSkipped) {
                skipped.add("Filter on '" + (f == null || f.field() == null ? "?" : f.field()) + "' was not applied: "
                        + "this report's dataset has no such field");
            }
        }
        QueryDefinition query = visible.version().query().withExtraFilters(applicable);
        QueryResult result = queries.execute(user, dataset, query, new Origin(visible.report().id(), dashboardId),
                cache);
        if (skipped.isEmpty()) {
            return result;
        }
        List<String> warnings = new ArrayList<>(skipped);
        warnings.addAll(result.warnings());
        return new QueryResult(result.datasetId(), result.columns(), result.rows(), result.rowCount(),
                result.truncated(), warnings, result.appliedSecurity(), result.sql(), result.elapsedMillis(),
                result.executedAt());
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
