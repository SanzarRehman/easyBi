package com.easybi.report;

import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.Hierarchy;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.report.ReportApi.Drill;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The drill a report run accepts: a date grain or another level of one of its dataset's hierarchies. */
class HierarchyDrillTest {

    private static final Dataset DATASET = new Dataset(1, 1, "Sales", null, Status.PUBLISHED, 1, List.of(),
            List.of(), "a", null, "a", null, null, null, List.of(),
            List.of(new Hierarchy("Products", List.of("category", "subcategory", "product")),
                    new Hierarchy("Geo", List.of("country", "city"))));
    private static final QueryDefinition QUERY = new QueryDefinition(1L,
            List.of(new Dimension("category", null), new Dimension("order_date", TimeGrain.MONTH)),
            List.of(new Measure("amount", Aggregation.SUM)), List.of(), List.of(), null);

    private static QueryDefinition drill(String field, TimeGrain grain, String hierarchy, String level) {
        return ReportService.drilled(DATASET, QUERY, new Drill(field, grain, hierarchy, level));
    }

    @Test
    void aHierarchyDrillSwapsTheDimensionForAnyLevel() {
        assertThat(drill("category", null, "Products", "product").dimensions().getFirst())
                .isEqualTo(new Dimension("product", null));
        assertThat(drill("category", null, "Products", "category")).isEqualTo(QUERY);
        assertThat(ReportService.drilled(DATASET, QUERY, null)).isEqualTo(QUERY);
        assertThat(drill("order_date", TimeGrain.DAY, null, null).dimensions().get(1))
                .isEqualTo(new Dimension("order_date", TimeGrain.DAY));
    }

    @Test
    void aDrillThatDoesNotFitIsRefused() {
        assertThatThrownBy(() -> drill("category", TimeGrain.DAY, "Products", "product"))
                .isInstanceOf(ApiException.class).hasMessageContaining("needs a field and a time grain");
        assertThatThrownBy(() -> drill("category", null, "Products", null)).hasMessageContaining("needs a field");
        assertThatThrownBy(() -> drill("category", null, null, "product")).hasMessageContaining("needs a field");
        assertThatThrownBy(() -> drill(null, null, "Products", "product")).hasMessageContaining("needs a field");
        assertThatThrownBy(() -> drill("category", null, "Nope", "product"))
                .hasMessageContaining("no hierarchy named 'Nope'");
        assertThatThrownBy(() -> drill("category", null, "Geo", "city"))
                .hasMessageContaining("not a level of hierarchy 'Geo'");
        assertThatThrownBy(() -> drill("category", null, "Products", "city"))
                .hasMessageContaining("Cannot drill to 'city'");
        assertThatThrownBy(() -> drill("subcategory", null, "Products", "product"))
                .hasMessageContaining("must group by 'subcategory'");
        assertThatThrownBy(() -> drill("category", TimeGrain.DAY, null, null))
                .hasMessageContaining("not a date dimension");
    }
}
