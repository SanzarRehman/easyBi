package com.easybi.export;

import com.easybi.dashboard.DashboardApi.CrossFilter;
import com.easybi.dashboard.DashboardApi.DashboardFilter;
import com.easybi.dashboard.DashboardApi.TileDrill;
import com.easybi.report.ReportApi.VersionChoice;
import java.util.List;

/** Request shapes of the export API. */
public final class ExportApi {

    private ExportApi() {
    }

    /**
     * Exports a dashboard as the viewer sees it: the same fields as a dashboard run ({@code filters} replace the
     * saved ones when given, plus selections and drills), and optionally only one tile ({@code tileId}).
     */
    public record DashboardExportRequest(List<DashboardFilter> filters, VersionChoice version,
                                         List<CrossFilter> crossFilters, List<TileDrill> drills, String tileId) {
    }
}
