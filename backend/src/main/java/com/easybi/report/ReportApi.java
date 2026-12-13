package com.easybi.report;

import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Filter;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/** Request and response shapes of the report API. */
public final class ReportApi {

    private ReportApi() {
    }

    /**
     * MATRIX is a pivot table: dimensions as rows (a hierarchy) and columns, measures as values, with subtotals and
     * grand totals computed by the server ({@link QueryDefinition.Totals}). GAUGE is one value on a dial (optional
     * target and maximum measures), FUNNEL stages by one dimension, TREEMAP nested boxes by one or two dimensions,
     * WATERFALL running changes by one dimension, HEATMAP a grid of two dimensions coloured by a measure, MAP
     * countries filled by value or points by latitude and longitude. All of them are drawn by the web app.
     */
    public enum VisualType {
        TABLE, BAR, COLUMN, LINE, AREA, PIE, DONUT, KPI, STACKED_BAR, SCATTER, COMBO, MATRIX,
        GAUGE, FUNNEL, TREEMAP, WATERFALL, HEATMAP, MAP
    }

    /**
     * How a report draws its query result. Only {@code type} is checked; {@code options} is free-form chart
     * configuration owned by the web app (title, showLegend, showLabels, stacked, colors, axis titles, number
     * format, ...), stored as given (a JSON object of at most 64 KB).
     */
    public record VisualSpec(VisualType type, Map<String, Object> options) {
    }

    /**
     * Create (with {@code workspaceId}) or save a new version of a report. The query's datasetId is taken from
     * {@code datasetId}; the dataset must be in the report's workspace.
     */
    public record ReportRequest(Long workspaceId, String name, String description, Long datasetId, VisualSpec visual,
                                QueryDefinition query, String note) {
    }

    public enum VersionChoice { LATEST, PUBLISHED }

    /**
     * Runs a saved report. {@code filters} are AND-ed onto the report's own (dashboard filters, user selections);
     * filters on fields the report's dataset lacks are skipped with a warning. Viewers always run the published
     * version; editors run the latest unless they ask for PUBLISHED.
     */
    public record RunRequest(List<Filter> filters, VersionChoice version, Drill drill) {
        public RunRequest(List<Filter> filters, VersionChoice version) {
            this(filters, version, null);
        }
    }

    /**
     * Drill down or up, on a date or on a dataset hierarchy (give one of the two):
     * <ul>
     *   <li>{@code timeGrain}: the report's dimension on {@code field}, which must already have a time grain, is
     *       grouped by {@code timeGrain} instead;</li>
     *   <li>{@code hierarchy} and {@code level}: the report's dimension on {@code field} (without a time grain), a
     *       level of the dataset's hierarchy {@code hierarchy}, is replaced by the level {@code level} of the same
     *       hierarchy (finer to drill down, coarser to drill up; the report's own level shows it as saved).</li>
     * </ul>
     * The period or values drilled into are sent as ordinary filters (for example {@code GTE} the first day and
     * {@code LT} the first day after it, or {@code EQ} the clicked category), so they get the usual checks and
     * security.
     */
    public record Drill(String field, QueryDefinition.TimeGrain timeGrain, String hierarchy, String level) {
        public Drill(String field, QueryDefinition.TimeGrain timeGrain) {
            this(field, timeGrain, null, null);
        }
    }

    /**
     * The rows behind a data point ("Show details"): the distinct combinations of every dataset field the caller may
     * see (hidden fields left out, masked ones shown masked), filtered by the report's own filters AND {@code filters}
     * (the point's values and the filters active where it was clicked; fields the dataset lacks are skipped).
     * {@code limit} defaults to and is capped at 500 rows.
     */
    public record DetailsRequest(List<Filter> filters, VersionChoice version, Integer limit) {
    }

    public record DuplicateRequest(String name) {
    }

    /**
     * A report the caller may open that a point of another report can drill through to: marked as a drill-through
     * target (see {@link DrillThroughOptions}) with {@code fields} that the source's dataset also has. The clicked
     * values of {@code fields} become its filters; with {@code keepAllFilters} the source's active filters go along.
     */
    public record DrillThroughTarget(long reportId, String name, String description, long datasetId,
                                     VisualType visualType, List<String> fields, boolean keepAllFilters) {
    }

    /** Publishes the given version, or the latest when {@code versionId} is null. */
    public record PublishRequest(Long versionId) {
    }

    public record VersionView(long id, int versionNo, String name, String description, long datasetId,
                              VisualSpec visual, QueryDefinition query, String note, String createdBy,
                              OffsetDateTime createdAt, boolean published) {
    }

    public record VersionSummary(long id, int versionNo, String name, String note, String createdBy,
                                 OffsetDateTime createdAt, boolean published, boolean latest) {
    }

    /** {@code version} is the version shown to the caller: the published one for viewers, else the latest. */
    public record ReportDetail(long id, long workspaceId, String myRole, VersionView version, int latestVersionNo,
                               Integer publishedVersionNo, String createdBy, OffsetDateTime createdAt,
                               String updatedBy, OffsetDateTime updatedAt, String publishedBy,
                               OffsetDateTime publishedAt, String key) {
    }

    public record ReportSummary(long id, long workspaceId, String workspaceName, String name, String description,
                                long datasetId, VisualType visualType, int latestVersionNo, Integer publishedVersionNo,
                                boolean unpublishedChanges, String createdBy, OffsetDateTime createdAt,
                                String updatedBy, OffsetDateTime updatedAt, OffsetDateTime publishedAt,
                                String key) {
    }
}
