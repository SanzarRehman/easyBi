package com.easybi.dashboard;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.dashboard.DashboardApi.DashboardFilter;
import com.easybi.dashboard.DashboardApi.DashboardRun;
import com.easybi.dashboard.DashboardApi.RunRequest;
import com.easybi.dashboard.DashboardApi.Tile;
import com.easybi.dashboard.DashboardApi.TileResult;
import com.easybi.dashboard.DashboardApi.TileType;
import com.easybi.dashboard.DashboardService.Visible;
import com.easybi.identity.AppUser;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryResult;
import com.easybi.query.QueryService.PlanCache;
import com.easybi.report.ReportApi.VersionChoice;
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
        RunRequest r = request == null ? new RunRequest(null, null) : request;
        Visible dashboard = dashboards.visible(user, id, r.version());
        List<DashboardFilter> filters = r.filters() != null ? List.copyOf(r.filters()) : dashboard.version().filters();
        DashboardService.validateFilters(filters);
        List<Tile> tiles = dashboard.version().layout().tiles().stream()
                .filter(t -> t.type() == TileType.REPORT).toList();

        Instant start = Instant.now();
        PlanCache cache = new PlanCache(user);
        Map<String, Semaphore> permits = new java.util.concurrent.ConcurrentHashMap<>();
        List<TileResult> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<TileResult>> futures = new ArrayList<>();
            for (Tile tile : tiles) {
                futures.add(executor.submit(() -> runTile(user, id, tile, filters, dashboard.reportVersions(),
                        cache, permits)));
            }
            for (int i = 0; i < futures.size(); i++) {
                results.add(await(futures.get(i), tiles.get(i)));
            }
        }
        long millis = Duration.between(start, Instant.now()).toMillis();
        audit.record(user.username(), "DASHBOARD_RUN", "DASHBOARD", id, Map.of("tiles", tiles.size(),
                "failedTiles", results.stream().filter(t -> t.error() != null).count(), "millis", millis,
                "version", dashboard.version().versionNo()));
        return new DashboardRun(id, dashboard.version().versionNo(), results, millis, OffsetDateTime.now());
    }

    private TileResult runTile(AppUser user, long dashboardId, Tile tile, List<DashboardFilter> filters,
                               VersionChoice choice, PlanCache cache, Map<String, Semaphore> permits) {
        try {
            ReportService.Visible report = reports.visible(user, tile.reportId(), choice);
            List<Filter> applicable = applicable(filters, report.version().datasetId());
            String sourceKey = sources.keyOfDataset(report.version().datasetId());
            Semaphore limit = permits.computeIfAbsent(sourceKey,
                    k -> new Semaphore(sources.forKey(k).maxConcurrency()));
            limit.acquire();
            try {
                QueryResult result = reports.run(user, report, applicable, dashboardId, false, cache);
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
