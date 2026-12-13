package com.easybi.query;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Direction;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Modifier;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Sort;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryDefinition.TopN;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Drilling a query to another time grain keeps references to the date column consistent. */
class QueryDefinitionDrillTest {

    private static final QueryDefinition MONTHLY = new QueryDefinition(1L,
            List.of(new Dimension("order_date", TimeGrain.MONTH), new Dimension("status", null)),
            List.of(new Measure("total_amount", Aggregation.SUM, new Modifier(ModifierType.RUNNING_TOTAL,
                    "order_date__month", List.of("status"), null, null)), new Measure(null, Aggregation.COUNT)),
            List.of(), List.of(new Sort("order_date__month", Direction.DESC), new Sort("status", null)), 100,
            null, null, new TopN("total_amount", Aggregation.SUM, 3, null, List.of("order_date__month"), null));

    @Test
    void theGrainAndEveryReferenceToTheOldColumnFollow() {
        QueryDefinition daily = MONTHLY.withTimeGrain("order_date", TimeGrain.DAY).orElseThrow();
        assertThat(daily.dimensions()).containsExactly(new Dimension("order_date", TimeGrain.DAY),
                new Dimension("status", null));
        assertThat(daily.sort()).containsExactly(new Sort("order_date__day", Direction.DESC), new Sort("status", null));
        assertThat(daily.measures().getFirst().modifier().along()).isEqualTo("order_date__day");
        assertThat(daily.measures().getFirst().modifier().partitionBy()).containsExactly("status");
        assertThat(daily.measures().get(1).modifier()).isNull();
        assertThat(daily.topN().partitionBy()).containsExactly("order_date__day");
        assertThat(daily.limit()).isEqualTo(100);
    }

    @Test
    void onlyADateDimensionWithAGrainCanDrill() {
        assertThat(MONTHLY.withTimeGrain("status", TimeGrain.DAY)).isEmpty();
        assertThat(MONTHLY.withTimeGrain("missing", TimeGrain.DAY)).isEmpty();
        assertThat(MONTHLY.withTimeGrain(null, TimeGrain.DAY)).isEmpty();
        assertThat(MONTHLY.withTimeGrain("order_date", null)).isEmpty();
        QueryDefinition plain = new QueryDefinition(1L, List.of(new Dimension("order_date", null)), List.of(),
                List.of(), List.of(), null);
        assertThat(plain.withTimeGrain("order_date", TimeGrain.DAY)).isEmpty();
        QueryDefinition noTop = new QueryDefinition(1L, List.of(new Dimension("order_date", TimeGrain.YEAR)),
                List.of(), List.of(), List.of(), null);
        assertThat(noTop.withTimeGrain("order_date", TimeGrain.QUARTER).orElseThrow().topN()).isNull();
    }
}
