package com.easybi.share;

import com.easybi.common.ApiException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;

/** Shapes of the sharing API: one dashboard or report shared with people or by an organisation link. */
public final class ShareApi {

    private ShareApi() {
    }

    /** What can be shared (and embedded). */
    public enum ItemType {
        DASHBOARD, REPORT;

        /** From a path segment ("dashboards", "dashboard", "REPORT", ...), with a 400 for anything else. */
        public static ItemType parse(String value) {
            String v = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
            if (v.endsWith("S")) {
                v = v.substring(0, v.length() - 1);
            }
            try {
                return valueOf(v);
            } catch (IllegalArgumentException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Only dashboards and reports can be shared");
            }
        }

        /** "Dashboard" or "Report", for messages. */
        public String label() {
            return this == DASHBOARD ? "Dashboard" : "Report";
        }

        /** The column of the share tables that points at this kind of item. */
        String column() {
            return this == DASHBOARD ? "dashboard_id" : "report_id";
        }
    }

    /** VIEW runs the published version (as a workspace viewer); EDIT acts as a contributor on that one item. */
    public enum Level { VIEW, EDIT }

    public record ShareRequest(Level level) {
    }

    /** One person with access to the item through a share ({@code viaLink}: they opened the organisation link). */
    public record ShareEntry(long userId, String username, String displayName, Level level, boolean viaLink,
                             boolean workspaceMember, String sharedBy, OffsetDateTime sharedAt) {
    }

    /** The item's active organisation link, without its token (only shown once, when created). */
    public record LinkInfo(long id, String createdBy, OffsetDateTime createdAt, int usedBy) {
    }

    public record SharesView(ItemType itemType, long itemId, List<ShareEntry> people, LinkInfo link) {
    }

    /** A new link: {@code token} is returned this once and never stored. */
    public record CreatedLink(long id, String token, OffsetDateTime createdAt) {
    }

    public record RedeemRequest(String token) {
    }

    public record Redeemed(ItemType itemType, long itemId) {
    }

    /**
     * An item shared with the caller (directly or by a link they opened). {@code name} is that of the version they
     * get; {@code visualType} is set for reports.
     */
    public record SharedItem(ItemType itemType, long itemId, String name, String description, String visualType,
                             Level level, boolean viaLink, String sharedBy, OffsetDateTime sharedAt) {
    }
}
