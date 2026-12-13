package com.easybi.ai.dashboard;

import com.easybi.query.QueryDefinition;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.report.ReportApi.VisualType;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The visual a built chart is saved with. The same rules as the web app's chart wells: a visual is used only when
 * the query's dimensions and measures fit it (a KPI is one measure and no dimension, a pie one of each, and so on);
 * otherwise the answer's own visual, else a table, which shows any query. The options are the web app's version 1
 * shape with the title on; the wells are left out, so the web app derives them from the query.
 */
final class ChartVisuals {

    private ChartVisuals() {
    }

    /** The planned visual when the query fits it, else the answer's, else TABLE. */
    static VisualType choose(VisualType planned, VisualType answered, QueryDefinition query) {
        if (planned != null && fits(planned, query)) {
            return planned;
        }
        if (answered != null && fits(answered, query)) {
            return answered;
        }
        return VisualType.TABLE;
    }

    static VisualSpec spec(VisualType type) {
        Map<String, Object> title = new LinkedHashMap<>();
        title.put("show", true);
        title.put("text", null);
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("v", 1);
        options.put("title", title);
        return new VisualSpec(type, options);
    }

    static boolean fits(VisualType type, QueryDefinition query) {
        Set<String> dims = new HashSet<>();
        query.dimensions().forEach(d -> dims.add(d.field() + "|" + d.timeGrain()));
        Set<String> measures = new HashSet<>();
        query.measures().forEach(m -> measures.add(m.field() + "|" + m.aggregation() + "|" + m.modifier()));
        int d = dims.size();
        int m = measures.size();
        return switch (type) {
            case TABLE -> d + m >= 1 && d <= 20 && m <= 20;
            case MATRIX -> d >= 1 && d <= 6 && m >= 1 && m <= 10;
            case KPI -> d == 0 && m == 1;
            case PIE, DONUT -> d == 1 && m == 1;
            case SCATTER -> d >= 1 && d <= 2 && m == 2;
            case COMBO -> d == 1 && m >= 1 && m <= 5;
            case BAR, COLUMN, STACKED_BAR, LINE, AREA -> d >= 1 && d <= 2 && m >= 1 && m <= 10;
            case GAUGE -> d == 0 && m >= 1 && m <= 3;
            case FUNNEL, WATERFALL -> d == 1 && m == 1;
            case TREEMAP -> d >= 1 && d <= 2 && m == 1;
            case HEATMAP -> d == 2 && m == 1;
            case MAP -> d >= 1 && d <= 3 && m == 1;
        };
    }
}
