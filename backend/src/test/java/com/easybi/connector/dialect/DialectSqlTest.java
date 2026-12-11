package com.easybi.connector.dialect;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.access.SecuredQueryBuilder;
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
import com.easybi.query.QueryCompiler;
import com.easybi.query.QueryCompiler.Compiled;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.TimeGrain;
import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.DataKind;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The SQL each dialect generates for the same secured query: security must be identical on every engine. */
class DialectSqlTest {
    static final LocalDate TODAY = LocalDate.of(2026, 5, 14);

    static Dataset dataset() {
        List<DatasetTable> tables = List.of(
                new DatasetTable("o", 1, "sales", "sales_order", true, null, null, null, null, null, List.of()),
                new DatasetTable("c", 2, "sales", "customer", true, "o", JoinType.LEFT, Cardinality.MANY_TO_ONE,
                        Relationship.FOREIGN_KEY, "fk_c", List.of(new JoinColumn("customer_id", "id"))));
        List<DatasetField> fields = List.of(
                field("order_date", "o", "order_date", FieldRole.DIMENSION, Aggregation.NONE, "date"),
                field("total_amount", "o", "total_amount", FieldRole.MEASURE, Aggregation.SUM, "numeric(12,2)"),
                field("quantity", "o", "quantity", FieldRole.MEASURE, Aggregation.AVG, "int"),
                field("paid", "o", "paid", FieldRole.DIMENSION, Aggregation.NONE, "bit"),
                field("status", "o", "status", FieldRole.DIMENSION, Aggregation.NONE, "varchar(20)"),
                field("region", "c", "region", FieldRole.DIMENSION, Aggregation.NONE, "varchar(20)"),
                field("email", "c", "email", FieldRole.DIMENSION, Aggregation.NONE, "varchar(100)"));
        return new Dataset(7, 1, "Orders", null, Status.PUBLISHED, 1, tables, fields, "a", null, "a", null, null,
                null);
    }

    static DatasetField field(String name, String alias, String column, FieldRole role, Aggregation agg, String type) {
        return new DatasetField(name, alias, column, name, null, role, agg, FieldFormat.NUMBER, type);
    }

    static Map<String, TableAccessPlan> plans() {
        Map<String, TableAccessPlan> plans = new HashMap<>();
        plans.put("o", new TableAccessPlan(1, "sales", "sales_order", List.of(new PlannedColumn("order_date", "date", null),
                new PlannedColumn("customer_id", "int", null), new PlannedColumn("total_amount", "numeric(12,2)", null),
                new PlannedColumn("quantity", "int", null), new PlannedColumn("paid", "bit", null),
                new PlannedColumn("status", "varchar(20)", null)), List.of(),
                List.of(new RowFilter("status", "status", List.of("OPEN"))), false, null));
        plans.put("c", new TableAccessPlan(2, "sales", "customer", List.of(new PlannedColumn("id", "int", null),
                new PlannedColumn("region", "varchar(20)", null),
                new PlannedColumn("email", "varchar(100)", ColumnAction.MASK_LAST4)), List.of("ssn"),
                List.of(new RowFilter("region", "region", List.of("NORTH"))), false, null));
        return plans;
    }

    private static QueryDefinition fullQuery() {
        return new QueryDefinition(7L, List.of(new Dimension("order_date", TimeGrain.MONTH), new Dimension("region",
                null), new Dimension("email", null)),
                List.of(new Measure("total_amount", null), new Measure("quantity", null)),
                List.of(new Filter("status", Operator.CONTAINS, List.of("o_%")),
                        new Filter("paid", Operator.EQ, List.of(true)),
                        new Filter("total_amount", Operator.GT, List.of(10)),
                        new Filter("order_date", Operator.RELATIVE_DATE, List.of("LAST_30_DAYS"))),
                List.of(), 100);
    }

    private static Compiled compile(QueryDefinition q, SqlDialect d) {
        return QueryCompiler.compile(dataset(), plans(), q, TODAY, d);
    }

    private static final String MYSQL_MASK = "case when `t1`.`email` is null then null when char_length(cast("
            + "`t1`.`email` as char)) <= 4 then repeat('•', char_length(cast(`t1`.`email` as char))) else "
            + "concat(repeat('•', char_length(cast(`t1`.`email` as char)) - 4), right(cast(`t1`.`email` as "
            + "char), 4)) end";
    private static final String MSSQL_MASK = "case when [t1].[email] is null then null when len(cast([t1].[email] "
            + "as nvarchar(4000))) <= 4 then replicate(N'•', len(cast([t1].[email] as nvarchar(4000)))) else "
            + "replicate(N'•', len(cast([t1].[email] as nvarchar(4000))) - 4) + right(cast([t1].[email] as "
            + "nvarchar(4000)), 4) end";

    @Test
    void mysqlQueryKeepsRowAndColumnSecurity() {
        Compiled c = compile(fullQuery(), MySqlDialect.INSTANCE);
        assertThat(c.sql()).isEqualTo("select * from (select date_sub(date(`t0`.`order_date`), interval "
                + "(dayofmonth(`t0`.`order_date`) - 1) day) as `c0`, `t1`.`region` as `c1`, " + MYSQL_MASK
                + " as `c2`, sum(`t0`.`total_amount`) as `c3`, avg(`t0`.`quantity`) as `c4` from `sales`."
                + "`sales_order` as `t0` left join `sales`.`customer` as `t1` on `t0`.`customer_id` = `t1`.`id` and "
                + "(`t1`.`region` in (:rls5)) where (`t0`.`status` in (:rls6)) and lower(cast(`t0`.`status` as "
                + "char)) like lower(:p0) escape '!' and `t0`.`paid` = :p1 and `t0`.`total_amount` > :p2 and "
                + "(`t0`.`order_date` >= :p3 and `t0`.`order_date` < :p4) group by 1, 2, 3) `q` order by case when "
                + "`c0` is null then 1 else 0 end, `c0` asc, case when `c1` is null then 1 else 0 end, `c1` asc, "
                + "case when `c2` is null then 1 else 0 end, `c2` asc limit :limit");
        assertThat(c.params()).containsEntry("p0", "%o!_!%%").containsEntry("p1", true)
                .containsEntry("p2", new BigDecimal("10")).containsEntry("p3", LocalDate.of(2026, 4, 15))
                .containsEntry("p4", LocalDate.of(2026, 5, 15)).containsEntry("rls5", List.of("NORTH"))
                .containsEntry("rls6", List.of("OPEN")).containsEntry("limit", 101);
    }

    @Test
    void sqlServerQueryUsesTopBracketsAndRepeatedGroupExpressions() {
        Compiled c = compile(fullQuery(), SqlServerDialect.INSTANCE);
        String month = "datefromparts(year([t0].[order_date]), month([t0].[order_date]), 1)";
        assertThat(c.sql()).isEqualTo("select top (:limit) * from (select " + month + " as [c0], [t1].[region] as "
                + "[c1], " + MSSQL_MASK + " as [c2], sum([t0].[total_amount]) as [c3], avg(cast([t0].[quantity] as "
                + "float)) as [c4] from [sales].[sales_order] as [t0] left join [sales].[customer] as [t1] on "
                + "[t0].[customer_id] = [t1].[id] and ([t1].[region] in (:rls5)) where ([t0].[status] in (:rls6)) "
                + "and lower(cast([t0].[status] as nvarchar(4000))) like lower(:p0) escape '!' and [t0].[paid] = "
                + ":p1 and [t0].[total_amount] > :p2 and ([t0].[order_date] >= :p3 and [t0].[order_date] < :p4) "
                + "group by " + month + ", [t1].[region], " + MSSQL_MASK + ") [q] order by case when [c0] is null "
                + "then 1 else 0 end, [c0] asc, case when [c1] is null then 1 else 0 end, [c1] asc, case when [c2] "
                + "is null then 1 else 0 end, [c2] asc");
        assertThat(c.params()).containsEntry("p1", true).containsEntry("p2", new BigDecimal("10"))
                .containsEntry("rls5", List.of("NORTH")).containsEntry("rls6", List.of("OPEN"))
                .containsEntry("limit", 101);
    }

    @Test
    void postgresOutputIsUnchanged() {
        Compiled c = compile(fullQuery(), PostgresDialect.INSTANCE);
        assertThat(c.sql()).startsWith("select cast(date_trunc('month', \"t0\".\"order_date\") as date) as \"c0\"")
                .contains("ilike :p0 escape '\\'").contains("left join \"sales\".\"customer\" as \"t1\" on "
                        + "\"t0\".\"customer_id\" = \"t1\".\"id\" and (\"t1\".\"region\" in (:rls5))")
                .endsWith("group by 1, 2, 3 order by \"c0\" asc nulls last, \"c1\" asc nulls last, \"c2\" asc "
                        + "nulls last limit :limit");
        assertThat(c.params()).containsEntry("p0", "%o\\_\\%%");
    }

    @Test
    void securedRowSelectionOnEveryDialect() {
        TableAccessPlan plan = plans().get("c");
        assertThat(SecuredQueryBuilder.selectRows(plan, 10, MySqlDialect.INSTANCE).sql())
                .startsWith("select `id` as `id`, `region` as `region`, case when `email` is null")
                .endsWith(" as `email` from `sales`.`customer` where (`region` in (:rls0)) limit :limit")
                .doesNotContain("ssn");
        assertThat(SecuredQueryBuilder.selectRows(plan, 10, SqlServerDialect.INSTANCE).sql())
                .startsWith("select top (:limit) [id] as [id], [region] as [region], case when [email] is null")
                .endsWith(" as [email] from [sales].[customer] where ([region] in (:rls0))")
                .doesNotContain("ssn");
        TableAccessPlan none = new TableAccessPlan(2, "sales", "customer", plan.columns(), List.of(), List.of(),
                true, "no value");
        assertThat(SecuredQueryBuilder.whereClause(none, "t", new HashMap<>(), SqlServerDialect.INSTANCE))
                .isEqualTo("1 = 0");
        assertThat(SecuredQueryBuilder.whereClause(none, "t", new HashMap<>(), MySqlDialect.INSTANCE))
                .isEqualTo("false");
        TableAccessPlan open = new TableAccessPlan(2, "sales", "customer", plan.columns(), List.of(), List.of(),
                false, null);
        assertThat(SecuredQueryBuilder.whereClause(open, "t", new HashMap<>(), SqlServerDialect.INSTANCE))
                .isEqualTo("1 = 1");
    }

    @Test
    void identifiersCannotBreakOutOfQuotes() {
        assertThat(MySqlDialect.INSTANCE.quote("a`; drop table x; --")).isEqualTo("`a``; drop table x; --`");
        assertThat(SqlServerDialect.INSTANCE.quote("a]; drop table x; --")).isEqualTo("[a]]; drop table x; --]");
        assertThatThrownBy(() -> MySqlDialect.INSTANCE.quote("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SqlServerDialect.INSTANCE.quote("a\0b"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void likePatternsEscapeWildcards() {
        assertThat(MySqlDialect.INSTANCE.escapeLike("50%_off!")).isEqualTo("50!%!_off!!");
        assertThat(SqlServerDialect.INSTANCE.escapeLike("[a]%")).isEqualTo("![a]!%");
        assertThat(PostgresDialect.INSTANCE.escapeLike("a%")).isEqualTo("a\\%");
    }

    @Test
    void timeGrains() {
        assertThat(MySqlDialect.INSTANCE.timeGrain(TimeGrain.DAY, "x")).isEqualTo("date(x)");
        assertThat(MySqlDialect.INSTANCE.timeGrain(TimeGrain.WEEK, "x"))
                .isEqualTo("date_sub(date(x), interval weekday(x) day)");
        assertThat(MySqlDialect.INSTANCE.timeGrain(TimeGrain.QUARTER, "x"))
                .isEqualTo("(makedate(year(x), 1) + interval (quarter(x) - 1) quarter)");
        assertThat(MySqlDialect.INSTANCE.timeGrain(TimeGrain.YEAR, "x")).isEqualTo("makedate(year(x), 1)");
        assertThat(SqlServerDialect.INSTANCE.timeGrain(TimeGrain.DAY, "x")).isEqualTo("cast(x as date)");
        assertThat(SqlServerDialect.INSTANCE.timeGrain(TimeGrain.WEEK, "x"))
                .isEqualTo("dateadd(day, -((datepart(weekday, x) + @@datefirst - 2) % 7), cast(x as date))");
        assertThat(SqlServerDialect.INSTANCE.timeGrain(TimeGrain.QUARTER, "x"))
                .isEqualTo("datefromparts(year(x), (datepart(quarter, x) - 1) * 3 + 1, 1)");
        assertThat(SqlServerDialect.INSTANCE.timeGrain(TimeGrain.YEAR, "x")).isEqualTo("datefromparts(year(x), 1, 1)");
    }

    @Test
    void valuesAreBoundTypedOrRejected() {
        assertThat(MySqlDialect.INSTANCE.bind("12.50", DataKind.NUMBER)).isEqualTo(new BigDecimal("12.50"));
        assertThat(SqlServerDialect.INSTANCE.bind("true", DataKind.BOOLEAN)).isEqualTo(true);
        assertThat(SqlServerDialect.INSTANCE.bind("abc", DataKind.TEXT)).isEqualTo("abc");
        assertThatThrownBy(() -> MySqlDialect.INSTANCE.bind("abc", DataKind.NUMBER))
                .isInstanceOf(ApiException.class).hasMessageContaining("does not match the type");
        Compiled c = compile(new QueryDefinition(7L, List.of(new Dimension("status", null)), List.of(),
                List.of(new Filter("total_amount", Operator.CONTAINS, List.of("1"))), List.of(), 10),
                MySqlDialect.INSTANCE);
        assertThat(c.params()).as("contains compares text").containsEntry("p0", "%1%");
        assertThatThrownBy(() -> compile(new QueryDefinition(7L, List.of(new Dimension("status", null)), List.of(),
                List.of(new Filter("total_amount", Operator.GT, List.of("lots"))), List.of(), 10),
                SqlServerDialect.INSTANCE)).isInstanceOf(ApiException.class);
    }

    @Test
    void limitNeedsASelect() {
        assertThatThrownBy(() -> SqlServerDialect.INSTANCE.limit("with x as (select 1) select * from x", "limit"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(SqlServerDialect.INSTANCE.trueCondition()).isEqualTo("1 = 1");
        assertThat(MySqlDialect.INSTANCE.castToText("x")).isEqualTo("cast(x as char)");
        assertThat(MySqlDialect.INSTANCE.distinctFrom("x", ":p")).isEqualTo("(x is null or x <> :p)");
        assertThat(MySqlDialect.INSTANCE.name()).isEqualTo("MySQL");
        assertThat(SqlServerDialect.INSTANCE.name()).isEqualTo("SQL Server");
        assertThat(MySqlDialect.INSTANCE.bindDate(TODAY)).isEqualTo(TODAY);
    }
}
