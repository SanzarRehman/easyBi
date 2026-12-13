package com.easybi.embed;

import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardApi.DashboardRun;
import com.easybi.dashboard.DashboardApi.RunRequest;
import com.easybi.dashboard.DashboardApi.TileReport;
import com.easybi.dashboard.DashboardApi.TileResult;
import com.easybi.dashboard.DashboardRunner;
import com.easybi.dashboard.DashboardService;
import com.easybi.dataset.DatasetApi.CalculationKind;
import com.easybi.dataset.DatasetApi.FieldAccess;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.Hierarchy;
import com.easybi.dataset.DatasetService;
import com.easybi.dataset.FieldSuggester;
import com.easybi.embed.EmbedApi.EmbedDashboard;
import com.easybi.embed.EmbedApi.EmbedField;
import com.easybi.embed.EmbedApi.EmbedHierarchy;
import com.easybi.embed.EmbedApi.EmbedReport;
import com.easybi.embed.EmbedApi.ReportRunRequest;
import com.easybi.embed.EmbedTokenService.Grant;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryCompiler.AppliedSecurity;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportService;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * What an anonymous viewer of a public embed may read: the published dashboard or report, run as the token's creator
 * would see it (their row and column security), read-only. Filters, cross-filters and drills work; row details do
 * not exist here. Results never carry the SQL or which row filters applied.
 */
@Service
public class PublicEmbedService {

    static final int MAX_FILTERS = 50;

    private final DashboardService dashboards;
    private final DashboardRunner runner;
    private final ReportService reports;
    private final DatasetService datasets;

    public PublicEmbedService(DashboardService dashboards, DashboardRunner runner, ReportService reports,
                              DatasetService datasets) {
        this.dashboards = dashboards;
        this.runner = runner;
        this.reports = reports;
        this.datasets = datasets;
    }

    public EmbedDashboard dashboard(Grant grant) {
        AppUser creator = grant.creator();
        DashboardService.Visible v = dashboards.publishedAsViewer(creator, grant.item().id());
        List<TileReport> tileReports = dashboards.tileReports(creator, v);
        Set<Long> datasetIds = new LinkedHashSet<>();
        tileReports.stream().filter(TileReport::available).forEach(r -> datasetIds.add(r.datasetId()));
        List<EmbedField> fields = fields(creator, datasetIds);
        return new EmbedDashboard(grant.item().id(), v.version().name(), v.version().description(),
                v.version().layout(), v.version().filters(), tileReports, fields, hierarchies(datasetIds, fields));
    }

    public DashboardRun runDashboard(Grant grant, RunRequest request) {
        AppUser creator = grant.creator();
        DashboardService.Visible v = dashboards.publishedAsViewer(creator, grant.item().id());
        RunRequest r = request == null ? new RunRequest(null, VersionChoice.PUBLISHED)
                : new RunRequest(request.filters(), VersionChoice.PUBLISHED, request.crossFilters(), request.drills(),
                request.pageId());
        DashboardRun run = runner.run(creator, v, r, "embed-token:" + grant.tokenId());
        List<TileResult> tiles = run.tiles().stream()
                .map(t -> new TileResult(t.tileId(), t.reportId(), sanitize(t.result()), t.errorStatus(), t.error()))
                .toList();
        return new DashboardRun(run.dashboardId(), run.versionNo(), tiles, run.elapsedMillis(), run.executedAt());
    }

    public EmbedReport report(Grant grant) {
        AppUser creator = grant.creator();
        ReportService.Visible r = reports.publishedAsViewer(creator, grant.item().id());
        Set<Long> datasetIds = Set.of(r.version().datasetId());
        List<EmbedField> fields = fields(creator, datasetIds);
        return new EmbedReport(grant.item().id(), r.version().name(), r.version().description(),
                r.version().datasetId(), r.version().visual(), r.version().query(), fields,
                hierarchies(datasetIds, fields));
    }

    public QueryResult runReport(Grant grant, ReportRunRequest request) {
        AppUser creator = grant.creator();
        ReportService.Visible r = reports.publishedAsViewer(creator, grant.item().id());
        List<Filter> filters = request == null || request.filters() == null ? List.of() : request.filters();
        if (filters.size() > MAX_FILTERS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Too many filters in one run");
        }
        for (Filter f : filters) {
            if (f == null || f.field() == null || !FieldSuggester.FIELD_NAME.matcher(f.field()).matches()
                    || f.operator() == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Every filter needs a valid field name and an "
                        + "operator");
            }
        }
        return sanitize(reports.run(creator, r, filters, request == null ? null : request.drill(), null, true,
                new PlanCache(creator)));
    }

    /** The fields the creator may use on the datasets, for the embed's filter bar (hidden ones left out). */
    private List<EmbedField> fields(AppUser creator, Set<Long> datasetIds) {
        List<EmbedField> fields = new ArrayList<>();
        for (long id : datasetIds) {
            Dataset dataset = datasets.load(id);
            datasets.fieldViews(creator, dataset.tables(), dataset.fields()).stream()
                    .filter(f -> f.columnExists() && f.access() != FieldAccess.HIDDEN)
                    .forEach(f -> fields.add(new EmbedField(id, f.name(), f.label(), f.dataType(),
                            f.access() == FieldAccess.MASKED)));
            datasets.calculatedFieldViews(creator, dataset).stream()
                    .filter(c -> c.access() != FieldAccess.HIDDEN && c.error() == null
                            && c.kind() == CalculationKind.ROW)
                    .forEach(c -> fields.add(new EmbedField(id, c.name(), c.label(), c.dataType(), false)));
        }
        return fields;
    }

    /** The datasets' hierarchies over fields the creator may use (see {@link EmbedHierarchy}). */
    private List<EmbedHierarchy> hierarchies(Set<Long> datasetIds, List<EmbedField> usable) {
        List<EmbedHierarchy> result = new ArrayList<>();
        for (long id : datasetIds) {
            Set<String> names = new java.util.HashSet<>();
            usable.stream().filter(f -> f.datasetId() == id).forEach(f -> names.add(f.name()));
            for (Hierarchy h : datasets.load(id).hierarchies()) {
                List<String> levels = h.levels().stream().takeWhile(names::contains).toList();
                if (levels.size() >= 2) {
                    result.add(new EmbedHierarchy(id, h.name(), levels));
                }
            }
        }
        return result;
    }

    /** A result without the SQL and without which row filters applied (they describe the creator's access). */
    static QueryResult sanitize(QueryResult r) {
        if (r == null) {
            return null;
        }
        AppliedSecurity s = r.appliedSecurity();
        AppliedSecurity safe = new AppliedSecurity(List.of(), s == null ? List.of() : s.maskedFields(),
                s != null && s.noRows(), null);
        return new QueryResult(r.datasetId(), r.columns(), r.rows(), r.rowCount(), r.truncated(), r.warnings(), safe,
                null, r.elapsedMillis(), r.executedAt());
    }
}
