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

    public enum VisualType { TABLE, BAR, COLUMN, LINE, AREA, PIE, DONUT, KPI, STACKED_BAR, SCATTER, COMBO }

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
    public record RunRequest(List<Filter> filters, VersionChoice version) {
    }

    public record DuplicateRequest(String name) {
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
