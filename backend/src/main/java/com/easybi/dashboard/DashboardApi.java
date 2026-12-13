package com.easybi.dashboard;

import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryResult;
import com.easybi.report.ReportApi.VersionChoice;
import com.easybi.report.ReportApi.VisualSpec;
import java.time.OffsetDateTime;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Optional;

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

    /** One page (tab) of a dashboard: an id chosen by the client (unique per dashboard), a name and its tiles. */
    public record Page(String id, String name, List<Tile> tiles) {
        public Page {
            tiles = tiles == null ? List.of() : List.copyOf(tiles);
        }
    }

    /**
     * The pages of a dashboard, each with its own tiles. Layouts saved before pages existed ({@code {"tiles": [...]}})
     * are read as one page, {@value #FIRST_PAGE_NAME}; when {@code pages} is given, {@code tiles} is ignored.
     */
    public record Layout(List<Page> pages) {
        public static final String FIRST_PAGE_ID = "page-1";
        public static final String FIRST_PAGE_NAME = "Page 1";

        public Layout {
            pages = pages == null ? List.of() : List.copyOf(pages);
        }

        @JsonCreator
        public static Layout fromJson(@JsonProperty("pages") List<Page> pages,
                                      @JsonProperty("tiles") List<Tile> tiles) {
            return pages != null || tiles == null ? new Layout(pages) : ofTiles(tiles);
        }

        /** A layout of one page holding {@code tiles}. */
        public static Layout ofTiles(List<Tile> tiles) {
            return new Layout(List.of(new Page(FIRST_PAGE_ID, FIRST_PAGE_NAME, tiles)));
        }

        /** Every tile, page after page. */
        @JsonIgnore
        public List<Tile> tiles() {
            return pages.stream().flatMap(p -> p.tiles().stream()).toList();
        }

        /** The page with this id; the first page when {@code id} is null. Empty when there is no such page. */
        public Optional<Page> page(String id) {
            if (id == null) {
                return pages.stream().findFirst();
            }
            return pages.stream().filter(p -> id.equals(p.id())).findFirst();
        }

        /** The same layout with the tiles of one page replaced. */
        public Layout withPageTiles(String pageId, List<Tile> tiles) {
            return new Layout(pages.stream()
                    .map(p -> p.id().equals(pageId) ? new Page(p.id(), p.name(), tiles) : p).toList());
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
     * Runs every report tile of one page at once: {@code pageId}, or the first page when it is null. {@code filters},
     * when given, replace the dashboard's saved filters (the viewer's current selections) and apply on every page;
     * cross-filters only come from tiles of the page run. Viewers always get the published dashboard and reports.
     */
    public record RunRequest(List<DashboardFilter> filters, VersionChoice version, List<CrossFilter> crossFilters,
                             List<TileDrill> drills, String pageId) {
        public RunRequest(List<DashboardFilter> filters, VersionChoice version, List<CrossFilter> crossFilters,
                          List<TileDrill> drills) {
            this(filters, version, crossFilters, drills, null);
        }

        public RunRequest(List<DashboardFilter> filters, VersionChoice version) {
            this(filters, version, null, null, null);
        }
    }

    /**
     * A selection made by clicking data points on one tile (cross-filtering, not saved): its {@code filters} are
     * AND-ed onto every other report tile, each filter only where the tile's dataset has a field of that name (the
     * same rule as dashboard filters). The source tile itself is not filtered by it.
     */
    public record CrossFilter(String sourceTileId, List<QueryDefinition.Filter> filters) {
    }

    /**
     * A drill on one tile, as {@link com.easybi.report.ReportApi.Drill}: its date dimension on {@code field} grouped
     * by {@code timeGrain}, or its dimension on {@code field} replaced by the level {@code level} of the dataset
     * hierarchy {@code hierarchy}; {@code filters} (the period or values drilled into) are AND-ed onto that tile only.
     */
    public record TileDrill(String tileId, String field, QueryDefinition.TimeGrain timeGrain,
                            List<QueryDefinition.Filter> filters, String hierarchy, String level) {
        public TileDrill(String tileId, String field, QueryDefinition.TimeGrain timeGrain,
                         List<QueryDefinition.Filter> filters) {
            this(tileId, field, timeGrain, filters, null, null);
        }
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
