package com.easybi.query;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Cardinality;
import com.easybi.dataset.DatasetModel.DataKind;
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
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Direction;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.Sort;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SQL compilation of report queries. Dataset: orders (base) LEFT JOIN customer (many-to-one), INNER JOIN order_line
 * (one-to-many), and product below order_line (inner, many-to-one).
 */
class QueryCompilerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 5, 14);

    private Map<String, TableAccessPlan> plans;
    private JoinType customerJoin;

    @BeforeEach
    void openPlans() {
        customerJoin = JoinType.LEFT;
        plans = new HashMap<>();
        plans.put("o", plan("sales", "sales_order", List.of(), "id:bigint", "customer_id:bigint", "order_date:date",
                "total_amount:numeric(12,2)", "status:text"));
        plans.put("c", plan("sales", "customer", List.of(), "id:bigint", "full_name:text", "region:text"));
        plans.put("l", plan("sales", "order_line", List.of(), "order_id:bigint", "product_id:bigint",
                "quantity:integer"));
        plans.put("p", plan("inventory", "product", List.of(), "id:bigint", "product_name:text"));
    }

    private Dataset dataset() {
        List<DatasetTable> tables = List.of(
                new DatasetTable("o", 1, "sales", "sales_order", true, null, null, null, null, null, List.of()),
                new DatasetTable("c", 2, "sales", "customer", true, "o", customerJoin, Cardinality.MANY_TO_ONE,
                        Relationship.FOREIGN_KEY, "fk_c", List.of(new JoinColumn("customer_id", "id"))),
                new DatasetTable("l", 3, "sales", "order_line", true, "o", JoinType.INNER, Cardinality.ONE_TO_MANY,
                        Relationship.FOREIGN_KEY, "fk_l", List.of(new JoinColumn("id", "order_id"))),
                new DatasetTable("p", 4, "inventory", "product", true, "l", JoinType.INNER, Cardinality.MANY_TO_ONE,
                        Relationship.FOREIGN_KEY, "fk_p", List.of(new JoinColumn("product_id", "id"))));
        List<DatasetField> fields = List.of(
                field("order_id", "o", "id", FieldRole.DIMENSION, Aggregation.NONE, "bigint"),
                field("order_date", "o", "order_date", FieldRole.DIMENSION, Aggregation.NONE, "date"),
                field("total_amount", "o", "total_amount", FieldRole.MEASURE, Aggregation.SUM, "numeric(12,2)"),
                field("status", "o", "status", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("customer_id", "c", "id", FieldRole.MEASURE, Aggregation.COUNT, "bigint"),
                field("customer_name", "c", "full_name", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("region", "c", "region", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("quantity", "l", "quantity", FieldRole.MEASURE, Aggregation.SUM, "integer"),
                field("product_name", "p", "product_name", FieldRole.DIMENSION, Aggregation.NONE, "text"));
        return new Dataset(7, 1, "Orders", null, Status.PUBLISHED, 1, tables, fields, "a", null, "a", null, null,
                null);
    }

    private static DatasetField field(String name, String alias, String column, FieldRole role, Aggregation agg,
                                      String type) {
        return new DatasetField(name, alias, column, name, null, role, agg, FieldFormat.NUMBER, type);
    }

    private static TableAccessPlan plan(String schema, String table, List<RowFilter> filters, String... columns) {
        List<PlannedColumn> planned = new ArrayList<>();
        for (String c : columns) {
            String[] parts = c.split(":");
            planned.add(new PlannedColumn(parts[0], parts[1], null));
        }
        return new TableAccessPlan(1, schema, table, planned, List.of(), filters, false, null);
    }

    private void restrict(String alias, String column, String... values) {
        TableAccessPlan p = plans.get(alias);
        plans.put(alias, new TableAccessPlan(p.tableId(), p.schema(), p.table(), p.columns(), p.hiddenColumns(),
                List.of(new RowFilter(column, "region", List.of(values))), false, null));
    }

    private void noRows(String alias) {
        TableAccessPlan p = plans.get(alias);
        plans.put(alias, new TableAccessPlan(p.tableId(), p.schema(), p.table(), p.columns(), p.hiddenColumns(),
                p.rowFilters(), true, "You have no 'region' value, which this table requires"));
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

    private Compiled compile(QueryDefinition q) {
        return QueryCompiler.compile(dataset(), plans, q, TODAY);
    }

    private static QueryDefinition query(List<Dimension> dims, List<Measure> measures, List<Filter> filters) {
        return new QueryDefinition(7L, dims, measures, filters, List.of(), null);
    }

    private static Dimension dim(String field) {
        return new Dimension(field, null);
    }

    private static Measure sum(String field) {
        return new Measure(field, null);
    }

    private static ApiException error(Runnable call) {
        try {
            call.run();
        } catch (ApiException e) {
            return e;
        }
        throw new AssertionError("expected an ApiException");
    }

    // ---- shape and joins ----------------------------------------------------------------------------------------

    @Test
    void aBaseOnlyQueryJoinsNothing() {
        Compiled c = compile(query(List.of(dim("status")), List.of(sum("total_amount")), List.of()));

        assertThat(c.sql()).isEqualTo("select \"t0\".\"status\" as \"c0\", sum(\"t0\".\"total_amount\") as \"c1\""
                + " from \"sales\".\"sales_order\" as \"t0\" group by 1 order by \"c0\" asc nulls last limit :limit");
        assertThat(c.params()).containsExactly(Map.entry("limit", 501));
        assertThat(c.limit()).isEqualTo(500);
        assertThat(c.joinedAliases()).containsExactly("o");
        assertThat(c.columns()).extracting(QueryCompiler.ResultColumn::name)
                .containsExactly("status", "total_amount__sum");
        assertThat(c.columns().get(1).label()).isEqualTo("total_amount");
        assertThat(c.columns().get(1).dataType()).isEqualTo(DataKind.NUMBER);
        assertThat(c.warnings()).isEmpty();
    }

    @Test
    void onlyTheTablesAQueryNeedsAreJoined() {
        Compiled c = compile(query(List.of(dim("customer_name")), List.of(sum("total_amount")), List.of()));
        assertThat(c.joinedAliases()).containsExactlyInAnyOrder("o", "c");
        assertThat(c.sql()).contains("from \"sales\".\"sales_order\" as \"t0\" left join \"sales\".\"customer\" as "
                + "\"t1\" on \"t0\".\"customer_id\" = \"t1\".\"id\"").doesNotContain("order_line", "product");

        Compiled filtered = compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("product_name", Operator.EQ, List.of("Widget")))));
        assertThat(filtered.joinedAliases()).as("a filter needs its table and the path to it")
                .containsExactlyInAnyOrder("o", "l", "p");
    }

    @Test
    void joinsBelowAJoinAreNestedSoAnInnerJoinCannotCutTheOuterSide() {
        Compiled c = compile(query(List.of(dim("product_name")), List.of(new Measure(null, null)), List.of()));
        assertThat(c.sql()).contains("from \"sales\".\"sales_order\" as \"t0\" join (\"sales\".\"order_line\" as \"t2\""
                + " join \"inventory\".\"product\" as \"t3\" on \"t2\".\"product_id\" = \"t3\".\"id\")"
                + " on \"t0\".\"id\" = \"t2\".\"order_id\"");
        assertThat(c.sql()).startsWith("select \"t3\".\"product_name\" as \"c0\", count(*) as \"c1\"");
        assertThat(c.columns().get(1).name()).isEqualTo("row_count");
    }

    @Test
    void dimensionsOnlyGiveDistinctCombinationsAndMeasuresOnlyOneRow() {
        Compiled distinct = compile(query(List.of(dim("status"), dim("order_date")), List.of(), List.of()));
        assertThat(distinct.sql()).contains("group by 1, 2 order by \"c0\" asc nulls last, \"c1\" asc nulls last");

        Compiled total = compile(query(List.of(), List.of(sum("total_amount")), List.of()));
        assertThat(total.sql()).doesNotContain("group by").doesNotContain("order by");
    }

    @Test
    void shapeIsValidated() {
        assertThat(error(() -> compile(query(List.of(), List.of(), List.of()))).status())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error(() -> compile(new QueryDefinition(7L, List.of(dim("status")), null, null, null, 10_001)))
                .getMessage()).contains("10000");
        assertThat(error(() -> compile(new QueryDefinition(7L, List.of(dim("status")), null, null, null, 0)))
                .getMessage()).contains("limit");
        assertThat(error(() -> compile(query(List.of(dim("status"), dim("status")), List.of(), List.of())))
                .getMessage()).contains("twice");
        assertThat(error(() -> compile(query(List.of(dim("nope")), List.of(), List.of()))).getMessage())
                .contains("no field 'nope'");
        assertThat(error(() -> compile(query(List.of(), List.of(new Measure(null, Aggregation.SUM)), List.of())))
                .getMessage()).contains("only COUNT");
        assertThat(error(() -> compile(query(List.of(), List.of(new Measure("status", Aggregation.SUM)), List.of())))
                .getMessage()).contains("SUM cannot be applied");
        assertThat(compile(new QueryDefinition(7L, List.of(dim("status")), null, null, null, 10_000)).limit())
                .isEqualTo(10_000);
    }

    @Test
    void sortingUsesQueryColumnsByFieldOrColumnName() {
        QueryDefinition q = new QueryDefinition(7L, List.of(dim("status")),
                List.of(sum("total_amount"), new Measure("total_amount", Aggregation.AVG)), List.of(),
                List.of(new Sort("total_amount__avg", Direction.DESC), new Sort("status", null)), 10);
        Compiled c = compile(q);
        assertThat(c.sql()).contains("order by \"c2\" desc nulls last, \"c0\" asc nulls last limit :limit");
        assertThat(c.columns().get(2).label()).isEqualTo("Avg of total_amount");
        assertThat(c.params()).containsEntry("limit", 11);

        assertThat(error(() -> compile(new QueryDefinition(7L, List.of(dim("status")), null, null,
                List.of(new Sort("region", Direction.ASC)), null))).getMessage())
                .contains("not a dimension or measure");
    }

    // ---- filters ------------------------------------------------------------------------------------------------

    @Test
    void everyFilterOperatorBindsItsValues() {
        Map<Operator, List<Object>> cases = new java.util.LinkedHashMap<>();
        cases.put(Operator.EQ, List.of("OPEN"));
        cases.put(Operator.NEQ, List.of("OPEN"));
        cases.put(Operator.GT, List.of("A"));
        cases.put(Operator.GTE, List.of("A"));
        cases.put(Operator.LT, List.of("A"));
        cases.put(Operator.LTE, List.of("A"));
        cases.put(Operator.IN, List.of("OPEN", "COMPLETED"));
        cases.put(Operator.NOT_IN, List.of("OPEN"));
        cases.put(Operator.BETWEEN, List.of("A", "M"));
        cases.put(Operator.CONTAINS, List.of("pe%n_"));
        cases.put(Operator.STARTS_WITH, List.of("OP"));
        cases.put(Operator.IS_NULL, List.of());
        cases.put(Operator.IS_NOT_NULL, List.of());
        Map<Operator, String> expected = Map.ofEntries(
                Map.entry(Operator.EQ, "\"t0\".\"status\" = :p0"),
                Map.entry(Operator.NEQ, "\"t0\".\"status\" is distinct from :p0"),
                Map.entry(Operator.GT, "\"t0\".\"status\" > :p0"),
                Map.entry(Operator.GTE, "\"t0\".\"status\" >= :p0"),
                Map.entry(Operator.LT, "\"t0\".\"status\" < :p0"),
                Map.entry(Operator.LTE, "\"t0\".\"status\" <= :p0"),
                Map.entry(Operator.IN, "\"t0\".\"status\" in (:p0)"),
                Map.entry(Operator.NOT_IN, "(\"t0\".\"status\" is null or \"t0\".\"status\" not in (:p0))"),
                Map.entry(Operator.BETWEEN, "\"t0\".\"status\" between :p0 and :p1"),
                Map.entry(Operator.CONTAINS, "cast(\"t0\".\"status\" as text) ilike :p0 escape '\\'"),
                Map.entry(Operator.STARTS_WITH, "cast(\"t0\".\"status\" as text) ilike :p0 escape '\\'"),
                Map.entry(Operator.IS_NULL, "\"t0\".\"status\" is null"),
                Map.entry(Operator.IS_NOT_NULL, "\"t0\".\"status\" is not null"));
        cases.forEach((operator, values) -> {
            Compiled c = compile(query(List.of(dim("order_id")), List.of(),
                    List.of(new Filter("status", operator, values))));
            assertThat(c.sql()).as(operator.name()).contains(" where " + expected.get(operator) + " group by");
        });

        assertThat(compile(query(List.of(dim("order_id")), List.of(),
                List.of(new Filter("status", Operator.IN, List.of("OPEN", "COMPLETED"))))).params())
                .containsEntry("p0", List.of("OPEN", "COMPLETED"));
        assertThat(compile(query(List.of(dim("order_id")), List.of(),
                List.of(new Filter("status", Operator.CONTAINS, List.of("pe%n_"))))).params())
                .as("LIKE wildcards in values are literal").containsEntry("p0", "%pe\\%n\\_%");
        assertThat(compile(query(List.of(dim("order_id")), List.of(),
                List.of(new Filter("status", Operator.STARTS_WITH, List.of("OP"))))).params())
                .containsEntry("p0", "OP%");
    }

    @Test
    void filterValuesAreCheckedAndSentAsText() {
        Compiled c = compile(query(List.of(dim("status")), List.of(), List.of(
                new Filter("total_amount", Operator.BETWEEN, List.of(10, 99.5)),
                new Filter("order_id", Operator.IN, List.of(1L, new java.math.BigDecimal("2"))),
                new Filter("status", Operator.NEQ, List.of(true)))));
        assertThat(c.params()).containsEntry("p0", "10").containsEntry("p1", "99.5")
                .containsEntry("p2", List.of("1", "2")).containsEntry("p3", "true");
        assertThat(c.sql()).contains("\"t0\".\"total_amount\" between :p0 and :p1 and \"t0\".\"id\" in (:p2) and");

        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("status", Operator.EQ, List.of()))))).getMessage()).contains("exactly one value");
        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("status", Operator.BETWEEN, List.of("a")))))).getMessage()).contains("two values");
        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("status", Operator.IS_NULL, List.of("a")))))).getMessage()).contains("no values");
        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("status", Operator.EQ, java.util.Arrays.asList((Object) null))))))
                .getMessage()).contains("IS_NULL");
        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("status", Operator.EQ, List.of(Map.of("a", 1))))))).getMessage())
                .contains("text, numbers or true/false");
        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("status", null, List.of("a")))))).getMessage()).contains("operator");
        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("status", Operator.EQ, List.of("x".repeat(1001))))))).getMessage())
                .contains("too long");
    }

    @Test
    void relativeDatesBecomeBoundDateRanges() {
        Compiled c = compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("order_date", Operator.RELATIVE_DATE, List.of("LAST_7_DAYS")))));
        assertThat(c.sql()).contains("(\"t0\".\"order_date\" >= :p0 and \"t0\".\"order_date\" < :p1)");
        assertThat(c.params()).containsEntry("p0", "2026-05-08").containsEntry("p1", "2026-05-15");

        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("order_date", Operator.RELATIVE_DATE, List.of("SOMETIME")))))).getMessage())
                .contains("Unknown relative date");
        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("status", Operator.RELATIVE_DATE, List.of("TODAY")))))).getMessage())
                .contains("date or timestamp");
    }

    @Test
    void timeGrainsTruncateDates() {
        for (TimeGrain grain : TimeGrain.values()) {
            String unit = grain.name().toLowerCase();
            Compiled c = compile(query(List.of(new Dimension("order_date", grain)), List.of(sum("total_amount")),
                    List.of()));
            assertThat(c.sql()).startsWith("select cast(date_trunc('" + unit + "', \"t0\".\"order_date\") as date) "
                    + "as \"c0\"");
            assertThat(c.columns().getFirst().name()).isEqualTo("order_date__" + unit);
            assertThat(c.columns().getFirst().dataType()).isEqualTo(DataKind.DATE);
            assertThat(c.columns().getFirst().timeGrain()).isEqualTo(grain);
        }
        assertThat(error(() -> compile(query(List.of(new Dimension("status", TimeGrain.MONTH)), List.of(),
                List.of()))).getMessage()).contains("time grain needs a date");
    }

    // ---- security -------------------------------------------------------------------------------------------

    @Test
    void baseRowSecurityGoesInWhereAndJoinedRowSecurityInTheJoin() {
        restrict("o", "status", "OPEN");
        restrict("c", "region", "NORTH");
        Compiled c = compile(query(List.of(dim("customer_name")), List.of(sum("total_amount")),
                List.of(new Filter("status", Operator.EQ, List.of("OPEN")))));
        assertThat(c.sql()).contains("left join \"sales\".\"customer\" as \"t1\" on \"t0\".\"customer_id\" = "
                + "\"t1\".\"id\" and (\"t1\".\"region\" in (:rls1))");
        assertThat(c.sql()).contains(" where (\"t0\".\"status\" in (:rls2)) and \"t0\".\"status\" = :p0 group by");
        assertThat(c.params()).containsEntry("rls2", List.of("OPEN")).containsEntry("rls1", List.of("NORTH"));
        assertThat(c.security().rowFilters()).extracting(QueryCompiler.AppliedRowFilter::table)
                .containsExactly("sales.sales_order", "sales.customer");
        assertThat(c.security().rowFilters().get(1).allowedValues()).containsExactly("NORTH");
        assertThat(c.security().noRows()).isFalse();
    }

    @Test
    void anUnneededInnerJoinedRestrictedTableStillRestrictsAsASemiJoin() {
        customerJoin = JoinType.INNER;
        restrict("c", "region", "NORTH");
        Compiled c = compile(query(List.of(dim("status")), List.of(sum("total_amount")), List.of()));
        assertThat(c.joinedAliases()).containsExactly("o");
        assertThat(c.sql()).contains(" from \"sales\".\"sales_order\" as \"t0\" where exists (select 1 from "
                + "\"sales\".\"customer\" as \"t1\" where \"t0\".\"customer_id\" = \"t1\".\"id\" and "
                + "(\"t1\".\"region\" in (:rls0))) group by 1");
        assertThat(c.warnings()).as("a semi-join adds no fan-out").isEmpty();

        customerJoin = JoinType.LEFT;
        Compiled outer = compile(query(List.of(dim("status")), List.of(sum("total_amount")), List.of()));
        assertThat(outer.sql()).as("an outer join never restricted the base").doesNotContain("exists", "customer");
    }

    @Test
    void semiJoinsReachRestrictedTablesDeeperDown() {
        restrict("p", "product_name", "Widget");
        Compiled c = compile(query(List.of(dim("status")), List.of(), List.of()));
        assertThat(c.sql()).contains("where exists (select 1 from \"sales\".\"order_line\" as \"t2\" where "
                + "\"t0\".\"id\" = \"t2\".\"order_id\" and exists (select 1 from \"inventory\".\"product\" as \"t3\" "
                + "where \"t2\".\"product_id\" = \"t3\".\"id\" and (\"t3\".\"product_name\" in (:rls0))))");
        assertThat(c.security().rowFilters()).extracting(QueryCompiler.AppliedRowFilter::table)
                .contains("inventory.product");

        Compiled joined = compile(query(List.of(dim("product_name")), List.of(), List.of()));
        assertThat(joined.sql()).as("once needed, the restriction sits in the product join")
                .contains("join \"inventory\".\"product\" as \"t3\" on \"t2\".\"product_id\" = \"t3\".\"id\" and "
                        + "(\"t3\".\"product_name\" in (:rls0))").doesNotContain("exists");
    }

    @Test
    void noRowsOnTheBaseOrAnInnerJoinMeansNothingRuns() {
        noRows("o");
        Compiled base = compile(query(List.of(dim("status")), List.of(), List.of()));
        assertThat(base.sql()).isNull();
        assertThat(base.security().noRows()).isTrue();
        assertThat(base.security().noRowsReason()).contains("region").contains("sales.sales_order");
        openPlans();

        noRows("p");
        Compiled inner = compile(query(List.of(dim("status")), List.of(), List.of()));
        assertThat(inner.sql()).as("product is inner-joined below order_line").isNull();
        openPlans();

        noRows("c");
        Compiled outer = compile(query(List.of(dim("customer_name")), List.of(sum("total_amount")), List.of()));
        assertThat(outer.sql()).contains("on \"t0\".\"customer_id\" = \"t1\".\"id\" and false");
        assertThat(outer.security().noRows()).isFalse();
        assertThat(outer.warnings()).anySatisfy(w -> assertThat(w).contains("sales.customer").contains("empty"));
    }

    @Test
    void hiddenFieldsCannotBeUsedAnywhere() {
        columnPolicy("c", "full_name", ColumnAction.HIDE);
        for (QueryDefinition q : List.of(
                query(List.of(dim("customer_name")), List.of(), List.of()),
                query(List.of(), List.of(new Measure("customer_name", Aggregation.COUNT)), List.of()),
                query(List.of(dim("status")), List.of(),
                        List.of(new Filter("customer_name", Operator.IS_NULL, List.of()))))) {
            ApiException e = error(() -> compile(q));
            assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(e.getMessage()).isEqualTo("You do not have access to field 'customer_name'");
        }
    }

    @Test
    void maskedFieldsShowMaskedAndCanOnlyBeCounted() {
        columnPolicy("c", "full_name", ColumnAction.MASK_FULL);
        Compiled dim = compile(query(List.of(dim("customer_name")), List.of(), List.of(
                new Filter("customer_name", Operator.STARTS_WITH, List.of("Ac")))));
        assertThat(dim.sql()).startsWith("select case when \"t1\".\"full_name\" is null then null else '••••' end as "
                + "\"c0\"");
        assertThat(dim.sql()).as("filters compare the masked value, so they cannot probe the real one")
                .contains("where cast(case when \"t1\".\"full_name\" is null then null else '••••' end as text) ilike");
        assertThat(dim.columns().getFirst().masked()).isTrue();
        assertThat(dim.columns().getFirst().dataType()).isEqualTo(DataKind.TEXT);
        assertThat(dim.security().maskedFields()).containsExactly("customer_name");

        Compiled counted = compile(query(List.of(), List.of(new Measure("customer_name",
                Aggregation.COUNT_DISTINCT)), List.of()));
        assertThat(counted.sql()).contains("count(distinct \"t1\".\"full_name\")");

        ApiException min = error(() -> compile(query(List.of(), List.of(new Measure("customer_name",
                Aggregation.MIN)), List.of())));
        assertThat(min.status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(min.getMessage()).contains("only be counted");

        columnPolicy("o", "order_date", ColumnAction.MASK_FULL);
        assertThat(error(() -> compile(query(List.of(new Dimension("order_date", TimeGrain.YEAR)), List.of(),
                List.of()))).status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(error(() -> compile(query(List.of(dim("status")), List.of(),
                List.of(new Filter("order_date", Operator.RELATIVE_DATE, List.of("TODAY")))))).status())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void joinsOverHiddenOrMaskedKeysAreRefused() {
        columnPolicy("o", "customer_id", ColumnAction.MASK_LAST4);
        ApiException e = error(() -> compile(query(List.of(dim("customer_name")), List.of(), List.of())));
        assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(e.getMessage()).contains("sales.sales_order.customer_id").contains("masked");
        assertThat(compile(query(List.of(dim("status")), List.of(), List.of())).sql())
                .as("queries that do not need the join still run").isNotNull();
    }

    // ---- fan-out --------------------------------------------------------------------------------------------

    @Test
    void measuresRepeatedByAOneToManyJoinAreFlagged() {
        Compiled inflated = compile(query(List.of(dim("product_name")), List.of(sum("total_amount")), List.of()));
        assertThat(inflated.warnings()).singleElement().satisfies(w -> assertThat(w)
                .contains("'total_amount' may be overstated").contains("'o'").contains("'l'"));

        Compiled safe = compile(query(List.of(dim("product_name")), List.of(sum("quantity"),
                new Measure("order_id", Aggregation.COUNT_DISTINCT), new Measure("total_amount", Aggregation.MAX)),
                List.of()));
        assertThat(safe.warnings()).as("many side, distinct counts and MIN/MAX are exact").isEmpty();

        Compiled oneSide = compile(query(List.of(dim("status")), List.of(new Measure("customer_id",
                Aggregation.COUNT)), List.of()));
        assertThat(oneSide.warnings()).as("customers repeat once per order")
                .anySatisfy(w -> assertThat(w).contains("each row of 'c'"));

        Compiled rows = compile(query(List.of(dim("product_name")), List.of(new Measure(null, null)), List.of()));
        assertThat(rows.warnings()).singleElement().satisfies(w -> assertThat(w).contains("Row Count"));
    }

    // ---- injection ------------------------------------------------------------------------------------------

    @Test
    void namesAndValuesCannotInjectSql() {
        String evil = "status\"; drop table sales.customer; --";
        assertThat(error(() -> compile(query(List.of(dim(evil)), List.of(), List.of()))).status())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(error(() -> compile(new QueryDefinition(7L, List.of(dim("status")), null, null,
                List.of(new Sort(evil, Direction.ASC)), null))).status()).isEqualTo(HttpStatus.BAD_REQUEST);

        Compiled c = compile(query(List.of(dim("status")), List.of(), List.of(
                new Filter("status", Operator.EQ, List.of("x' or '1'='1")),
                new Filter("status", Operator.CONTAINS, List.of("'; drop table t; --")))));
        assertThat(c.sql()).doesNotContain("drop", "'1'='1");
        assertThat(c.params()).containsValue("x' or '1'='1");
    }
}
