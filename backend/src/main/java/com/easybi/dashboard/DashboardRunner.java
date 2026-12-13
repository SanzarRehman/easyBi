package com.easybi.dashboard;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardApi.CrossFilter;
import com.easybi.dashboard.DashboardApi.DashboardFilter;
import com.easybi.dashboard.DashboardApi.TileDrill;
import com.easybi.dashboard.DashboardApi.DashboardRun;
import com.easybi.dashboard.DashboardApi.Page;
import com.easybi.dashboard.DashboardApi.RunRequest;
import com.easybi.dashboard.DashboardApi.Tile;
import com.easybi.dashboard.DashboardApi.TileResult;
import com.easybi.dashboard.DashboardApi.TileType;
import com.easybi.dashboard.DashboardService.Visible;
import com.easybi.dataset.FieldSuggester;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.report.ReportApi.Drill;
import com.easybi.report.ReportService;
import com.easybi.connection.SourceRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Runs every report tile of a dashboard in one request (no N+1 round trips from the browser), in parallel on
 * virtual threads but never more at once per data source than its pool has connections. A failing tile reports its own
 * error; the others still load. Access plans are made once per table for the whole dashboard.
 */
@Service
public class DashboardRunner {

    private static final Logger log = LoggerFactory.getLogger(DashboardRunner.class);
    /** At most this many selections (and drills) in one run... */
    static final int MAX_CROSS_FILTERS = 30;
    /** ...and this many conditions in each. */
    static final int MAX_CONDITIONS = 20;

    private final DashboardService dashboards;
    private final ReportService reports;
    private final SourceRegistry sources;
    private final AuditService audit;

    public DashboardRunner(DashboardService dashboards, ReportService reports, SourceRegistry sources,
                           AuditService audit) {
        this.dashboards = dashboards;
        this.reports = reports;
        this.sources = sources;
        this.audit = audit;
    }

    public DashboardRun run(AppUser user, long id, RunRequest request) {
        return execute(user, id, request, null, null);
    }

    /**
     * Runs the report tiles for an export, exactly as {@link #run} (filters, selections, drills, the caller's
     * security), but only the tile {@code tileId} when given, each tile returning up to {@code exportRows} rows.
     * Not audited as a run: the export is audited by its caller.
     */
    public DashboardRun runForExport(AppUser user, long id, RunRequest request, String tileId, int exportRows) {
        return execute(user, id, request, tileId, exportRows);
    }

    private DashboardRun execute(AppUser user, long id, RunRequest request, String onlyTile, Integer exportRows) {
        RunRequest r = request == null ? new RunRequest(null, null) : request;
        return run(user, dashboards.visible(user, id, r.version()), r, user.username(), onlyTile, exportRows);
    }

    /**
     * Runs a dashboard version the caller was already allowed to see, as {@code user} (whose row and column security
     * applies); {@code actor} is who the audit names (an embed token runs as its creator but is audited as itself).
     */
    public DashboardRun run(AppUser user, Visible dashboard, RunRequest request, String actor) {
        return run(user, dashboard, request, actor, null, null);
    }

    private DashboardRun run(AppUser user, Visible dashboard, RunRequest request, String actor, String onlyTile,
                             Integer exportRows) {
        RunRequest r = request == null ? new RunRequest(null, null) : request;
        long id = dashboard.dashboard().id();
        List<DashboardFilter> filters = r.filters() != null ? List.copyOf(r.filters()) : dashboard.version().filters();
        DashboardService.validateFilters(filters);
        List<CrossFilter> crossFilters = r.crossFilters() == null ? List.of() : List.copyOf(r.crossFilters());
        List<TileDrill> drillList = r.drills() == null ? List.of() : List.copyOf(r.drills());
        validateInteractions(crossFilters, drillList);
        Map<String, TileDrill> drills = new java.util.HashMap<>();
        drillList.forEach(d -> drills.put(d.tileId(), d));
        // A run shows one page (the first by default); an export without a page takes every page. Cross-filters stay
        // within a page: selections made on tiles of other pages do not apply.
        List<Page> runPages;
        if (exportRows != null && r.pageId() == null) {
            runPages = dashboard.version().layout().pages();
        } else {
            runPages = List.of(dashboard.version().layout().page(r.pageId()).orElseThrow(() -> new ApiException(
                    HttpStatus.BAD_REQUEST, "This dashboard has no page '" + r.pageId() + "'")));
        }
        List<Tile> tiles = new ArrayList<>();
        Map<String, java.util.Set<String>> pageMates = new java.util.HashMap<>();
        for (Page page : runPages) {
            java.util.Set<String> onPage = new java.util.HashSet<>();
            page.tiles().forEach(t -> onPage.add(t.id()));
            for (Tile t : page.tiles()) {
                if (t.type() == TileType.REPORT && (onlyTile == null || onlyTile.equals(t.id()))) {
                    tiles.add(t);
                    pageMates.put(t.id(), onPage);
                }
            }
        }
        if (onlyTile != null && tiles.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "This dashboard has no report tile '" + onlyTile + "'");
        }

        Instant start = Instant.now();
        PlanCache cache = new PlanCache(user);
        Map<String, Semaphore> permits = new java.util.concurrent.ConcurrentHashMap<>();
        List<TileResult> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<TileResult>> futures = new ArrayList<>();
            for (Tile tile : tiles) {
                List<CrossFilter> pageSelections = crossFilters.stream()
                        .filter(c -> pageMates.get(tile.id()).contains(c.sourceTileId())).toList();
                futures.add(executor.submit(() -> runTile(user, dashboard, tile, filters, pageSelections,
                        drills.get(tile.id()), cache, permits, exportRows)));
            }
            for (int i = 0; i < futures.size(); i++) {
                results.add(await(futures.get(i), tiles.get(i)));
            }
        }
        long millis = Duration.between(start, Instant.now()).toMillis();
        if (exportRows != null) {
            return new DashboardRun(id, dashboard.version().versionNo(), results, millis, OffsetDateTime.now());
        }
        audit.record(actor, "DASHBOARD_RUN", "DASHBOARD", id, Map.of("tiles", tiles.size(),
                "failedTiles", results.stream().filter(t -> t.error() != null).count(), "millis", millis,
                "version", dashboard.version().versionNo(), "page", runPages.getFirst().id()));
        return new DashboardRun(id, dashboard.version().versionNo(), results, millis, OffsetDateTime.now());
    }

    private TileResult runTile(AppUser user, Visible dashboard, Tile tile, List<DashboardFilter> filters,
                               List<CrossFilter> crossFilters, TileDrill drill, PlanCache cache,
                               Map<String, Semaphore> permits, Integer exportRows) {
        long dashboardId = dashboard.dashboard().id();
        try {
            ReportService.Visible report = reports.visibleOnDashboard(user, tile.reportId(),
                    dashboard.reportVersions(), dashboard.dashboard().workspaceId());
            List<Filter> applicable = applicable(filters, report.version().datasetId());
            applicable.addAll(fromOtherTiles(crossFilters, tile.id()));
            Drill reportDrill = null;
            if (drill != null) {
                reportDrill = new Drill(drill.field(), drill.timeGrain(), drill.hierarchy(), drill.level());
                applicable.addAll(drill.filters() == null ? List.of() : drill.filters());
            }
            String sourceKey = sources.keyOfDataset(report.version().datasetId());
            Semaphore limit = permits.computeIfAbsent(sourceKey,
                    k -> new Semaphore(sources.forKey(k).maxConcurrency()));
            limit.acquire();
            try {
                QueryResult result = reports.run(user, report, applicable, reportDrill, dashboardId, false,
                        cache, exportRows);
                return new TileResult(tile.id(), tile.reportId(), result, null, null);
            } finally {
                limit.release();
            }
        } catch (ApiException e) {
            String message = e.status() == HttpStatus.NOT_FOUND ? "This report is not available to you"
                    : e.getMessage();
            return new TileResult(tile.id(), tile.reportId(), null, e.status().value(), message);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new TileResult(tile.id(), tile.reportId(), null, 503, "The dashboard run was interrupted");
        }
    }

    /** Dashboard filters for one tile: those with a selection, limited to the tile's dataset when so configured. */
    static List<Filter> applicable(List<DashboardFilter> filters, long datasetId) {
        List<Filter> result = new ArrayList<>();
        for (DashboardFilter f : filters) {
            boolean forDataset = f.appliesTo() == null || f.appliesTo().isEmpty() || f.appliesTo().contains(datasetId);
            if (forDataset && DashboardService.active(f)) {
                result.add(new Filter(f.field(), f.operator(), f.values() == null ? List.of() : f.values()));
            }
        }
        return result;
    }

    /** The cross-filter conditions a tile gets: those of every selection made on another tile. */
    static List<Filter> fromOtherTiles(List<CrossFilter> crossFilters, String tileId) {
        List<Filter> result = new ArrayList<>();
        for (CrossFilter c : crossFilters) {
            if (!tileId.equals(c.sourceTileId())) {
                result.addAll(c.filters());
            }
        }
        return result;
    }

    static void validateInteractions(List<CrossFilter> crossFilters, List<TileDrill> drills) {
        if (crossFilters.size() > MAX_CROSS_FILTERS || drills.size() > MAX_CROSS_FILTERS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Too many selections or drills in one run");
        }
        for (CrossFilter c : crossFilters) {
            if (c == null || c.sourceTileId() == null || c.filters() == null || c.filters().isEmpty()
                    || c.filters().size() > MAX_CONDITIONS) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Every selection needs its source tile and 1 to "
                        + MAX_CONDITIONS + " conditions");
            }
            c.filters().forEach(DashboardRunner::checkCondition);
        }
        for (TileDrill d : drills) {
            if (d == null || d.tileId() == null || d.field() == null
                    || d.timeGrain() == null && (d.hierarchy() == null || d.level() == null)
                    || d.filters() != null && d.filters().size() > MAX_CONDITIONS) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Every drill needs a tile, a field and a time grain "
                        + "or a hierarchy level");
            }
            if (d.filters() != null) {
                d.filters().forEach(DashboardRunner::checkCondition);
            }
        }
    }

    private static void checkCondition(Filter f) {
        if (f == null || f.field() == null || !FieldSuggester.FIELD_NAME.matcher(f.field()).matches()
                || f.operator() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Every selection or drill condition needs a valid field "
                    + "name and an operator");
        }
    }

    private static TileResult await(Future<TileResult> future, Tile tile) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new TileResult(tile.id(), tile.reportId(), null, 503, "The dashboard run was interrupted");
        } catch (ExecutionException e) {
            log.error("Dashboard tile {} (report {}) failed", tile.id(), tile.reportId(), e.getCause());
            return new TileResult(tile.id(), tile.reportId(), null, 500, "This tile could not be loaded");
        }
    }
}
