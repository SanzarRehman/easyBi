package com.easybi.report;

import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.Hierarchy;
import com.easybi.query.QueryDefinition;
import com.easybi.report.ReportApi.Drill;
import org.springframework.http.HttpStatus;

/**
 * A drill along a dataset hierarchy: the report's dimension on {@code drill.field()} (a level of the hierarchy, without
 * a time grain) is replaced by the level {@code drill.level()} of the same hierarchy. The target is any level of that
 * hierarchy, finer (drill down, possibly several levels at once when the client is already drilled) or coarser (drill
 * up); the values drilled into come as ordinary filters. Field access is checked by the query engine as for any
 * query, so a level hidden from the caller fails with the usual 403.
 */
final class HierarchyDrill {

    private HierarchyDrill() {
    }

    static QueryDefinition apply(Dataset dataset, QueryDefinition query, Drill drill) {
        Hierarchy hierarchy = dataset.hierarchy(drill.hierarchy()).orElseThrow(() -> bad("This report's dataset has "
                + "no hierarchy named '" + drill.hierarchy() + "'"));
        if (!hierarchy.levels().contains(drill.field())) {
            throw bad("Cannot drill on '" + drill.field() + "': it is not a level of hierarchy '" + hierarchy.name()
                    + "'");
        }
        if (!hierarchy.levels().contains(drill.level())) {
            throw bad("Cannot drill to '" + drill.level() + "': it is not a level of hierarchy '" + hierarchy.name()
                    + "'");
        }
        return query.withDimensionField(drill.field(), drill.level()).orElseThrow(() -> bad("Cannot drill on '"
                + drill.field() + "' to '" + drill.level() + "': the report must group by '" + drill.field()
                + "' without a time grain, and not already by '" + drill.level() + "'"));
    }

    private static ApiException bad(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, message);
    }
}
