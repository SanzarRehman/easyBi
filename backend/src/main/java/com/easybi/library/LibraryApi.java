package com.easybi.library;

import com.easybi.common.ApiException;
import java.time.OffsetDateTime;
import java.util.Locale;
import org.springframework.http.HttpStatus;

/** Shapes of the Library (favorites, recents, shared and all items the caller may read). */
public final class LibraryApi {

    private LibraryApi() {
    }

    public enum ItemType {
        DASHBOARD, REPORT, DATASET, CONVERSATION, SPACE;

        /** Case-insensitive, with a 400 naming the allowed values. */
        public static ItemType parse(String value) {
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown item type; use DASHBOARD, REPORT, DATASET, "
                        + "CONVERSATION or SPACE");
            }
        }

        /** "Dashboard", "Report", ... for messages. */
        public String label() {
            return name().charAt(0) + name().substring(1).toLowerCase(Locale.ROOT);
        }
    }

    public enum Tab {
        RECENT, FAVORITES, SHARED, ALL;

        public static Tab parse(String value) {
            if (value == null || value.isBlank()) {
                return ALL;
            }
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown tab; use recent, favorites, shared or all");
            }
        }
    }

    /**
     * One item of the Library. {@code status} is DRAFT or PUBLISHED for dashboards, reports and datasets (null for
     * conversations and spaces); {@code published} says whether a published version exists. {@code visualType} is
     * set for reports only. {@code lastViewedAt} is the caller's last view (dashboards, reports, datasets).
     */
    public record LibraryItem(ItemType type, long id, String name, String description, Long workspaceId,
                              String workspaceName, String status, Boolean published, String visualType,
                              OffsetDateTime updatedAt, String updatedBy, boolean favorite,
                              OffsetDateTime lastViewedAt) {
    }
}
