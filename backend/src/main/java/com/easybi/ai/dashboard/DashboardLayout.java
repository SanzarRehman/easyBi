package com.easybi.ai.dashboard;

import com.easybi.ai.dashboard.DashboardAiApi.ChartSize;
import com.easybi.dashboard.DashboardApi.Tile;
import com.easybi.dashboard.DashboardApi.TileType;
import com.easybi.report.ReportApi.VisualType;
import java.util.ArrayList;
import java.util.List;

/**
 * Lays out built charts on the 12-column dashboard grid:
 * <ol>
 *   <li>KPI tiles first, up to four in a row, sharing the row equally (12, 6, 4 or 3 columns wide), 3 rows high;</li>
 *   <li>then the charts in two columns (6 wide, 6 high), in plan order; a LARGE chart takes a full row (7 high),
 *       and a chart left alone in its row is widened to the full row;</li>
 *   <li>tables last, each a full row, 8 high.</li>
 * </ol>
 */
final class DashboardLayout {

    static final int COLUMNS = 12;
    static final int KPI_PER_ROW = 4;
    static final int KPI_H = 3;
    static final int HALF_H = 6;
    static final int FULL_H = 7;
    static final int TABLE_H = 8;

    private DashboardLayout() {
    }

    /** A saved chart to place: its report, the visual it was saved with and the planned size. */
    record Placed(int ordinal, long reportId, VisualType visual, ChartSize size) {
    }

    static List<Tile> layout(List<Placed> charts) {
        List<Placed> kpis = charts.stream().filter(c -> c.visual() == VisualType.KPI).toList();
        List<Placed> tables = charts.stream().filter(c -> wide(c.visual())).toList();
        List<Placed> others = charts.stream()
                .filter(c -> c.visual() != VisualType.KPI && !wide(c.visual())).toList();
        List<Tile> tiles = new ArrayList<>();
        int y = 0;
        for (int start = 0; start < kpis.size(); start += KPI_PER_ROW) {
            List<Placed> row = kpis.subList(start, Math.min(kpis.size(), start + KPI_PER_ROW));
            int w = COLUMNS / row.size();
            for (int i = 0; i < row.size(); i++) {
                tiles.add(tile(row.get(i), i * w, y, w, KPI_H));
            }
            y += KPI_H;
        }
        Placed pending = null;
        for (Placed c : others) {
            if (c.size() == ChartSize.LARGE) {
                if (pending != null) {
                    tiles.add(tile(pending, 0, y, COLUMNS, HALF_H));
                    y += HALF_H;
                    pending = null;
                }
                tiles.add(tile(c, 0, y, COLUMNS, FULL_H));
                y += FULL_H;
            } else if (pending == null) {
                pending = c;
            } else {
                tiles.add(tile(pending, 0, y, COLUMNS / 2, HALF_H));
                tiles.add(tile(c, COLUMNS / 2, y, COLUMNS / 2, HALF_H));
                y += HALF_H;
                pending = null;
            }
        }
        if (pending != null) {
            tiles.add(tile(pending, 0, y, COLUMNS, HALF_H));
            y += HALF_H;
        }
        for (Placed t : tables) {
            tiles.add(tile(t, 0, y, COLUMNS, TABLE_H));
            y += TABLE_H;
        }
        return tiles;
    }

    /** One more chart below the existing tiles (a retried chart), full width; KPIs and charts half width. */
    static Tile append(List<Tile> existing, Placed chart) {
        return append(existing, existing, chart);
    }

    /** As {@link #append(List, Placed)}, below {@code page}'s tiles, with an id no tile of {@code all} uses. */
    static Tile append(List<Tile> page, List<Tile> all, Placed chart) {
        int bottom = page.stream().mapToInt(t -> t.y() + t.h()).max().orElse(0);
        java.util.Set<String> ids = new java.util.HashSet<>();
        all.forEach(t -> ids.add(t.id()));
        String id = "ai-" + chart.ordinal();
        for (int n = 2; ids.contains(id); n++) {
            id = "ai-" + chart.ordinal() + "-" + n;
        }
        return place(chart, id, bottom);
    }

    private static Tile place(Placed chart, String id, int y) {
        return switch (chart.visual()) {
            case KPI -> new Tile(id, TileType.REPORT, chart.reportId(), 0, y, COLUMNS / KPI_PER_ROW, KPI_H, null,
                    null);
            case TABLE, MATRIX -> new Tile(id, TileType.REPORT, chart.reportId(), 0, y, COLUMNS, TABLE_H, null,
                    null);
            default -> chart.size() == ChartSize.LARGE
                    ? new Tile(id, TileType.REPORT, chart.reportId(), 0, y, COLUMNS, FULL_H, null, null)
                    : new Tile(id, TileType.REPORT, chart.reportId(), 0, y, COLUMNS / 2, HALF_H, null, null);
        };
    }

    /** Tables and matrices take the full width, below the charts. */
    private static boolean wide(VisualType visual) {
        return visual == VisualType.TABLE || visual == VisualType.MATRIX;
    }

    private static Tile tile(Placed c, int x, int y, int w, int h) {
        return new Tile("ai-" + c.ordinal(), TileType.REPORT, c.reportId(), x, y, w, h, null, null);
    }
}
