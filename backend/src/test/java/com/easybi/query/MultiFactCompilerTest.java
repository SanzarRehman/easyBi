package com.easybi.query;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.BigQueryDialect;
import com.easybi.connector.dialect.OracleDialect;
import com.easybi.connector.dialect.RedshiftDialect;
import com.easybi.connector.dialect.SnowflakeDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.connector.dialect.TrinoDialect;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.JoinColumn;
import com.easybi.dataset.DatasetModel.JoinType;
import com.easybi.dataset.DatasetModel.Relationship;
import com.easybi.dataset.DatasetModel.Status;
import com.easybi.query.QueryCompiler.Compiled;
import com.easybi.query.QueryDefinition.CalculatedField;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.HavingFilter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Modifier;
import com.easybi.query.QueryDefinition.ModifierType;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.query.QueryDefinition.TopN;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Multi-fact queries ("chasm trap"). Dataset: work_order (base) with receivable and payable joined one-to-many
 * (LEFT), customer many-to-one (LEFT) and task one-to-many (INNER).
 */
class MultiFactCompilerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 5, 14);

    private Map<String, TableAccessPlan> plans;
    private JoinType receivableJoin;
    private JoinType payableJoin;

    @BeforeEach
    void openPlans() {
        receivableJoin = JoinType.LEFT;
        payableJoin = JoinType.LEFT;
        plans = new HashMap<>();
        plans.put("w", plan("ops", "work_order", "id:bigint", "customer_id:bigint", "state:text", "status:text",
                "opened_on:date", "budget:numeric"));
        plans.put("r", plan("ops", "receivable", "work_order_id:bigint", "amount:numeric", "status:text"));
        plans.put("p", plan("ops", "payable", "work_order_id:bigint", "amount:numeric", "kind:text"));
        plans.put("c", plan("ops", "customer", "id:bigint", "segment:text"));
        plans.put("k", plan("ops", "task", "work_order_id:bigint", "hours:numeric"));
    }

    private Dataset dataset() {
        List<DatasetTable> tables = List.of(
                new DatasetTable("w", 1, "ops", "work_order", true, null, null, null, null, null, List.of()),
                new DatasetTable("r", 2, "ops", "receivable", true, "w", receivableJoin, Cardinality.ONE_TO_MANY,
                        Relationship.FOREIGN_KEY, "fk_r", List.of(new JoinColumn("id", "work_order_id"))),
                new DatasetTable("p", 3, "ops", "payable", true, "w", payableJoin, Cardinality.ONE_TO_MANY,
                        Relationship.FOREIGN_KEY, "fk_p", List.of(new JoinColumn("id", "work_order_id"))),
                new DatasetTable("c", 4, "ops", "customer", true, "w", JoinType.LEFT, Cardinality.MANY_TO_ONE,
                        Relationship.FOREIGN_KEY, "fk_c", List.of(new JoinColumn("customer_id", "id"))),
                new DatasetTable("k", 5, "ops", "task", true, "w", JoinType.INNER, Cardinality.ONE_TO_MANY,
                        Relationship.FOREIGN_KEY, "fk_k", List.of(new JoinColumn("id", "work_order_id"))));
        List<DatasetField> fields = List.of(
                field("state", "w", "state", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("status", "w", "status", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("opened_on", "w", "opened_on", FieldRole.DIMENSION, Aggregation.NONE, "date"),
                field("budget", "w", "budget", FieldRole.MEASURE, Aggregation.SUM, "numeric"),
                field("work_order_id", "w", "id", FieldRole.MEASURE, Aggregation.COUNT_DISTINCT, "bigint"),
                field("receivable", "r", "amount", FieldRole.MEASURE, Aggregation.SUM, "numeric"),
                field("receivable_status", "r", "status", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("payable", "p", "amount", FieldRole.MEASURE, Aggregation.SUM, "numeric"),
                field("payable_kind", "p", "kind", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("segment", "c", "segment", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("hours", "k", "hours", FieldRole.MEASURE, Aggregation.SUM, "numeric"));
        return new Dataset(7, 1, "Work orders", null, Status.PUBLISHED, 1, tables, fields, "a", null, "a", null,
                null, null);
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

    private void mask(String alias, String column) {
        TableAccessPlan p = plans.get(alias);
        List<PlannedColumn> columns = p.columns().stream().map(c -> c.name().equals(column)
                ? new PlannedColumn(c.name(), c.dataType(), ColumnAction.MASK_FULL) : c).toList();
        plans.put(alias, new TableAccessPlan(p.tableId(), p.schema(), p.table(), columns, p.hiddenColumns(),
                p.rowFilters(), p.noRows(), p.noRowsReason()));
    }

    private Compiled compile(QueryDefinition q) {
        return compile(q, PostgresDialect.INSTANCE);
    }

    private Compiled compile(QueryDefinition q, SqlDialect dialect) {
        return QueryCompiler.compile(dataset(), plans, q, TODAY, dialect);
    }

    private static QueryDefinition query(List<String> dims, List<String> measures, List<Filter> filters) {
        return new QueryDefinition(7L, dims.stream().map(d -> new Dimension(d, null)).toList(),
                measures.stream().map(m -> new Measure(m, null)).toList(), filters, List.of(), null);
    }

    private static Filter eq(String field, String value) {
        return new Filter(field, Operator.EQ, List.of(value));
    }

    // ---- when to split -------------------------------------------------------------------------------------------

    @Test
    void singleFactQueriesCompileAsBefore() {
        Compiled c = compile(query(List.of("state"), List.of("receivable"), List.of(eq("status", "CLOSED"))));
        assertThat(c.sql()).isEqualTo("select \"t0\".\"state\" as \"c0\", sum(\"t1\".\"amount\") as \"c1\" from "
                + "\"ops\".\"work_order\" as \"t0\" left join \"ops\".\"receivable\" as \"t1\" on \"t0\".\"id\" = "
                + "\"t1\".\"work_order_id\" "
                + "where \"t0\".\"status\" = :p0 group by 1 order by \"c0\" asc nulls last limit :limit");
        assertThat(c.warnings()).isEmpty();
    }

    @Test
    void measuresRepeatedByTheirOwnDimensionOrFilterKeepTheWarningAndTheJoin() {
        Compiled byChild = compile(query(List.of("receivable_status"), List.of("budget", "receivable"), List.of()));
        assertThat(byChild.sql()).doesNotContain("union all");
        assertThat(byChild.warnings()).singleElement().satisfies(w -> assertThat(w)
                .contains("'budget' may be overstated").contains("'r'"));

        Compiled childFilter = compile(query(List.of("state"), List.of("budget"),
                List.of(eq("receivable_status", "OPEN"))));
        assertThat(childFilter.sql()).doesNotContain("union all").doesNotContain("exists");
        assertThat(childFilter.warnings()).singleElement().satisfies(w -> assertThat(w).contains("'budget'"));
    }

    @Test
    void lookupTablesAndDistinctCountsDoNotSplit() {
        Compiled c = compile(query(List.of("segment"), List.of("budget", "work_order_id"), List.of()));
        assertThat(c.sql()).doesNotContain("union all");
        Compiled distinct = compile(query(List.of("state"), List.of("work_order_id", "receivable"), List.of()));
        assertThat(distinct.sql()).as("a distinct count is not repeated").doesNotContain("union all");
        assertThat(distinct.warnings()).isEmpty();
    }

    // ---- the statement -------------------------------------------------------------------------------------------

    @Test
    void twoFactTablesAreAddedUpApartAndCombinedOnTheDimensions() {
        Compiled c = compile(query(List.of("state"), List.of("receivable", "payable"), List.of(eq("status",
                "CLOSED"))));
        assertThat(c.warnings()).isEmpty();
        assertThat(c.sql()).isEqualTo("with \"q1\" as (select \"u\".\"a0\" as \"a0\", max(\"u\".\"v0\") as \"a1\", "
                + "max(\"u\".\"v1\") as \"a2\" from ("
                + "select \"t0\".\"state\" as \"a0\", sum(\"t1\".\"amount\") as \"v0\", null as \"v1\" from "
                + "\"ops\".\"work_order\" as \"t0\" left join \"ops\".\"receivable\" as \"t1\" on \"t0\".\"id\" = "
                + "\"t1\".\"work_order_id\" "
                + "where \"t0\".\"status\" = :p0 group by 1"
                + " union all "
                + "select \"t0\".\"state\" as \"a0\", null as \"v0\", sum(\"t2\".\"amount\") as \"v1\" from "
                + "\"ops\".\"work_order\" as \"t0\" left join \"ops\".\"payable\" as \"t2\" on \"t0\".\"id\" = "
                + "\"t2\".\"work_order_id\" "
                + "where \"t0\".\"status\" = :p0 group by 1"
                + ") as \"u\" group by \"u\".\"a0\") "
                + "select \"x\".\"a0\" as \"c0\", \"x\".\"a1\" as \"c1\", \"x\".\"a2\" as \"c2\" from \"q1\" as \"x\" "
                + "order by \"x\".\"a0\" asc nulls last limit :limit");
        assertThat(c.params()).containsOnlyKeys("p0", "limit");
        assertThat(c.joinedAliases()).containsExactlyInAnyOrder("w", "r", "p");
    }

    @Test
    void aMeasureOnTheParentIsAddedUpWithoutTheChildRows() {
        Compiled c = compile(query(List.of("state"), List.of("budget", "receivable"), List.of()));
        assertThat(c.warnings()).isEmpty();
        assertThat(c.sql()).contains("select \"t0\".\"state\" as \"a0\", sum(\"t0\".\"budget\") as \"v0\", null as "
                + "\"v1\" from \"ops\".\"work_order\" as \"t0\" group by 1 union all");
    }

    @Test
    void rowCountsAreZeroWhereTheirBranchHasNoRowAndTheFirstBranchTypesLaterColumns() {
        Compiled c = compile(new QueryDefinition(7L, List.of(new Dimension("state", null)), List.of(
                new Measure(null, null), new Measure("receivable", null), new Measure("payable", null)), List.of(),
                List.of(), null));
        assertThat(c.sql()).contains("coalesce(max(\"u\".\"v0\"), 0) as \"a1\"")
                .contains("count(*) as \"v0\", null as \"v1\", cast(null as numeric) as \"v2\"")
                .contains("null as \"v0\", null as \"v1\", sum(\"t2\".\"amount\") as \"v2\"");
        assertThat(compile(new QueryDefinition(7L, List.of(new Dimension("state", null)), List.of(
                new Measure(null, null), new Measure("receivable", null), new Measure("payable", null)), List.of(),
                List.of(), null), MySqlDialect.INSTANCE).sql()).doesNotContain("cast(null");
    }

    @Test
    void rowPoliciesApplyInsideEachBranch() {
        restrict("r", "status", "PAID");
        restrict("w", "state", "NSW", "VIC");
        Compiled c = compile(query(List.of("state"), List.of("receivable", "payable"), List.of()));
        String[] branches = c.sql().split(" union all ");
        assertThat(branches[0]).contains("left join \"ops\".\"receivable\" as \"t1\" on \"t0\".\"id\" = "
                + "\"t1\".\"work_order_id\" and (\"t1\".\"status\" in (:rls")
                .contains("where (\"t0\".\"state\" in (:rls");
        assertThat(branches[1]).doesNotContain("receivable").contains("where (\"t0\".\"state\" in (:rls");
        assertThat(c.security().rowFilters()).hasSize(2);
    }

    @Test
    void aFilterOnAnotherFactRestrictsABranchThroughASemiJoin() {
        restrict("r", "status", "PAID", "OPEN");
        Compiled c = compile(query(List.of("state"), List.of("receivable", "payable"),
                List.of(eq("status", "CLOSED"), eq("receivable_status", "OPEN"))));
        assertThat(c.warnings()).isEmpty();
        String[] branches = c.sql().split(" union all ");
        assertThat(branches[0]).contains("where \"t0\".\"status\" = :p0 and \"t1\".\"status\" = :p1 group by 1");
        assertThat(branches[1]).contains("where \"t0\".\"status\" = :p0 and exists (select 1 from "
                + "\"ops\".\"receivable\" as \"t1\" where \"t0\".\"id\" = \"t1\".\"work_order_id\" and "
                + "(\"t1\".\"status\" in (:rls").contains(") and \"t1\".\"status\" = :p1) group by 1");
    }

    @Test
    void aParentMeasureNextToAChildMeasureIsRestrictedByTheChildFilterThroughASemiJoin() {
        Compiled c = compile(query(List.of("state"), List.of("budget", "receivable"),
                List.of(eq("receivable_status", "OPEN"))));
        assertThat(c.warnings()).isEmpty();
        String[] branches = c.sql().split(" union all ");
        assertThat(branches[0]).contains("sum(\"t0\".\"budget\") as \"v0\"")
                .contains("from \"ops\".\"work_order\" as \"t0\" where exists (select 1 from \"ops\".\"receivable\"");
        assertThat(branches[1]).contains("where \"t1\".\"status\" = :p0 group by 1");
    }

    @Test
    void filtersOnAnOuterJoinedFactThatKeepEmptyValuesAreJoinedAndWarned() {
        Compiled c = compile(query(List.of("state"), List.of("receivable", "payable"),
                List.of(new Filter("receivable_status", Operator.NEQ, List.of("VOID")))));
        assertThat(c.sql()).doesNotContain("exists");
        assertThat(c.warnings()).singleElement().satisfies(w -> assertThat(w).contains("'payable' may be overstated")
                .contains("'r'"));

        receivableJoin = JoinType.INNER;
        Compiled inner = compile(query(List.of("state"), List.of("receivable", "payable"),
                List.of(new Filter("receivable_status", Operator.NEQ, List.of("VOID")))));
        assertThat(inner.warnings()).as("an inner join drops the work orders without receivables anyway").isEmpty();
        assertThat(inner.sql()).contains("exists (select 1 from \"ops\".\"receivable\"");

        mask("r", "status");
        Compiled masked = compile(query(List.of("state"), List.of("receivable", "payable"),
                List.of(eq("receivable_status", "x"))));
        assertThat(masked.sql()).contains("exists (select 1 from \"ops\".\"receivable\"");
    }

    @Test
    void aFilterAcrossBothFactsIsJoinedAndWarned() {
        Compiled c = compile(new QueryDefinition(7L, List.of(new Dimension("state", null)), List.of(
                new Measure("receivable", null), new Measure("payable", null)),
                List.of(new Filter("bigger", Operator.EQ, List.of(true))), List.of(), null,
                List.of(new CalculatedField("bigger", "[receivable] > [payable]", null, null)), null, null));
        assertThat(c.warnings()).hasSize(2);
        assertThat(c.sql()).doesNotContain("exists");
    }

    @Test
    void aFormulaMixingFactsIsComputedFromTheCombinedParts() {
        Compiled c = compile(new QueryDefinition(7L, List.of(new Dimension("state", null)), List.of(
                new Measure("margin", null)), List.of(), List.of(), null,
                List.of(new CalculatedField("margin", "SUM([receivable]) - SUM([payable]) + COUNT()", null, null)),
                null, null));
        assertThat(c.warnings()).isEmpty();
        assertThat(c.sql()).contains("((max(\"u\".\"v0\") - max(\"u\".\"v1\")) + coalesce(max(\"u\".\"v2\"), "
                + "0)) as \"a1\"")
                .contains("sum(\"t1\".\"amount\") as \"v0\"").contains("sum(\"t2\".\"amount\") as \"v1\"")
                .contains("count(*) as \"v2\"");
    }

    @Test
    void havingTopNAndModifiersRunOnTheCombinedRows() {
        QueryDefinition q = new QueryDefinition(7L, List.of(new Dimension("state", null)), List.of(
                new Measure("receivable", null),
                new Measure("receivable", null, new Modifier(ModifierType.PERCENT_OF_TOTAL, null, null, null, null))),
                List.of(), List.of(), null, null,
                List.of(new HavingFilter("payable", Aggregation.SUM, Operator.GT, List.of(0))),
                new TopN("payable", Aggregation.SUM, 3, null, null, true));
        Compiled c = compile(q);
        assertThat(c.warnings()).singleElement().satisfies(w -> assertThat(w).contains("Others row"));
        assertThat(c.sql()).contains(") as \"u\" group by \"u\".\"a0\" having max(\"u\".\"v1\") > :p")
                .contains("sum(\"x\".\"a1\") over ()")
                .contains("row_number() over (order by \"x\".\"a2\" desc nulls last");
        assertThat(c.columns()).extracting(QueryCompiler.ResultColumn::name)
                .containsExactly("state", "receivable__sum", "receivable__sum__percent_of_total");
    }

    @Test
    void lookBackAggregatesAreSplitToo() {
        QueryDefinition q = new QueryDefinition(7L, List.of(new Dimension("opened_on", TimeGrain.MONTH)), List.of(
                new Measure("receivable", null),
                new Measure("payable", null, new Modifier(ModifierType.PREVIOUS_PERIOD_VALUE, null, null, null,
                        null))),
                List.of(new Filter("opened_on", Operator.GTE, List.of("2026-01-01"))), List.of(), null);
        Compiled c = compile(q);
        assertThat(c.sql()).contains("\"e0\" as (select \"u\".\"a0\"");
        assertThat(c.sql().split(" union all ")).hasSize(3);
    }

    @Test
    void everyEngineGetsItsOwnSql() {
        QueryDefinition q = query(List.of("state"), List.of("receivable", "payable"), List.of(eq("status", "X")));
        assertThat(compile(q, MySqlDialect.INSTANCE).sql()).contains(") as `u` group by `u`.`a0`")
                .contains("sum(`t1`.`amount`) as `v0`, null as `v1`");
        assertThat(compile(q, SqlServerDialect.INSTANCE).sql())
                .contains("where [t0].[status] = :p0 group by [t0].[state] union all")
                .contains(") as [u] group by [u].[a0]");
    }

    @Test
    void withAFullJoinTheMeasuresStayInOneStatementWithAWarning() {
        payableJoin = JoinType.FULL;
        Compiled c = compile(query(List.of("state"), List.of("receivable", "payable"), List.of()));
        assertThat(c.sql()).doesNotContain("union all").contains("full join");
        assertThat(c.warnings()).anySatisfy(w -> assertThat(w).contains("FULL join"))
                .anySatisfy(w -> assertThat(w).contains("'receivable' may be overstated"));
    }

    @Test
    void newEnginesGetTheirOwnUnionAll() {
        QueryDefinition q = query(List.of("state"), List.of("receivable", "payable"), List.of(eq("status", "X")));
        assertThat(compile(q, OracleDialect.INSTANCE).sql()).isEqualTo("with \"q1\" as (select \"u\".\"a0\" as "
                + "\"a0\", max(\"u\".\"v0\") as \"a1\", max(\"u\".\"v1\") as \"a2\" from (select \"t0\".\"state\" "
                + "as \"a0\", sum(\"t1\".\"amount\") as \"v0\", null as \"v1\" from \"ops\".\"work_order\" \"t0\" "
                + "left join \"ops\".\"receivable\" \"t1\" on \"t0\".\"id\" = \"t1\".\"work_order_id\" where "
                + "\"t0\".\"status\" = :p0 group by \"t0\".\"state\" union all select \"t0\".\"state\" as \"a0\", null "
                + "as \"v0\", sum(\"t2\".\"amount\") as \"v1\" from \"ops\".\"work_order\" \"t0\" left join "
                + "\"ops\".\"payable\" \"t2\" on \"t0\".\"id\" = \"t2\".\"work_order_id\" where \"t0\".\"status\" = "
                + ":p0 group by \"t0\".\"state\") \"u\" group by \"u\".\"a0\") select \"x\".\"a0\" as \"c0\", "
                + "\"x\".\"a1\" as \"c1\", \"x\".\"a2\" as \"c2\" from \"q1\" \"x\" order by \"x\".\"a0\" asc nulls "
                + "last fetch first :limit rows only");
        for (SqlDialect d : List.of(SnowflakeDialect.INSTANCE, RedshiftDialect.INSTANCE, TrinoDialect.INSTANCE)) {
            assertThat(compile(q, d).sql()).as(d.name())
                    .contains("where \"t0\".\"status\" = :p0 group by 1 union all select \"t0\".\"state\"")
                    .contains(") as \"u\" group by \"u\".\"a0\"").endsWith(" limit :limit");
        }
        assertThat(compile(q, BigQueryDialect.INSTANCE).sql()).contains(") as `u` group by `u`.`a0`");
    }
}
