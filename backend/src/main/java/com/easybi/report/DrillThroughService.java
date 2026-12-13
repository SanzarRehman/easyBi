package com.easybi.report;

import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardService;
import com.easybi.dataset.DatasetApi.FieldAccess;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetService;
import com.easybi.identity.AppUser;
import com.easybi.report.ReportApi.DrillThroughTarget;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportApi.VersionView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Lists the reports a point of a report (or of a dashboard tile) can drill through to: reports of the same workspace
 * marked as drill-through targets, that the caller may open on their own (workspace role or a share of the report
 * itself; viewers get the published version), whose drill-through fields the caller may use in both the source's and
 * the target's dataset. Reports the caller cannot open are never listed. Opening a target runs it as usual, with the
 * clicked values as ordinary filters, so its own security applies.
 */
@Service
public class DrillThroughService {

    /** At most this many candidate reports are checked per request. */
    static final int MAX_CANDIDATES = 100;

    private final ReportRepository repository;
    private final ReportService reports;
    private final DashboardService dashboards;
    private final DatasetService datasets;

    public DrillThroughService(ReportRepository repository, ReportService reports, DashboardService dashboards,
                               DatasetService datasets) {
        this.repository = repository;
        this.reports = reports;
        this.datasets = datasets;
        this.dashboards = dashboards;
    }

    /**
     * The targets for report {@code reportId}, as seen by {@code user}. With {@code dashboardId} the report is a tile
     * of that dashboard, which the caller may see (a dashboard share reaches its tiles but not other reports).
     */
    public List<DrillThroughTarget> targets(AppUser user, long reportId, Long dashboardId, VersionChoice version) {
        ReportService.Visible source = source(user, reportId, dashboardId, version);
        Map<Long, Set<String>> usable = new HashMap<>();
        Set<String> sourceFields = usableFields(user, source.version().datasetId(), usable);
        List<DrillThroughTarget> targets = new ArrayList<>();
        List<Long> candidates = repository.drillThroughCandidates(source.report().workspaceId(), reportId);
        for (long id : candidates.subList(0, Math.min(candidates.size(), MAX_CANDIDATES))) {
            VersionView target;
            try {
                target = reports.visible(user, id, VersionChoice.LATEST).version();
            } catch (ApiException e) {
                continue;
            }
            DrillThroughOptions.Settings settings = DrillThroughOptions.read(target.visual());
            if (settings == null || !sourceFields.containsAll(settings.fields())
                    || !usableFields(user, target.datasetId(), usable).containsAll(settings.fields())) {
                continue;
            }
            targets.add(new DrillThroughTarget(id, target.name(), target.description(), target.datasetId(),
                    target.visual().type(), settings.fields(), settings.keepAllFilters()));
        }
        return targets;
    }

    private ReportService.Visible source(AppUser user, long reportId, Long dashboardId, VersionChoice version) {
        if (dashboardId == null) {
            return reports.visible(user, reportId, version);
        }
        DashboardService.Visible dashboard = dashboards.visible(user, dashboardId, version);
        boolean onDashboard = dashboard.version().layout().tiles().stream()
                .anyMatch(t -> t.reportId() != null && t.reportId() == reportId);
        if (!onDashboard) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Report not found on this dashboard");
        }
        return reports.visibleOnDashboard(user, reportId, dashboard.reportVersions(),
                dashboard.dashboard().workspaceId());
    }

    /** The field and row-level calculated field names of a dataset the caller may use (not hidden), cached. */
    private Set<String> usableFields(AppUser user, long datasetId, Map<Long, Set<String>> cache) {
        return cache.computeIfAbsent(datasetId, id -> {
            Dataset dataset = datasets.load(id);
            Set<String> names = new HashSet<>();
            datasets.fieldViews(user, dataset.tables(), dataset.fields()).stream()
                    .filter(f -> f.columnExists() && f.access() != FieldAccess.HIDDEN)
                    .forEach(f -> names.add(f.name()));
            datasets.calculatedFieldViews(user, dataset).stream()
                    .filter(c -> c.access() != FieldAccess.HIDDEN && c.error() == null
                            && c.kind() == com.easybi.dataset.DatasetApi.CalculationKind.ROW)
                    .forEach(c -> names.add(c.name()));
            return names;
        });
    }
}
