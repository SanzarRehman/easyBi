package com.easybi.ai.eval;

import com.easybi.ai.eval.DraftShape.FieldRef;
import com.easybi.ai.eval.EvalScorer.Component;
import com.easybi.ai.eval.EvalScorer.Score;
import com.easybi.ai.eval.GoldSet.Calculated;
import com.easybi.ai.eval.GoldSet.Expected;
import com.easybi.ai.eval.GoldSet.ExpectedResult;
import com.easybi.ai.eval.GoldSet.Having;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.CalculatedField;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Direction;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.HavingFilter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Modifier;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.Sort;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryDefinition.TopDirection;
import com.easybi.query.QueryDefinition.TopN;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class EvalScorerTest {

    /** orders(id, status, amount, order_date, customer_id) joined to customers(id, region). */
    private static final DraftShape SHAPE = new DraftShape.Builder(List.of("s1.orders", "s1.customers"))
            .field("status", "Order status", FieldRef.column("s1.orders.status", Aggregation.NONE))
            .field("amount", "Amount", FieldRef.column("s1.orders.amount", Aggregation.SUM))
            .field("order_date", "Order date", FieldRef.column("s1.orders.order_date", Aggregation.NONE))
            .field("region", "Region", FieldRef.column("s1.customers.region", Aggregation.NONE))
            .field("ship_date", null, FieldRef.column("s1.orders.ship_date", Aggregation.NONE))
            .field("days", "Days to ship", FieldRef.formula("DATE_DIFF('day', [order_date], [ship_date])",
                    Aggregation.AVG))
            .field("avg_amount", null, FieldRef.formula("SUM([amount]) / COUNT([status])", null))
            .field("mean_amount", null, FieldRef.formula("AVG([amount]) / 100", null))
            .field("double_mean", null, FieldRef.formula("[mean_amount] * 2", null))
            .build();

    private static Expected expected(List<String> tables, List<GoldSet.Dimension> dims, List<GoldSet.Measure> ms,
                                     List<GoldSet.Filter> filters, List<Having> having, GoldSet.TopN top,
                                     List<Calculated> calcs) {
        return new Expected(tables, dims, ms, filters, having, top, calcs);
    }

    private static QueryDefinition query(List<Dimension> dims, List<Measure> ms, List<Filter> filters,
                                         List<Sort> sort, Integer limit, List<CalculatedField> calcs,
                                         List<HavingFilter> having, TopN top) {
        return new QueryDefinition(null, dims, ms, filters, sort, limit, calcs, having, top);
    }

    @Test
    void aPerfectDraftIsAnExactMatch() {
        Expected e = expected(List.of("orders", "customers"),
                List.of(new GoldSet.Dimension("customers.region", null)),
                List.of(new GoldSet.Measure("orders.amount", Aggregation.SUM, null)),
                List.of(new GoldSet.Filter("orders.status", Operator.EQ, List.of("COMPLETED"))), null, null, null);
        QueryDefinition q = query(List.of(new Dimension("Region", null)), List.of(new Measure("amount", null)),
                List.of(new Filter("status", Operator.IN, List.of("completed"))), null, null, null, null, null);
        Score s = EvalScorer.score(e, q, SHAPE, false);
        assertThat(s.tableRecall()).isEqualTo(1.0);
        assertThat(s.definitionScore()).isEqualTo(1.0);
        assertThat(s.exactMatch()).isTrue();
        assertThat(s.components()).containsOnlyKeys(EvalScorer.COMPONENTS);
        assertThat(s.components().get("having").scored()).isFalse();
    }

    @Test
    void wrongGrainMissingFilterAndExtraMeasureLowerTheScore() {
        Expected e = expected(List.of("orders"), List.of(new GoldSet.Dimension("orders.order_date", TimeGrain.MONTH)),
                List.of(new GoldSet.Measure(null, Aggregation.COUNT, null)),
                List.of(new GoldSet.Filter("orders.status", Operator.EQ, null)), null, null, null);
        QueryDefinition q = query(List.of(new Dimension("order_date", TimeGrain.YEAR)),
                List.of(new Measure(null, Aggregation.COUNT), new Measure("amount", Aggregation.AVG)), null, null,
                null, null, null, null);
        Score s = EvalScorer.score(e, q, SHAPE, false);
        assertThat(s.components().get("dimensions")).isEqualTo(new Component(1, 1, 0));
        assertThat(s.components().get("measures")).isEqualTo(new Component(1, 2, 1));
        assertThat(s.components().get("filters")).isEqualTo(new Component(1, 0, 0));
        assertThat(s.exactMatch()).isFalse();
        // dims 0, measures f1 = 2*0.5*1/1.5, filters 0
        assertThat(s.definitionScore()).isCloseTo((2.0 / 3) / 3, within(1e-9));
    }

    @Test
    void filtersWithoutExpectedValuesOnlyCheckColumnAndOperator() {
        Expected e = expected(List.of("orders"), List.of(), List.of(new GoldSet.Measure(null, Aggregation.COUNT,
                null)), List.of(new GoldSet.Filter("orders.status", Operator.NEQ, null),
                new GoldSet.Filter("orders.amount", Operator.IN, List.of("1", "2"))), null, null, null);
        QueryDefinition q = query(null, List.of(new Measure("amount", Aggregation.COUNT)),
                List.of(new Filter("status", Operator.NOT_IN, List.of("x")),
                        new Filter("amount", Operator.IN, List.of(2, 1))), null, null, null, null, null);
        Score s = EvalScorer.score(e, q, SHAPE, false);
        assertThat(s.components().get("filters")).isEqualTo(new Component(2, 2, 2));
        // COUNT(amount) is a count: it matches the expected row count
        assertThat(s.components().get("measures").matched()).isEqualTo(1);
    }

    @Test
    void measuresUseTheFieldDefaultAggregationAndModifiers() {
        Expected e = expected(List.of("orders"), List.of(new GoldSet.Dimension("orders.status", null)),
                List.of(new GoldSet.Measure("orders.amount", Aggregation.SUM, ModifierType.PERCENT_OF_TOTAL)),
                null, null, null, null);
        QueryDefinition right = query(List.of(new Dimension("status", null)), List.of(new Measure("amount", null,
                new Modifier(ModifierType.PERCENT_OF_TOTAL, null, null, null, null))), null, null, null, null, null,
                null);
        QueryDefinition plain = query(List.of(new Dimension("status", null)), List.of(new Measure("amount",
                Aggregation.SUM)), null, null, null, null, null, null);
        assertThat(EvalScorer.score(e, right, SHAPE, false).exactMatch()).isTrue();
        assertThat(EvalScorer.score(e, plain, SHAPE, false).components().get("measures").matched()).isZero();
    }

    @Test
    void measuresOnFormulasCountOnlyWhenTheyMatch() {
        // "average days to ship": AVG over a row-level formula reading two columns
        Expected e = expected(List.of("orders"), List.of(),
                List.of(new GoldSet.Measure("orders.ship_date", Aggregation.AVG, null)), null, null, null,
                List.of(new Calculated(List.of("orders.order_date", "orders.ship_date"), false)));
        QueryDefinition q = query(null, List.of(new Measure("days", null)), null, null, null, null, null, null);
        Score s = EvalScorer.score(e, q, SHAPE, false);
        assertThat(s.components().get("measures")).isEqualTo(new Component(1, 1, 1));
        assertThat(s.components().get("calculated")).isEqualTo(new Component(1, 1, 1));
        assertThat(s.exactMatch()).isTrue();

        // a ratio formula is no SUM measure: the measure is not drafted, the formula is still scored
        Expected ratio = expected(List.of("orders"), List.of(), List.of(), null, null, null,
                List.of(new Calculated(List.of("orders.amount"), true)));
        QueryDefinition r = query(null, List.of(new Measure("avg_amount", Aggregation.NONE)), null, null, null,
                null, null, null);
        Score rs = EvalScorer.score(ratio, r, SHAPE, false);
        assertThat(rs.components().get("measures")).isEqualTo(new Component(0, 0, 0));
        assertThat(rs.components().get("calculated")).isEqualTo(new Component(1, 1, 1));
        assertThat(rs.exactMatch()).isTrue();
    }

    @Test
    void aggregateFormulasWithOneFunctionMatchThatAggregation() {
        Expected e = expected(List.of("orders"), List.of(),
                List.of(new GoldSet.Measure("orders.amount", Aggregation.AVG, null)), null, null, null,
                List.of(new Calculated(List.of("orders.amount"), null)));
        QueryDefinition q = query(null, List.of(new Measure("double_mean", null)), null, null, null, null, null,
                null);
        Score s = EvalScorer.score(e, q, SHAPE, false);
        assertThat(s.components().get("measures").matched()).isEqualTo(1);
        assertThat(s.components().get("calculated").matched()).isEqualTo(1);
        // the wrong kind: expected a row-level formula
        Expected rowLevel = expected(List.of("orders"), List.of(), List.of(), null, null, null,
                List.of(new Calculated(List.of("orders.amount"), false)));
        assertThat(EvalScorer.score(rowLevel, q, SHAPE, false).components().get("calculated").matched()).isZero();
    }

    @Test
    void queryFormulasHideDatasetFieldsAndAreScored() {
        Expected e = expected(List.of("orders"), List.of(new GoldSet.Dimension("orders.status", null)),
                List.of(), null, null, null, List.of(new Calculated(List.of("orders.amount"), true)));
        QueryDefinition q = query(List.of(new Dimension("status", null)),
                List.of(new Measure("big", Aggregation.NONE)), null, List.of(new Sort("big", Direction.DESC)), null,
                List.of(new CalculatedField("big", "MAX([amount]) - MIN([amount])", null, null)), null, null);
        Score s = EvalScorer.score(e, q, SHAPE, false);
        assertThat(s.components().get("calculated")).isEqualTo(new Component(1, 1, 1));
        assertThat(s.exactMatch()).isTrue();
    }

    @Test
    void havingMatchesResultColumnsFieldsAndRowCount() {
        Expected e = expected(List.of("orders"), List.of(new GoldSet.Dimension("customers.region", null)),
                List.of(new GoldSet.Measure("orders.amount", Aggregation.SUM, null)), null,
                List.of(new Having("orders.amount", Aggregation.SUM, Operator.GT, List.of("100")),
                        new Having(null, Aggregation.COUNT, Operator.GTE, List.of("4"))), null, null);
        QueryDefinition byResultColumn = query(List.of(new Dimension("region", null)),
                List.of(new Measure("amount", Aggregation.SUM)), null, null, null, null,
                List.of(new HavingFilter("amount__sum", null, Operator.GT, List.of(new BigDecimal("100.0"))),
                        new HavingFilter("row_count", null, Operator.GTE, List.of(4))), null);
        assertThat(EvalScorer.score(e, byResultColumn, SHAPE, false).components().get("having"))
                .isEqualTo(new Component(2, 2, 2));
        QueryDefinition byField = query(List.of(new Dimension("region", null)),
                List.of(new Measure("amount", Aggregation.SUM)), null, null, null, null,
                List.of(new HavingFilter("amount", null, Operator.GT, List.of(100)),
                        new HavingFilter("status", Aggregation.COUNT, Operator.GTE, List.of(5))), null);
        assertThat(EvalScorer.score(e, byField, SHAPE, false).components().get("having"))
                .isEqualTo(new Component(2, 2, 1));
        QueryDefinition formula = query(null, null, null, null, null, null,
                List.of(new HavingFilter("avg_amount", null, Operator.GT, List.of(1)),
                        new HavingFilter("unknown__sum", null, Operator.GT, List.of(1))), null);
        assertThat(EvalScorer.score(e, formula, SHAPE, false).components().get("having").matched()).isZero();
    }

    @Test
    void topNMatchesDirectlyOrAsSortAndLimit() {
        Expected e = expected(List.of("orders"), List.of(new GoldSet.Dimension("orders.status", null)),
                List.of(new GoldSet.Measure("orders.amount", Aggregation.SUM, null)), null, null,
                new GoldSet.TopN(3, null, null), null);
        List<Dimension> dims = List.of(new Dimension("status", null));
        List<Measure> ms = List.of(new Measure("amount", Aggregation.SUM));
        QueryDefinition top = query(dims, ms, null, null, null, null, null,
                new TopN("amount", null, 3, null, null, null));
        assertThat(EvalScorer.score(e, top, SHAPE, false).components().get("topN")).isEqualTo(new Component(1, 1, 1));
        QueryDefinition perGroup = query(dims, ms, null, null, null, null, null,
                new TopN("amount", null, 3, TopDirection.TOP, List.of("status"), null));
        assertThat(EvalScorer.score(e, perGroup, SHAPE, false).components().get("topN").matched()).isZero();
        QueryDefinition sortLimit = query(dims, ms, null, List.of(new Sort("amount__sum", Direction.DESC)), 3, null,
                null, null);
        assertThat(EvalScorer.score(e, sortLimit, SHAPE, false).components().get("topN").matched()).isEqualTo(1);
        QueryDefinition sortByField = query(dims, ms, null, List.of(new Sort("amount", Direction.DESC)), 3, null,
                null, null);
        assertThat(EvalScorer.score(e, sortByField, SHAPE, false).components().get("topN").matched()).isEqualTo(1);
        QueryDefinition ascending = query(dims, ms, null, List.of(new Sort("amount", Direction.ASC)), 3, null,
                null, null);
        assertThat(EvalScorer.score(e, ascending, SHAPE, false).components().get("topN").matched()).isZero();
        QueryDefinition sortOnDimension = query(dims, ms, null, List.of(new Sort("status", Direction.DESC)), 3,
                null, null, null);
        assertThat(EvalScorer.score(e, sortOnDimension, SHAPE, false).components().get("topN").matched()).isZero();
        QueryDefinition none = query(dims, ms, null, null, null, null, null, null);
        assertThat(EvalScorer.score(e, none, SHAPE, false).components().get("topN")).isEqualTo(new Component(1, 0, 0));

        Expected noTop = expected(List.of("orders"), List.of(), List.of(), null, null, null, null);
        assertThat(EvalScorer.score(noTop, top, SHAPE, false).components().get("topN"))
                .isEqualTo(new Component(0, 1, 0));
        Expected bottom = expected(List.of("orders"), List.of(), List.of(), null, null,
                new GoldSet.TopN(3, TopDirection.BOTTOM, false), null);
        QueryDefinition rowCountSort = query(dims, List.of(new Measure(null, Aggregation.COUNT)), null,
                List.of(new Sort("row_count", Direction.ASC)), 3, null, null, null);
        assertThat(EvalScorer.score(bottom, rowCountSort, SHAPE, false).components().get("topN").matched())
                .isEqualTo(1);
    }

    @Test
    void schemasAreIgnoredUnlessStrict() {
        Expected e = expected(List.of("s2.orders", "customers"), List.of(new GoldSet.Dimension("s2.orders.status",
                null)), List.of(), null, null, null, null);
        QueryDefinition q = query(List.of(new Dimension("status", null)), null, null, null, null, null, null, null);
        Score loose = EvalScorer.score(e, q, SHAPE, false);
        assertThat(loose.tableRecall()).isEqualTo(1.0);
        assertThat(loose.exactMatch()).isTrue();
        Score strict = EvalScorer.score(e, q, SHAPE, true);
        assertThat(strict.tableRecall()).as("customers has no schema: any matches").isEqualTo(0.5);
        assertThat(strict.components().get("dimensions").matched()).isZero();
        assertThat(EvalScorer.recall(List.of(), List.of("x"), false)).isEqualTo(1.0);
        assertThat(EvalScorer.recall(List.of("a.t", "u"), List.of("b.T"), false)).isEqualTo(0.5);
        assertThat(EvalScorer.columnKey("A.B.C", false)).isEqualTo("b.c");
        assertThat(EvalScorer.columnKey("b.c", false)).isEqualTo("b.c");
        assertThat(EvalScorer.columnKey("A.B.C", true)).isEqualTo("a.b.c");
    }

    @Test
    void anEmptyExpectationScoresOne() {
        Expected e = expected(List.of(), List.of(), List.of(), null, null, null, null);
        Score s = EvalScorer.score(e, query(null, null, null, null, null, null, null, null), SHAPE, false);
        assertThat(s.definitionScore()).isEqualTo(1.0);
        assertThat(s.exactMatch()).isTrue();
    }

    @Test
    void componentsComputePrecisionRecallAndF1() {
        assertThat(new Component(0, 0, 0).f1()).isEqualTo(1.0);
        assertThat(new Component(0, 2, 0).precision()).isZero();
        assertThat(new Component(2, 0, 0).recall()).isZero();
        assertThat(new Component(2, 0, 0).precision()).isZero();
        assertThat(new Component(2, 0, 0).f1()).isZero();
        assertThat(new Component(0, 1, 0).recall()).isZero();
        assertThat(new Component(4, 2, 2).f1()).isCloseTo(2 * 1 * 0.5 / 1.5, within(1e-9));
    }

    @Test
    void operatorsAndValuesAreComparedCanonically() {
        assertThat(EvalScorer.canonical(Operator.IN, List.of("a"))).isEqualTo(Operator.EQ);
        assertThat(EvalScorer.canonical(Operator.NOT_IN, List.of("a"))).isEqualTo(Operator.NEQ);
        assertThat(EvalScorer.canonical(Operator.IN, List.of("a", "b"))).isEqualTo(Operator.IN);
        assertThat(EvalScorer.canonical(Operator.GT, null)).isEqualTo(Operator.GT);
        assertThat(EvalScorer.sameValues(List.of("1", "2"), List.of("2.0", "1"), true)).isTrue();
        assertThat(EvalScorer.sameValues(List.of("1"), List.of("1.0"), false)).isFalse();
        assertThat(EvalScorer.sameValues(List.of("a"), List.of("a", "b"), false)).isFalse();
        assertThat(EvalScorer.sameValues(List.of("A", "b"), List.of("B", "a"), false)).isTrue();
        assertThat(EvalScorer.strings(java.util.Arrays.asList(new BigDecimal("1.50"), 2, null, "x")))
                .containsExactly("1.50", "2", null, "x");
    }

    @Test
    void resultChecksCoverCountsScalarsAndValues() {
        List<List<Object>> rows = List.of(List.<Object>of("NORTH", new BigDecimal("1135.25")),
                List.<Object>of("SOUTH", 20));
        assertThat(EvalScorer.resultMatches(null, rows)).isNull();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(2, null, null, null, null, null), rows)).isTrue();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(3, null, null, null, null, null), rows)).isFalse();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(null, 3, null, null, null, null), rows)).isFalse();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(null, null, 1, null, null, null), rows)).isFalse();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(null, 1, 2, 1135.25, null, null), rows)).isTrue();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(null, null, null, 1135.3, null, null), rows))
                .isFalse();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(null, null, null, 1135.3, 0.1, null), rows))
                .isTrue();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(null, null, null, 1.0, null, null), List.of()))
                .isFalse();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(null, null, null, null, null,
                List.of("north", "20.0")), rows)).isTrue();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(null, null, null, null, null,
                List.of("EAST")), rows)).isFalse();
        assertThat(EvalScorer.resultMatches(new ExpectedResult(null, null, null, null, null,
                List.of("x")), List.of(java.util.Arrays.<Object>asList((Object) null)))).isFalse();
        assertThat(EvalScorer.number(" 2.5 ")).isEqualTo(2.5);
        assertThat(EvalScorer.number("abc")).isNull();
        assertThat(EvalScorer.number(true)).isNull();
    }

    @Test
    void formulasThatReferToThemselvesStopAtTheDepthLimit() {
        DraftShape loop = new DraftShape.Builder(List.of("t"))
                .field("a", null, FieldRef.formula("[b] + 1", null))
                .field("b", null, FieldRef.formula("[a] + 1", null)).build();
        EvalScorer.Resolver r = new EvalScorer.Resolver(loop, false);
        assertThat(r.columns("a")).isEmpty();
        assertThat(r.aggregate(loop.field("a"))).isFalse();
        assertThat(r.columns("missing")).isEmpty();
        assertThat(r.isMeasure(null, query(null, null, null, null, null, null, null, null))).isFalse();
    }

    @Test
    void draftShapesFindFieldsByNameOrLabel() {
        assertThat(SHAPE.field("order status")).isNotNull();
        assertThat(SHAPE.field("Order Status")).isNotNull();
        assertThat(SHAPE.field("nope")).isNull();
        assertThat(SHAPE.field("Region")).isNotNull();
        assertThat(SHAPE.field(null)).isNull();
        assertThat(SHAPE.tables()).containsExactly("s1.orders", "s1.customers");
        assertThat(SHAPE.with(java.util.Map.of())).isSameAs(SHAPE);
    }
}
