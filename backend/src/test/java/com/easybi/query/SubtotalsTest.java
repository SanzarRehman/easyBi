package com.easybi.query;

import com.easybi.common.ApiErrorsException;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.HavingFilter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Modifier;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.Sort;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryDefinition.TopN;
import com.easybi.query.QueryDefinition.Totals;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Planning the queries behind subtotals and grand totals: groupings, modifiers at coarser levels, layout. */
class SubtotalsTest {

    private static final Dimension REGION = new Dimension("region", null);
    private static final Dimension PRODUCT = new Dimension("product", null);
    private static final Dimension MONTH = new Dimension("day", TimeGrain.MONTH);
    private static final Filter FILTER = new Filter("status", Operator.EQ, List.of("OPEN"));

    private static ResultColumn dim(String name, String field, DataKind kind, TimeGrain grain) {
        return new ResultColumn(name, name, FieldRole.DIMENSION, kind, FieldFormat.NUMBER, false, field, null, grain);
    }

    private static ResultColumn measure(String name) {
        return new ResultColumn(name, name, FieldRole.MEASURE, DataKind.NUMBER, FieldFormat.NUMBER, false, "units",
                Aggregation.SUM, null);
    }

    private static final List<ResultColumn> DIMS = List.of(dim("region", "region", DataKind.TEXT, null),
            dim("product", "product", DataKind.TEXT, null), dim("day__month", "day", DataKind.DATE, TimeGrain.MONTH));

    private static List<ResultColumn> columns(int measures) {
        List<ResultColumn> all = new ArrayList<>(DIMS);
        for (int i = 0; i < measures; i++) {
            all.add(measure("m" + i));
        }
        return all;
    }

    private static QueryDefinition query(List<Measure> measures, List<List<String>> groupings) {
        return new QueryDefinition(7L, List.of(REGION, PRODUCT, MONTH), measures, List.of(FILTER),
                List.of(new Sort("region", null)), 200, null, null, null, new Totals(groupings));
    }

    private static Measure units(Aggregation agg) {
        return new Measure("units", agg);
    }

    private static Measure modified(ModifierType type, String along, List<String> partition) {
        return new Measure("units", Aggregation.SUM, new Modifier(type, along, partition, null, null));
    }

    @Test
    void noTotalsMeansNoPlans() {
        QueryDefinition q = new QueryDefinition(7L, List.of(REGION), List.of(units(Aggregation.AVG)), List.of(),
                List.of(), null);
        assertThat(Subtotals.plan(q, columns(1).subList(2, 4))).isEmpty();
        assertThat(Subtotals.plan(q.withTotals(new Totals(null)), columns(1))).isEmpty();
    }

    @Test
    void eachGroupingIsTheQueryWithOnlyItsDimensionsAndTheSameFilters() {
        QueryDefinition q = query(List.of(units(Aggregation.AVG), units(Aggregation.COUNT_DISTINCT)),
                List.of(List.of("region"), List.of(), List.of("day", "region")));
        List<Subtotals.Plan> plans = Subtotals.plan(q, columns(2));
        assertThat(plans).hasSize(3);

        Subtotals.Plan byRegion = plans.getFirst();
        assertThat(byRegion.groupedBy()).containsExactly("region");
        assertThat(byRegion.query().dimensions()).containsExactly(REGION);
        assertThat(byRegion.query().measures()).isEqualTo(q.measures());
        assertThat(byRegion.query().filters()).containsExactly(FILTER);
        assertThat(byRegion.query().sort()).isEmpty();
        assertThat(byRegion.query().totals()).isNull();
        assertThat(byRegion.query().limit()).isEqualTo(200);
        assertThat(byRegion.query().datasetId()).isEqualTo(7L);
        assertThat(byRegion.columnMap()).containsExactly(0, -1, -1, 1, 2);

        Subtotals.Plan grand = plans.get(1);
        assertThat(grand.groupedBy()).isEmpty();
        assertThat(grand.query().dimensions()).isEmpty();
        assertThat(grand.columnMap()).containsExactly(-1, -1, -1, 0, 1);

        Subtotals.Plan monthRegion = plans.get(2);
        assertThat(monthRegion.groupedBy()).as("in the query's order, by field name too")
                .containsExactly("region", "day__month");
        assertThat(monthRegion.query().dimensions()).containsExactly(REGION, MONTH);
        assertThat(monthRegion.columnMap()).containsExactly(0, -1, 1, 2, 3);
        assertThat(Subtotals.layout(Arrays.asList("North", "2024-01-01", 4.5, 3L), monthRegion.columnMap()))
                .containsExactly("North", null, "2024-01-01", 4.5, 3L);
    }

    @Test
    void duplicateGroupingsRunOnceAndTheFullGroupingIsTheRowsThemselves() {
        QueryDefinition q = query(List.of(units(Aggregation.AVG)), List.of(List.of("region"),
                List.of("region", "region"), List.of("region", "product", "day__month")));
        List<Subtotals.Plan> plans = Subtotals.plan(q, columns(1));
        assertThat(plans).hasSize(2);
        assertThat(plans.get(1).usesRows()).isTrue();
        assertThat(plans.get(1).empty()).isFalse();
        assertThat(plans.get(1).columnMap()).containsExactly(0, 1, 2, 3);
        assertThat(plans.getFirst().usesRows()).isFalse();
    }

    @Test
    void unknownDimensionsAndTooManyGroupingsAreRejectedWithAPath() {
        assertThatThrownBy(() -> Subtotals.plan(query(List.of(units(Aggregation.SUM)), List.of(List.of(),
                List.of("units"))), columns(1)))
                .isInstanceOfSatisfying(ApiErrorsException.class, e -> {
                    assertThat(e.errors().getFirst().code()).isEqualTo("NOT_A_DIMENSION");
                    assertThat(e.errors().getFirst().path()).isEqualTo("totals.groupings[1]");
                });
        List<List<String>> many = new ArrayList<>();
        for (int i = 0; i <= Subtotals.MAX_GROUPINGS; i++) {
            many.add(List.of("region"));
        }
        assertThatThrownBy(() -> Subtotals.plan(query(List.of(units(Aggregation.SUM)), many), columns(1)))
                .isInstanceOfSatisfying(ApiErrorsException.class,
                        e -> assertThat(e.errors().getFirst().code()).isEqualTo("TOO_MANY_TOTALS"));
    }

    @Test
    void columnsThatDoNotLineUpGiveNoTotals() {
        assertThat(Subtotals.plan(query(List.of(units(Aggregation.SUM)), List.of(List.of())), columns(2))).isEmpty();
    }

    @Test
    void modifiersAtACoarserLevel() {
        List<Measure> measures = List.of(
                modified(ModifierType.PERCENT_OF_TOTAL, null, List.of("region", "product")),
                modified(ModifierType.RANK, null, List.of()),
                modified(ModifierType.RUNNING_TOTAL, "day", List.of()),
                modified(ModifierType.MOVING_AVERAGE, "day__month", List.of()),
                new Measure("units", Aggregation.SUM, new Modifier(ModifierType.PREVIOUS_PERIOD_VALUE, null,
                        List.of(), null, null)),
                units(Aggregation.SUM));
        QueryDefinition q = query(measures, List.of(List.of("region"), List.of("region", "day__month")));
        List<Subtotals.Plan> plans = Subtotals.plan(q, columns(6));

        Subtotals.Plan region = plans.getFirst();
        assertThat(region.query().measures()).containsExactly(
                modified(ModifierType.PERCENT_OF_TOTAL, null, List.of("region")),
                units(Aggregation.SUM));
        // The running total without its dimension is the plain sum, the same measure as the last one.
        assertThat(region.columnMap()).containsExactly(0, -1, -1, 1, -1, 2, -1, -1, 2);

        Subtotals.Plan regionMonth = plans.get(1);
        assertThat(regionMonth.query().measures()).containsExactly(
                modified(ModifierType.PERCENT_OF_TOTAL, null, List.of("region")),
                modified(ModifierType.RUNNING_TOTAL, "day__month", List.of()),
                new Measure("units", Aggregation.SUM, new Modifier(ModifierType.MOVING_AVERAGE, "day__month",
                        List.of(), null, null)),
                new Measure("units", Aggregation.SUM, new Modifier(ModifierType.PREVIOUS_PERIOD_VALUE, "day__month",
                        List.of(), null, null)),
                units(Aggregation.SUM));
        assertThat(regionMonth.columnMap()).containsExactly(0, -1, 1, 2, -1, 3, 4, 5, 6);
    }

    @Test
    void anAutomaticAlongNeedsOneDateOrOneDimension() {
        List<ResultColumn> two = List.of(dim("region", "region", DataKind.TEXT, null),
                dim("product", "product", DataKind.TEXT, null), measure("m0"));
        QueryDefinition q = new QueryDefinition(1L, List.of(REGION, PRODUCT), List.of(
                modified(ModifierType.MOVING_AVERAGE, null, List.of())), List.of(), List.of(), null, null, null, null,
                new Totals(List.of(List.of("region"))));
        Subtotals.Plan plan = Subtotals.plan(q, two).getFirst();
        assertThat(plan.empty()).as("no dimension to run along: nothing to compute").isTrue();

        QueryDefinition single = new QueryDefinition(1L, List.of(REGION), List.of(
                modified(ModifierType.RUNNING_TOTAL, null, List.of())), List.of(), List.of(), null, null, null, null,
                new Totals(List.of(List.of())));
        Subtotals.Plan grand = Subtotals.plan(single, List.of(two.getFirst(), two.get(2))).getFirst();
        assertThat(grand.query().measures()).containsExactly(units(Aggregation.SUM));
    }

    @Test
    void havingAndTopNAreLeftOutWithAWarning() {
        QueryDefinition q = new QueryDefinition(1L, List.of(REGION), List.of(units(Aggregation.SUM)), List.of(),
                List.of(), null, null, List.of(new HavingFilter("units", null, Operator.GT, List.of(1))),
                new TopN("units", null, 3, null, null, null), new Totals(List.of(List.of())));
        Subtotals.Plan plan = Subtotals.plan(q, List.of(DIMS.getFirst(), measure("m0"))).getFirst();
        assertThat(plan.query().having()).isEmpty();
        assertThat(plan.query().topN()).isNull();
        assertThat(Subtotals.warning(q)).isEqualTo(Subtotals.FILTERED_WARNING);
        assertThat(Subtotals.warning(q.withTotals(null).withExtraFilters(List.of()))).isNotNull();
        assertThat(Subtotals.warning(new QueryDefinition(1L, List.of(REGION), List.of(), List.of(), List.of(),
                null))).isNull();
    }

    @Test
    void matrixGroupingsPutGrandTotalsFirstAndStayUnderTheCap() {
        assertThat(Subtotals.matrixGroupings(List.of("a", "b"), List.of("c"), true)).containsExactly(
                List.of(), List.of("c"), List.of("a", "b"), List.of("a"), List.of("a", "c"));
        assertThat(Subtotals.matrixGroupings(List.of("a", "b", "c"), List.of(), false)).containsExactly(
                List.of("a"), List.of("a", "b"));
        List<String> rows = List.of("a", "b", "c", "d", "e", "f", "g", "h");
        assertThat(Subtotals.matrixGroupings(rows, List.of("x"), true)).hasSize(Subtotals.MAX_GROUPINGS)
                .startsWith(List.of(), List.of("x"), rows);
    }

    @Test
    void aMatrixWithoutTotalsGetsTheDefaults() {
        QueryDefinition q = new QueryDefinition(1L, List.of(REGION, PRODUCT, MONTH), List.of(units(Aggregation.AVG)),
                List.of(), List.of(), null);
        assertThat(Subtotals.matrixDefaults(q).groupings()).containsExactly(List.of(), List.of("day__month"),
                List.of("region", "product"), List.of("region"), List.of("region", "day__month"));
        QueryDefinition one = new QueryDefinition(1L, List.of(REGION), List.of(units(Aggregation.AVG)), List.of(),
                List.of(), null);
        assertThat(Subtotals.matrixDefaults(one).groupings()).containsExactly(List.of());
        assertThat(Subtotals.matrixDefaults(new QueryDefinition(1L, List.of(), List.of(units(Aggregation.AVG)),
                List.of(), List.of(), null))).isNull();

    }

    @Test
    void drillingRenamesTheGroupingsWithTheDateColumn() {
        QueryDefinition q = query(List.of(units(Aggregation.SUM)), List.of(List.of("day__month"),
                List.of("region", "day__month")));
        QueryDefinition daily = q.withTimeGrain("day", TimeGrain.DAY).orElseThrow();
        assertThat(daily.totals().groupings()).containsExactly(List.of("day__day"), List.of("region", "day__day"));
        assertThat(daily.withDatasetId(9L).totals()).isEqualTo(daily.totals());
        assertThat(daily.withExtraFilters(List.of(FILTER)).totals()).isEqualTo(daily.totals());
        assertThat(query(List.of(), null).withTimeGrain("day", TimeGrain.DAY).orElseThrow().totals().groupings())
                .isEmpty();
    }
}
