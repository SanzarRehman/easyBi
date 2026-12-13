package com.easybi.embed;

import com.easybi.dashboard.DashboardApi.DashboardFilter;
import com.easybi.dashboard.DashboardApi.Layout;
import com.easybi.dashboard.DashboardApi.TileReport;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.report.ReportApi.Drill;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.share.ShareApi.ItemType;
import java.time.OffsetDateTime;
import java.util.List;

/** Shapes of the embed API: public token management and what an anonymous embed may read. */
public final class EmbedApi {

    private EmbedApi() {
    }

    /** What the Share dialog needs to offer embedding. */
    public record EmbedConfig(boolean publicEnabled, List<String> allowedOrigins, int defaultExpiryDays,
                              int maxExpiryDays) {
    }

    /** A new public token for one published dashboard or report. */
    public record CreateTokenRequest(ItemType itemType, Long itemId, String label, Integer expiresInDays,
                                     List<String> allowedOrigins) {
    }

    public enum TokenStatus { ACTIVE, EXPIRED, REVOKED }

    /** A public token, never with its secret. */
    public record TokenView(long id, ItemType itemType, long itemId, String itemName, String label,
                            List<String> allowedOrigins, String createdBy, OffsetDateTime createdAt,
                            OffsetDateTime expiresAt, OffsetDateTime revokedAt, String revokedBy, long useCount,
                            OffsetDateTime lastUsedAt, TokenStatus status) {
    }

    /** The answer to a create: {@code token} is shown this once and never stored. */
    public record CreatedToken(TokenView view, String token) {
    }

    /** A field an embed may filter on, as the token's creator sees it (hidden fields are left out). */
    public record EmbedField(long datasetId, String name, String label, DataKind dataType, boolean masked) {
    }

    /**
     * A dataset hierarchy an embed may drill along, as the token's creator sees it: cut before the first level hidden
     * from them, and left out when fewer than two levels remain.
     */
    public record EmbedHierarchy(long datasetId, String name, List<String> levels) {
    }

    /** A published dashboard for an anonymous embed: no people, versions or workspace details. */
    public record EmbedDashboard(long id, String name, String description, Layout layout,
                                 List<DashboardFilter> filters, List<TileReport> reports, List<EmbedField> fields,
                                 List<EmbedHierarchy> hierarchies) {
    }

    /** A published report for an anonymous embed. */
    public record EmbedReport(long id, String name, String description, long datasetId, VisualSpec visual,
                              QueryDefinition query, List<EmbedField> fields, List<EmbedHierarchy> hierarchies) {
    }

    public record ReportRunRequest(List<Filter> filters, Drill drill) {
    }
}
