package com.easybi.export;

import com.easybi.dashboard.DashboardApi.CrossFilter;
import com.easybi.dashboard.DashboardApi.DashboardDetail;
import com.easybi.dashboard.DashboardApi.DashboardFilter;
import com.easybi.dashboard.DashboardApi.DashboardRun;
import com.easybi.dashboard.DashboardApi.RunRequest;
import com.easybi.dashboard.DashboardApi.Tile;
import com.easybi.dashboard.DashboardApi.TileDrill;
import com.easybi.dashboard.DashboardApi.TileReport;
import com.easybi.dashboard.DashboardApi.TileResult;
import com.easybi.dashboard.DashboardApi.TileType;
import com.easybi.dashboard.DashboardRunner;
import com.easybi.dashboard.DashboardService;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.report.ReportService;
import com.easybi.report.ReportService.Visible;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Takes a {@link Snapshot} of a report or dashboard for one user: the same runs as the viewers make (filters,
 * selections, drills), with that user's row and column security, each report returning at most {@code rows} rows
 * (more than the viewers' default for exports, a few for emails).
 */
@Service
public class SnapshotService {

    private final ReportService reports;
    private final DashboardService dashboards;
    private final DashboardRunner runner;

    public SnapshotService(ReportService reports, DashboardService dashboards, DashboardRunner runner) {
        this.reports = reports;
        this.dashboards = dashboards;
        this.runner = runner;
    }

    /** A report as {@code user} runs it with {@code request} (null: as saved). Errors are thrown as for a run. */
    public Snapshot report(AppUser user, long id, com.easybi.report.ReportApi.RunRequest request, int rows) {
        com.easybi.report.ReportApi.RunRequest r = request == null
                ? new com.easybi.report.ReportApi.RunRequest(List.of(), null) : request;
        Visible visible = reports.visible(user, id, r.version());
        QueryResult result = reports.run(user, visible, r.filters(), r.drill(), null, true, new PlanCache(user),
                rows);
        List<String> filters = new ArrayList<>();
        visible.version().query().filters().forEach(f -> filters.add(FilterText.describe(f)));
        if (r.filters() != null) {
            r.filters().stream().filter(f -> f != null && f.field() != null)
                    .forEach(f -> filters.add(FilterText.describe(f)));
        }
        if (r.drill() != null) {
            filters.add(drillText(r.drill().field(), r.drill().timeGrain() == null ? null
                    : r.drill().timeGrain().name()));
        }
        String name = visible.version().name();
        return new Snapshot(Snapshot.Kind.REPORT, id, name, visible.version().versionNo(), filters,
                List.of(new Snapshot.Tile("report", name, visible.version().visual(), result, null, null)));
    }

    /**
     * A dashboard as {@code user} sees it with {@code request} (null: the saved filters), only {@code tileId} when
     * given. Tiles that cannot run for the user carry their error; text tiles are included unless one tile is asked.
     */
    public Snapshot dashboard(AppUser user, long id, RunRequest request, String tileId, int rows) {
        RunRequest r = request == null ? new RunRequest(null, null) : request;
        DashboardDetail detail = dashboards.detail(user, id, r.version());
        DashboardRun run = runner.runForExport(user, id, r, tileId, rows);
        Map<String, TileResult> results = new HashMap<>();
        run.tiles().forEach(t -> results.put(t.tileId(), t));
        Map<Long, TileReport> reportsById = new HashMap<>();
        detail.reports().forEach(t -> reportsById.put(t.reportId(), t));

        List<Tile> layout = new ArrayList<>(detail.version().layout().tiles());
        layout.sort((a, b) -> a.y() == null || b.y() == null || a.y().equals(b.y())
                ? Integer.compare(a.x() == null ? 0 : a.x(), b.x() == null ? 0 : b.x()) : Integer.compare(a.y(), b.y()));
        Map<String, String> titles = new HashMap<>();
        List<Snapshot.Tile> tiles = new ArrayList<>();
        for (Tile t : layout) {
            TileReport report = t.reportId() == null ? null : reportsById.get(t.reportId());
            String title = title(t, report);
            titles.put(t.id(), title);
            if (t.type() == TileType.TEXT) {
                if (tileId == null) {
                    tiles.add(new Snapshot.Tile(t.id(), title, null, null, null, t.markdown() == null ? ""
                            : t.markdown()));
                }
                continue;
            }
            TileResult result = results.get(t.id());
            if (result == null) {
                continue;
            }
            tiles.add(new Snapshot.Tile(t.id(), title, report == null ? null : report.visual(), result.result(),
                    result.error(), null));
        }
        List<DashboardFilter> filters = r.filters() != null ? r.filters() : detail.version().filters();
        List<String> applied = new ArrayList<>();
        for (DashboardFilter f : filters) {
            if (f != null && DashboardService.active(f)) {
                String label = f.label() == null || f.label().isBlank() ? f.field() : f.label();
                applied.add(FilterText.describe(label, f.operator(), f.values()));
            }
        }
        for (CrossFilter c : r.crossFilters() == null ? List.<CrossFilter>of() : r.crossFilters()) {
            if (c != null && c.filters() != null) {
                applied.add("Selection on " + titles.getOrDefault(c.sourceTileId(), "a tile") + ": "
                        + String.join("; ", c.filters().stream().map(FilterText::describe).toList()));
            }
        }
        for (TileDrill d : r.drills() == null ? List.<TileDrill>of() : r.drills()) {
            if (d != null) {
                applied.add(drillText(d.field(), d.timeGrain() == null ? null : d.timeGrain().name()) + " on "
                        + titles.getOrDefault(d.tileId(), "a tile")
                        + (d.filters() == null || d.filters().isEmpty() ? "" : " ("
                        + String.join("; ", d.filters().stream().map(FilterText::describe).toList()) + ")"));
            }
        }
        return new Snapshot(Snapshot.Kind.DASHBOARD, id, detail.version().name(), detail.version().versionNo(),
                applied, tiles);
    }

    static String title(Tile tile, TileReport report) {
        if (tile.titleOverride() != null && !tile.titleOverride().isBlank()) {
            return tile.titleOverride().trim();
        }
        if (tile.type() == TileType.TEXT) {
            return "Text";
        }
        return report != null && report.name() != null ? report.name() : "Report " + tile.reportId();
    }

    private static String drillText(String field, String grain) {
        return "Drill: " + field + (grain == null ? "" : " by " + grain.toLowerCase(Locale.ROOT));
    }
}
