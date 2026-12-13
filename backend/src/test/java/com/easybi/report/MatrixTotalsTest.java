package com.easybi.report;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Totals;
import com.easybi.query.Subtotals;
import com.easybi.report.ReportApi.VisualSpec;
import com.easybi.report.ReportApi.VisualType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** A matrix saved without totals gets the default subtotals; anything else runs as saved. */
class MatrixTotalsTest {

    private static final QueryDefinition QUERY = new QueryDefinition(1L, List.of(new Dimension("region", null),
            new Dimension("segment", null)), List.of(new Measure("units", Aggregation.AVG)), List.of(), List.of(),
            null);

    @Test
    void onlyAMatrixWithoutTotalsGetsTheDefaults() {
        VisualSpec matrix = new VisualSpec(VisualType.MATRIX, Map.of());
        assertThat(ReportService.withMatrixTotals(matrix, QUERY).totals()).isEqualTo(Subtotals.matrixDefaults(QUERY));
        QueryDefinition explicit = QUERY.withTotals(new Totals(List.of(List.of())));
        assertThat(ReportService.withMatrixTotals(matrix, explicit)).isSameAs(explicit);
        assertThat(ReportService.withMatrixTotals(new VisualSpec(VisualType.TABLE, null), QUERY)).isSameAs(QUERY);
        assertThat(ReportService.withMatrixTotals(null, QUERY)).isSameAs(QUERY);
    }
}
