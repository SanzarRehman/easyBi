package com.easybi.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.common.ApiErrorsException;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.RangeCondition;
import com.easybi.dataset.DatasetModel.RangeOperator;
import com.easybi.dataset.DatasetModel.Relationship;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.query.QueryCompiler.Compiled;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Measure;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * FULL, CROSS and range joins. Dataset: sales (base) FULL JOIN target (on region), LEFT JOIN fx_rate (on currency
 * and sold_on BETWEEN valid_from AND valid_to), CROSS JOIN scenario.
 */
class JoinKindsCompilerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 5, 14);

    private Map<String, TableAccessPlan> plans;
    private RangeCondition period;
    private JoinType rateJoin;

    @BeforeEach
    void openPlans() {
        period = new RangeCondition("sold_on", RangeOperator.BETWEEN, "valid_from", "valid_to", false);
        rateJoin = JoinType.LEFT;
        plans = new HashMap<>();
        plans.put("s", plan("shop", "sales", "id:int", "region:text", "sold_on:date", "currency:text",
                "amount:numeric"));
        plans.put("t", plan("shop", "target", "region:text", "goal:numeric"));
        plans.put("r", plan("shop", "fx_rate", "currency:text", "valid_from:date", "valid_to:date", "rate:numeric"));
        plans.put("x", plan("shop", "scenario", "name:text", "factor:numeric"));
    }

    private Dataset dataset() {
        return dataset(List.of());
    }

    private Dataset dataset(List<DatasetTable> extra) {
        List<DatasetTable> tables = new ArrayList<>(List.of(
                new DatasetTable("s", 1, "shop", "sales", true, null, null, null, null, null, List.of()),
                new DatasetTable("t", 2, "shop", "target", true, "s", JoinType.FULL, Cardinality.MANY_TO_ONE,
                        Relationship.MANUAL, null, List.of(new JoinColumn("region", "region"))),
                new DatasetTable("r", 3, "shop", "fx_rate", true, "s", rateJoin, Cardinality.MANY_TO_ONE,
                        Relationship.MANUAL, null, List.of(new JoinColumn("currency", "currency")),
                        List.of(period)),
                new DatasetTable("x", 4, "shop", "scenario", true, "s", JoinType.CROSS, Cardinality.ONE_TO_MANY,
                        Relationship.MANUAL, null, List.of())));
        tables.addAll(extra);
        List<DatasetField> fields = List.of(
                field("sale_region", "s", "region", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("amount", "s", "amount", FieldRole.MEASURE, Aggregation.SUM, "numeric"),
                field("target_region", "t", "region", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("goal", "t", "goal", FieldRole.MEASURE, Aggregation.SUM, "numeric"),
                field("rate", "r", "rate", FieldRole.MEASURE, Aggregation.MAX, "numeric"),
                field("scenario", "x", "name", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("factor", "x", "factor", FieldRole.MEASURE, Aggregation.SUM, "numeric"));
        return new Dataset(9, 1, "Sales", null, Status.PUBLISHED, 1, tables, fields, "a", null, "a", null, null,
                null);
    }

    private static DatasetField field(String name, String alias, String column, FieldRole role, Aggregation agg,
                                      String type) {
        return new DatasetField(name, alias, column, name, null, role, agg, FieldFormat.NUMBER, type);
    }

    private static TableAccessPlan plan(String schema, String table, String... columns) {
        List<PlannedColumn> planned = new ArrayList<>();
        for (String c : columns) {
            String[] parts = c.split(":");
            planned.add(new PlannedColumn(parts[0], parts[1], null));
        }
        return new TableAccessPlan(1, schema, table, planned, List.of(), List.of(), false, null);
    }

    private void restrict(String alias, String column, String... values) {
        TableAccessPlan p = plans.get(alias);
        plans.put(alias, new TableAccessPlan(p.tableId(), p.schema(), p.table(), p.columns(), p.hiddenColumns(),
                List.of(new RowFilter(column, "region", List.of(values))), false, null));
    }

    private void noRows(String alias) {
        TableAccessPlan p = plans.get(alias);
        plans.put(alias, new TableAccessPlan(p.tableId(), p.schema(), p.table(), p.columns(), p.hiddenColumns(),
                p.rowFilters(), true, "You have no 'region' value"));
    }

    private void columnPolicy(String alias, String column, ColumnAction action) {
        TableAccessPlan p = plans.get(alias);
        List<PlannedColumn> columns = new ArrayList<>();
        List<String> hidden = new ArrayList<>(p.hiddenColumns());
        for (PlannedColumn c : p.columns()) {
            if (!c.name().equals(column)) {
                columns.add(c);
            } else if (action == ColumnAction.HIDE) {
                hidden.add(column);
            } else {
                columns.add(new PlannedColumn(c.name(), c.dataType(), action));
            }
        }
        plans.put(alias, new TableAccessPlan(p.tableId(), p.schema(), p.table(), columns, hidden, p.rowFilters(),
                p.noRows(), p.noRowsReason()));
    }

    private Compiled compile(List<String> dimensions, List<String> measures) {
        return compile(dimensions, measures, PostgresDialect.INSTANCE);
    }

    private Compiled compile(List<String> dimensions, List<String> measures, SqlDialect dialect) {
        return QueryCompiler.compile(dataset(), plans, query(dimensions, measures), TODAY, dialect);
    }

    private static QueryDefinition query(List<String> dimensions, List<String> measures) {
        return new QueryDefinition(9L, dimensions.stream().map(d -> new Dimension(d, null)).toList(),
                measures.stream().map(m -> new Measure(m, null)).toList(), List.of(), List.of(), null);
    }

    private ApiErrorsException failure(List<String> dimensions, List<String> measures, SqlDialect dialect) {
        return catchThrowableOfType(ApiErrorsException.class, () -> compile(dimensions, measures, dialect));
    }

    // ---- FULL ---------------------------------------------------------------------------------------------------

    @Test
    void fullJoinReadsBothSidesAsRowFilteredDerivedTablesAndJoinsOnKeysOnly() {
        restrict("s", "region", "North", "East");
        restrict("t", "region", "North", "West");
        Compiled c = compile(List.of("sale_region", "target_region"), List.of("amount", "goal"));

        assertThat(c.sql()).contains("from (select \"t0\".\"id\", \"t0\".\"region\", \"t0\".\"sold_on\", "
                + "\"t0\".\"currency\", \"t0\".\"amount\" from \"shop\".\"sales\" as \"t0\" where "
                + "(\"t0\".\"region\" in (:rls")
                .contains(" full join (select \"t1\".\"region\", \"t1\".\"goal\" from \"shop\".\"target\" as \"t1\" "
                        + "where (\"t1\".\"region\" in (:rls")
                .contains(") as \"t1\" on \"t0\".\"region\" = \"t1\".\"region\" group by 1, 2");
        // No row restriction outside the derived tables: a WHERE on the base would drop target-only rows, an ON
        // restriction would let forbidden rows of either side through as unmatched rows.
        assertThat(c.sql().substring(c.sql().indexOf(" full join "))).doesNotContain(" where (\"t0\"")
                .doesNotContain("and (\"t1\".\"region\" in");
        assertThat(c.params().values()).contains(List.of("North", "East"), List.of("North", "West"));
        assertThat(c.security().rowFilters()).hasSize(2);
    }

    @Test
    void fullJoinDerivedTablesLeaveHiddenColumnsOut() {
        columnPolicy("t", "goal", ColumnAction.HIDE);
        columnPolicy("s", "amount", ColumnAction.MASK_FULL);
        Compiled c = compile(List.of("sale_region", "target_region"), List.of());
        assertThat(c.sql()).contains("full join (select \"t1\".\"region\" from \"shop\".\"target\" as \"t1\") as "
                + "\"t1\"").doesNotContain("\"goal\"");
    }

    @Test
    void fullJoinWithoutRowPoliciesStillUsesDerivedTablesWithoutWhere() {
        Compiled c = compile(List.of("target_region"), List.of("amount"));
        assertThat(c.sql()).contains("from \"shop\".\"target\" as \"t1\") as \"t1\" on \"t0\".\"region\" = "
                + "\"t1\".\"region\"").doesNotContain(" where ");
    }

    @Test
    void fullJoinIsNativeOnSqlServer() {
        restrict("t", "region", "North");
        Compiled c = compile(List.of("target_region"), List.of("amount"), SqlServerDialect.INSTANCE);
        assertThat(c.sql()).contains(" full join (select [t1].[region], [t1].[goal] from [shop].[target] as [t1] "
                + "where ([t1].[region] in (:rls0))) as [t1] on [t0].[region] = [t1].[region]");
    }

    @Test
    void fullJoinIsRefusedOnMySql() {
        ApiErrorsException e = failure(List.of("target_region"), List.of(), MySqlDialect.INSTANCE);
        assertThat(e.status()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(e.errors().getFirst().code()).isEqualTo("JOIN_NOT_SUPPORTED");
        // Queries that do not need the FULL-joined table still run on MySQL.
        assertThat(compile(List.of("sale_region"), List.of("amount"), MySqlDialect.INSTANCE).sql())
                .doesNotContain("full join");
    }

    @Test
    void aFullJoinedTableWithChildrenIsRefused() {
        Dataset bad = dataset(List.of(new DatasetTable("y", 5, "shop", "scenario", true, "t", JoinType.LEFT,
                Cardinality.MANY_TO_ONE, Relationship.MANUAL, null, List.of(new JoinColumn("region", "name")))));
        plans.put("y", plan("shop", "scenario", "name:text"));
        ApiErrorsException e = catchThrowableOfType(ApiErrorsException.class, () -> QueryCompiler.compile(bad, plans,
                query(List.of("target_region"), List.of()), TODAY, PostgresDialect.INSTANCE));
        assertThat(e.errors().getFirst().code()).isEqualTo("INVALID_JOIN");
    }

    @Test
    void fullJoinKeyHiddenForTheUserIsRefused() {
        columnPolicy("t", "region", ColumnAction.HIDE);
        ApiErrorsException e = failure(List.of(), List.of("goal"), PostgresDialect.INSTANCE);
        assertThat(e.errors().getFirst().code()).isEqualTo("JOIN_KEY_RESTRICTED");
    }

    // ---- range joins -----------------------------------------------------------------------------------------------

    @Test
    void rangeJoinComparesColumnsInTheOnClauseWithAnOpenEndedExclusiveEnd() {
        restrict("r", "currency", "EUR");
        Compiled c = compile(List.of("sale_region"), List.of("rate"));
        assertThat(c.sql()).contains("left join \"shop\".\"fx_rate\" as \"t2\" on \"t0\".\"currency\" = "
                + "\"t2\".\"currency\" and (\"t0\".\"sold_on\" >= \"t2\".\"valid_from\" and (\"t2\".\"valid_to\" is "
                + "null or \"t0\".\"sold_on\" < \"t2\".\"valid_to\")) and (\"t2\".\"currency\" in (:rls0))");
    }

    @Test
    void rangeJoinEndCanBeInclusiveAndComparisonsAreSupported() {
        period = new RangeCondition("sold_on", RangeOperator.BETWEEN, "valid_from", "valid_to", true);
        assertThat(compile(List.of("sale_region"), List.of("rate")).sql())
                .contains("\"t0\".\"sold_on\" <= \"t2\".\"valid_to\")");
        for (var op : Map.of(RangeOperator.LT, " < ", RangeOperator.LTE, " <= ", RangeOperator.GT, " > ",
                RangeOperator.GTE, " >= ").entrySet()) {
            period = new RangeCondition("sold_on", op.getKey(), "valid_from", null, null);
            assertThat(compile(List.of("sale_region"), List.of("rate")).sql())
                    .contains("\"t0\".\"sold_on\"" + op.getValue() + "\"t2\".\"valid_from\"");
        }
    }

    @Test
    void rangeJoinOnMySqlAndSqlServer() {
        assertThat(compile(List.of("sale_region"), List.of("rate"), MySqlDialect.INSTANCE).sql())
                .contains("left join `shop`.`fx_rate` as `t2` on `t0`.`currency` = `t2`.`currency` and "
                        + "(`t0`.`sold_on` >= `t2`.`valid_from` and (`t2`.`valid_to` is null or `t0`.`sold_on` < "
                        + "`t2`.`valid_to`))");
        assertThat(compile(List.of("sale_region"), List.of("rate"), SqlServerDialect.INSTANCE).sql())
                .contains("left join [shop].[fx_rate] as [t2] on [t0].[currency] = [t2].[currency] and "
                        + "([t0].[sold_on] >= [t2].[valid_from] and ([t2].[valid_to] is null or [t0].[sold_on] < "
                        + "[t2].[valid_to]))");
    }

    @Test
    void rangeJoinOverAHiddenOrMaskedColumnIsRefused() {
        columnPolicy("r", "valid_to", ColumnAction.HIDE);
        ApiErrorsException hidden = failure(List.of("sale_region"), List.of("rate"), PostgresDialect.INSTANCE);
        assertThat(hidden.status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(hidden.errors().getFirst().code()).isEqualTo("JOIN_KEY_RESTRICTED");
        assertThat(hidden.getMessage()).contains("valid_to").contains("hidden");

        openPlans();
        columnPolicy("s", "sold_on", ColumnAction.MASK_LAST4);
        ApiErrorsException masked = failure(List.of("sale_region"), List.of("rate"), PostgresDialect.INSTANCE);
        assertThat(masked.errors().getFirst().code()).isEqualTo("JOIN_KEY_RESTRICTED");
        assertThat(masked.getMessage()).contains("sold_on").contains("masked");

        openPlans();
        columnPolicy("r", "valid_from", ColumnAction.MASK_FULL);
        assertThat(failure(List.of("sale_region"), List.of("rate"), PostgresDialect.INSTANCE).errors().getFirst()
                .code()).isEqualTo("JOIN_KEY_RESTRICTED");
        // Queries that do not use the range-joined table are not affected.
        assertThat(compile(List.of("sale_region"), List.of("amount")).sql()).doesNotContain("fx_rate");
    }

    @Test
    void rangeJoinWarnsOfFanOutForMeasuresOfEitherSideWhateverTheDeclaredCardinality() {
        Compiled c = compile(List.of("rate"), List.of("amount"));
        assertThat(c.warnings()).anyMatch(w -> w.contains("'amount' may be overstated") && w.contains("'r'"));
        // Next to a measure of the range-joined table, the sales are added up on their own (multi-fact).
        Compiled apart = compile(List.of("sale_region"), List.of("amount", "rate"));
        assertThat(apart.warnings()).isEmpty();
        assertThat(apart.sql()).contains(" union all ");
        // MAX is not affected by repeated rows.
        assertThat(compile(List.of("sale_region"), List.of("rate")).warnings()).isEmpty();
        // A SUM over the range-joined table warns too, even when the join was declared one-to-one.
        Dataset oneToOne = dataset(List.of(new DatasetTable("r2", 5, "shop", "fx_rate", true, "s", JoinType.LEFT,
                Cardinality.ONE_TO_ONE, Relationship.MANUAL, null, List.of(), List.of(period))));
        plans.put("r2", plans.get("r"));
        Dataset withField = new Dataset(oneToOne.id(), oneToOne.workspaceId(), oneToOne.name(), null,
                oneToOne.status(), oneToOne.revision(), oneToOne.tables(),
                java.util.stream.Stream.concat(oneToOne.fields().stream(), java.util.stream.Stream.of(
                        field("rate_sum", "r2", "rate", FieldRole.MEASURE, Aggregation.SUM, "numeric"))).toList(),
                "a", null, "a", null, null, null);
        Compiled sum = QueryCompiler.compile(withField, plans, query(List.of("sale_region"), List.of("rate_sum")),
                TODAY, PostgresDialect.INSTANCE);
        assertThat(sum.warnings()).anyMatch(w -> w.contains("'rate_sum' may be overstated") && w.contains("'s'"));
    }

    @Test
    void restrictedUnneededInnerRangeJoinBecomesASemiJoinWithItsConditions() {
        rateJoin = JoinType.INNER;
        restrict("r", "currency", "EUR");
        Compiled c = compile(List.of("sale_region"), List.of("amount"));
        assertThat(c.sql()).contains("exists (select 1 from \"shop\".\"fx_rate\" as \"t2\" where \"t0\".\"currency\" "
                + "= \"t2\".\"currency\" and (\"t0\".\"sold_on\" >= \"t2\".\"valid_from\"");
    }

    // ---- CROSS -----------------------------------------------------------------------------------------------------

    @Test
    void crossJoinIsAnInnerJoinOnTrueWithRowSecurityInOn() {
        assertThat(compile(List.of("scenario"), List.of("amount")).sql())
                .contains("join \"shop\".\"scenario\" as \"t3\" on true group by 1");
        assertThat(compile(List.of("scenario"), List.of("amount"), SqlServerDialect.INSTANCE).sql())
                .contains("join [shop].[scenario] as [t3] on 1 = 1");
        assertThat(compile(List.of("scenario"), List.of("amount"), MySqlDialect.INSTANCE).sql())
                .contains("join `shop`.`scenario` as `t3` on true");
        restrict("x", "name", "Base");
        assertThat(compile(List.of("scenario"), List.of("amount")).sql())
                .contains("join \"shop\".\"scenario\" as \"t3\" on (\"t3\".\"name\" in (:rls0))");
    }

    @Test
    void crossJoinRepeatsBothSidesSoMeasuresOfEitherWarn() {
        Compiled c = compile(List.of("scenario"), List.of("amount", "factor"));
        assertThat(c.warnings()).anyMatch(w -> w.contains("'amount' may be overstated") && w.contains("'x'"))
                .anyMatch(w -> w.contains("'factor' may be overstated") && w.contains("'s'"));
    }

    @Test
    void restrictedUnneededCrossJoinStillRestrictsAndNoRowsLeavesNothing() {
        restrict("x", "name", "Base");
        assertThat(compile(List.of("sale_region"), List.of("amount")).sql())
                .contains("exists (select 1 from \"shop\".\"scenario\" as \"t3\" where (\"t3\".\"name\" in (:rls0)))");
        noRows("x");
        Compiled none = compile(List.of("sale_region"), List.of("amount"));
        assertThat(none.sql()).isNull();
        assertThat(none.security().noRows()).isTrue();
    }

    @Test
    void noRowsOnAFullJoinedTableOnlyEmptiesItsFields() {
        noRows("t");
        Compiled c = compile(List.of("sale_region", "target_region"), List.of());
        assertThat(c.sql()).contains("from \"shop\".\"target\" as \"t1\" where false) as \"t1\"");
        assertThat(c.warnings()).anyMatch(w -> w.contains("shop.target"));
    }
}
