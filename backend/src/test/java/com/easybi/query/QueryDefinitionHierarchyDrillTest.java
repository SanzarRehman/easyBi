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
import com.easybi.query.QueryDefinition.Totals;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Drilling a query along a hierarchy swaps one dimension and keeps every reference to it consistent. */
class QueryDefinitionHierarchyDrillTest {

    private static final QueryDefinition BY_CATEGORY = new QueryDefinition(1L,
            List.of(new Dimension("category", null), new Dimension("order_date", TimeGrain.YEAR)),
            List.of(new Measure("amount", Aggregation.SUM, new Modifier(ModifierType.PERCENT_OF_TOTAL, null,
                    List.of("category"), null, null)), new Measure(null, Aggregation.COUNT)),
            List.of(), List.of(new Sort("category", Direction.DESC)), 100, null, null,
            new TopN("amount", Aggregation.SUM, 3, null, List.of("category"), null),
            new Totals(List.of(List.of("category"), List.of())));

    @Test
    void theDimensionAndEveryReferenceToItFollow() {
        QueryDefinition bySub = BY_CATEGORY.withDimensionField("category", "subcategory").orElseThrow();
        assertThat(bySub.dimensions()).containsExactly(new Dimension("subcategory", null),
                new Dimension("order_date", TimeGrain.YEAR));
        assertThat(bySub.sort()).containsExactly(new Sort("subcategory", Direction.DESC));
        assertThat(bySub.measures().getFirst().modifier().partitionBy()).containsExactly("subcategory");
        assertThat(bySub.measures().get(1).modifier()).isNull();
        assertThat(bySub.topN().partitionBy()).containsExactly("subcategory");
        assertThat(bySub.totals().groupings()).containsExactly(List.of("subcategory"), List.of());
        assertThat(bySub.limit()).isEqualTo(100);
    }

    @Test
    void theSameLevelIsTheQueryAsSaved() {
        assertThat(BY_CATEGORY.withDimensionField("category", "category")).contains(BY_CATEGORY);
    }

    @Test
    void onlyAPlainDimensionCanBeSwappedAndNotOntoAnotherDimension() {
        assertThat(BY_CATEGORY.withDimensionField("order_date", "x")).as("a date with a grain").isEmpty();
        assertThat(BY_CATEGORY.withDimensionField("product", "x")).as("not a dimension").isEmpty();
        assertThat(BY_CATEGORY.withDimensionField("category", "order_date")).as("already grouped").isEmpty();
        assertThat(BY_CATEGORY.withDimensionField(null, "x")).isEmpty();
        assertThat(BY_CATEGORY.withDimensionField("category", null)).isEmpty();
    }

    @Test
    void aQueryWithoutTopNOrTotalsStaysWithout() {
        QueryDefinition plain = new QueryDefinition(1L, List.of(new Dimension("category", null)),
                List.of(new Measure("amount", Aggregation.SUM)), List.of(), List.of(), null);
        QueryDefinition drilled = plain.withDimensionField("category", "product").orElseThrow();
        assertThat(drilled.topN()).isNull();
        assertThat(drilled.totals()).isNull();
        assertThat(drilled.dimensions()).containsExactly(new Dimension("product", null));
    }
}
