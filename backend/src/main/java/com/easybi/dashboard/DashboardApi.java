package com.easybi.dashboard;

import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryResult;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportApi.VisualSpec;
import java.time.OffsetDateTime;
import java.util.List;

/** Request and response shapes of the dashboard API. */
public final class DashboardApi {

    private DashboardApi() {
    }

    public enum TileType { REPORT, TEXT }

    /**
     * A tile on the 12-column grid: {@code x} 0..11, {@code w} 1..12 with x + w at most 12, {@code y} from 0,
     * {@code h} 1..100 rows. REPORT tiles show {@code reportId} (a report of the same workspace), optionally under
     * {@code titleOverride}; TEXT tiles show {@code markdown}. {@code id} is chosen by the client, unique per
     * dashboard.
     */
    public record Tile(String id, TileType type, Long reportId, Integer x, Integer y, Integer w, Integer h,
                       String titleOverride, String markdown) {
    }

    public record Layout(List<Tile> tiles) {
        public Layout {
            tiles = tiles == null ? List.of() : List.copyOf(tiles);
        }
    }

    /**
     * A dashboard-level filter: applied to every report tile whose dataset has a field named {@code field}, and,
     * when {@code appliesTo} lists dataset ids, only to tiles on those datasets. A filter whose operator needs values
     * but has none is not applied (nothing selected).
     */
    public record DashboardFilter(String id, String label, String field, Operator operator, List<Object> values,
                                  List<Long> appliesTo) {
    }

    public record DashboardRequest(Long workspaceId, String name, String description, Layout layout,
                                   List<DashboardFilter> filters, String note) {
    }

    /**
     * Runs every report tile at once. {@code filters}, when given, replace the dashboard's saved filters (the
     * viewer's current selections). Viewers always get the published dashboard and published reports.
     */
    public record RunRequest(List<DashboardFilter> filters, VersionChoice version) {
    }

    public record VersionView(long id, int versionNo, String name, String description, Layout layout,
                              List<DashboardFilter> filters, String note, String createdBy, OffsetDateTime createdAt,
                              boolean published) {
    }

    public record VersionSummary(long id, int versionNo, String name, String note, String createdBy,
                                 OffsetDateTime createdAt, boolean published, boolean latest) {
    }

    /**
     * The report version a tile shows for the caller. When {@code available} is false the tile cannot be shown
     * (report deleted, not published, ...) and {@code unavailableReason} says why.
     */
    public record TileReport(long reportId, boolean available, String unavailableReason, String name,
                             String description, Long datasetId, Integer versionNo, VisualSpec visual,
                             QueryDefinition query) {
    }

    public record DashboardDetail(long id, long workspaceId, String myRole, VersionView version, int latestVersionNo,
                                  Integer publishedVersionNo, List<TileReport> reports, String createdBy,
                                  OffsetDateTime createdAt, String updatedBy, OffsetDateTime updatedAt,
                                  String publishedBy, OffsetDateTime publishedAt, String key) {
    }

    public record DashboardSummary(long id, long workspaceId, String workspaceName, String name, String description,
                                   int tileCount, int latestVersionNo, Integer publishedVersionNo,
                                   boolean unpublishedChanges, String createdBy, OffsetDateTime createdAt,
                                   String updatedBy, OffsetDateTime updatedAt, OffsetDateTime publishedAt,
                                   String key) {
    }

    /** One tile's data: {@code result}, or {@code errorStatus} and {@code error} when it could not run. */
    public record TileResult(String tileId, long reportId, QueryResult result, Integer errorStatus, String error) {
    }

    public record DashboardRun(long dashboardId, int versionNo, List<TileResult> tiles, long elapsedMillis,
                               OffsetDateTime executedAt) {
    }
}
