package com.easybi.export;

import com.easybi.query.QueryResult;
import com.easybi.report.ReportApi.VisualSpec;
import java.util.List;

/**
 * A report or dashboard as one user sees it right now, with their security applied: what exports and emails are
 * made from.
 *
 * @param kind    REPORT or DASHBOARD
 * @param filters the filters, selections and drills applied, as text
 */
public record Snapshot(Kind kind, long id, String name, int versionNo, List<String> filters, List<Tile> tiles) {

    public enum Kind { REPORT, DASHBOARD }

    public Snapshot {
        filters = List.copyOf(filters);
        tiles = List.copyOf(tiles);
    }

    /**
     * One visual: a report's result ({@code result}, or {@code error} when it could not run for this user), or a
     * dashboard text tile ({@code markdown}).
     */
    public record Tile(String id, String title, VisualSpec visual, QueryResult result, String error,
                       String markdown) {

        public boolean text() {
            return markdown != null;
        }
    }
}
