package com.easybi.connector.dialect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.easybi.common.ApiException;
import com.easybi.connector.dialect.SqlDialect.DatePart;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryCompiler;
import com.easybi.query.QueryCompiler.Compiled;
import com.easybi.query.QueryDefinition;
import com.easybi.query.QueryDefinition.Dimension;
import com.easybi.query.QueryDefinition.Filter;
import com.easybi.query.QueryDefinition.Measure;
import com.easybi.query.QueryDefinition.Operator;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Exact SQL of every dialect function the compiler uses, for Oracle, Redshift, Snowflake, BigQuery and Trino
 * (Athena). None of these engines runs in the tests: the SQL is checked against each engine's documented syntax.
 */
class NewDialectsSqlTest {

    private static final OracleDialect ORACLE = OracleDialect.INSTANCE;
    private static final RedshiftDialect REDSHIFT = RedshiftDialect.INSTANCE;
    private static final SnowflakeDialect SNOWFLAKE = SnowflakeDialect.INSTANCE;
    private static final BigQueryDialect BIGQUERY = BigQueryDialect.INSTANCE;
    private static final TrinoDialect TRINO = TrinoDialect.INSTANCE;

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

    private static Compiled compile(SqlDialect d) {
        return QueryCompiler.compile(DialectSqlTest.dataset(), DialectSqlTest.plans(), fullQuery(),
                DialectSqlTest.TODAY, d);
    }

    // ---- whole secured queries -------------------------------------------------------------------------------------

    @Test
    void oracleQueryKeepsRowAndColumnSecurity() {
        String text = "to_char(\"t1\".\"email\")";
        String mask = "case when \"t1\".\"email\" is null then null when length(" + text + ") <= 4 then "
                + "rpad(unistr('\\2022'), length(" + text + "), unistr('\\2022')) else lpad(substr(" + text + ", -4), "
                + "length(" + text + "), unistr('\\2022')) end";
        Compiled c = compile(ORACLE);
        assertThat(c.sql()).isEqualTo("select trunc(\"t0\".\"order_date\", 'MM') as \"c0\", \"t1\".\"region\" as "
                + "\"c1\", " + mask + " as \"c2\", sum(\"t0\".\"total_amount\") as \"c3\", avg(\"t0\".\"quantity\") as "
                + "\"c4\" from \"sales\".\"sales_order\" \"t0\" left join \"sales\".\"customer\" \"t1\" on "
                + "\"t0\".\"customer_id\" = \"t1\".\"id\" and (\"t1\".\"region\" in (:rls5)) where (\"t0\".\"status\" in "
                + "(:rls6)) and lower(to_char(\"t0\".\"status\")) like lower(:p0) escape '!' and \"t0\".\"paid\" = :p1 "
                + "and \"t0\".\"total_amount\" > :p2 and (\"t0\".\"order_date\" >= :p3 and \"t0\".\"order_date\" < :p4) "
                + "group by trunc(\"t0\".\"order_date\", 'MM'), \"t1\".\"region\", " + mask + " order by \"c0\" asc "
                + "nulls last, \"c1\" asc nulls last, \"c2\" asc nulls last fetch first :limit rows only");
        assertThat(c.params()).containsEntry("p0", "%o!_!%%").containsEntry("p1", 1)
                .containsEntry("p2", new BigDecimal("10")).containsEntry("p3", LocalDate.of(2026, 4, 15))
                .containsEntry("p4", LocalDate.of(2026, 5, 15)).containsEntry("rls5", List.of("NORTH"))
                .containsEntry("limit", 101);
    }

    @Test
    void redshiftQueryAvoidsWhatRedshiftLacks() {
        Compiled c = compile(REDSHIFT);
        assertThat(c.sql()).startsWith("select cast(date_trunc('month', \"t0\".\"order_date\") as date) as \"c0\"")
                .contains("avg(cast(\"t0\".\"quantity\" as double precision)) as \"c4\"")
                .contains("cast(\"t0\".\"status\" as varchar(65535)) ilike :p0 escape '!'")
                .contains("left join \"sales\".\"customer\" as \"t1\" on")
                .endsWith("group by 1, 2, 3 order by \"c0\" asc nulls last, \"c1\" asc nulls last, \"c2\" asc nulls "
                        + "last limit :limit");
        assertThat(c.params()).containsEntry("p1", true).containsEntry("p3", java.sql.Date.valueOf("2026-04-15"));
    }

    @Test
    void snowflakeBigQueryAndTrinoQueries() {
        assertThat(compile(SNOWFLAKE).sql()).contains("cast(\"t0\".\"status\" as varchar) ilike :p0 escape '!'")
                .endsWith("limit :limit");
        assertThat(compile(SNOWFLAKE).params()).containsEntry("p3", "2026-04-15");
        Compiled bq = compile(BIGQUERY);
        assertThat(bq.sql()).startsWith("select date_trunc(cast(`t0`.`order_date` as date), month) as `c0`")
                .contains("lower(cast(`t0`.`status` as string)) like lower(:p0) and")
                .contains("from `sales`.`sales_order` as `t0`");
        assertThat(bq.params()).containsEntry("p0", "%o\\_\\%%");
        Compiled trino = compile(TRINO);
        assertThat(trino.sql()).contains("lower(cast(\"t0\".\"status\" as varchar)) like lower(:p0) escape '!'")
                .contains("lpad('', length(cast(\"t1\".\"email\" as varchar)), '•')");
        assertThat(trino.params()).containsEntry("p4", java.sql.Date.valueOf("2026-05-15"));
    }

    // ---- quoting, aliases, limits ------------------------------------------------------------------------------

    @Test
    void identifiersAliasesAndLimits() {
        assertThat(ORACLE.quote("Order Lines")).isEqualTo("\"Order Lines\"");
        assertThatThrownBy(() -> ORACLE.quote("a\"b")).isInstanceOf(IllegalArgumentException.class);
        assertThat(ORACLE.aliasAs("t0")).isEqualTo(" \"t0\"");
        assertThat(ORACLE.table("HR", "EMP")).isEqualTo("\"HR\".\"EMP\"");
        assertThat(REDSHIFT.quote("a\"b")).isEqualTo("\"a\"\"b\"");
        assertThat(SNOWFLAKE.quote("ORDERS")).isEqualTo("\"ORDERS\"");
        assertThat(BIGQUERY.quote("a`b\\c")).isEqualTo("`a\\`b\\\\c`");
        assertThat(TRINO.aliasAs("x")).isEqualTo(" as \"x\"");

        assertThat(ORACLE.limit("select 1 from dual", "n")).isEqualTo("select 1 from dual fetch first :n rows only");
        assertThat(ORACLE.limitRows("select 1 from dual", 0)).isEqualTo("select 1 from dual fetch first 0 rows only");
        assertThat(REDSHIFT.limit("select 1", "n")).isEqualTo("select 1 limit :n");
        assertThat(SNOWFLAKE.limitRows("select 1", 5)).isEqualTo("select 1 limit 5");
        assertThat(BIGQUERY.limit("select 1", "n")).isEqualTo("select 1 limit :n");
        assertThat(TRINO.limitRows("select 1", 5)).isEqualTo("select 1 limit 5");

        assertThat(ORACLE.readOnlyTransaction()).isEqualTo("set transaction read only");
        for (SqlDialect d : List.of(REDSHIFT, SNOWFLAKE, BIGQUERY, TRINO)) {
            assertThat(d.readOnlyTransaction()).as(d.name()).isNull();
        }
        assertThat(List.of(ORACLE.name(), REDSHIFT.name(), SNOWFLAKE.name(), BIGQUERY.name(), TRINO.name()))
                .containsExactly("Oracle", "Redshift", "Snowflake", "BigQuery", "Trino");
        assertThat(ORACLE.supportsPositionalGroupBy()).isFalse();
        assertThat(ORACLE.supportsNullsLast()).isTrue();
        for (SqlDialect d : List.of(REDSHIFT, SNOWFLAKE, BIGQUERY, TRINO)) {
            assertThat(d.supportsPositionalGroupBy() && d.supportsNullsLast() && d.supportsFullOuterJoin())
                    .as(d.name()).isTrue();
        }
        assertThat(ORACLE.crossApply("x + 1", "k0"))
                .isEqualTo(" cross apply (select x + 1 as \"v\" from dual) \"k0\"");
    }

    @Test
    void conditionsBooleansAndNulls() {
        assertThat(ORACLE.trueCondition()).isEqualTo("1 = 1");
        assertThat(ORACLE.falseCondition()).isEqualTo("1 = 0");
        assertThat(REDSHIFT.trueCondition()).isEqualTo("true");
        assertThat(SNOWFLAKE.falseCondition()).isEqualTo("false");
        assertThat(BIGQUERY.trueCondition()).isEqualTo("true");
        assertThat(TRINO.falseCondition()).isEqualTo("false");

        assertThat(ORACLE.booleanValue("a > 1")).isEqualTo("case when a > 1 then 1 when not (a > 1) then 0 end");
        assertThat(ORACLE.booleanCondition("f")).isEqualTo("(f = 1)");
        assertThat(ORACLE.booleanLiteral(true)).isEqualTo("1");
        assertThat(ORACLE.booleanLiteral(false)).isEqualTo("0");
        assertThat(SNOWFLAKE.booleanLiteral(true)).isEqualTo("true");

        assertThat(ORACLE.distinctFrom("x", ":p")).isEqualTo("(x is null or x <> :p)");
        assertThat(REDSHIFT.distinctFrom("x", ":p")).isEqualTo("(x is null or x <> :p)");
        assertThat(SNOWFLAKE.distinctFrom("x", ":p")).isEqualTo("x is distinct from :p");
        assertThat(BIGQUERY.distinctFrom("x", ":p")).isEqualTo("x is distinct from :p");
        assertThat(TRINO.distinctFrom("x", ":p")).isEqualTo("x is distinct from :p");

        assertThat(ORACLE.nullSafeEquals("a", "b")).isEqualTo("(a = b or (a is null and b is null))");
        assertThat(REDSHIFT.nullSafeEquals("a", "b")).isEqualTo("(a = b or (a is null and b is null))");
        assertThat(SNOWFLAKE.nullSafeEquals("a", "b")).isEqualTo("equal_null(a, b)");
        assertThat(BIGQUERY.nullSafeEquals("a", "b")).isEqualTo("(a is not distinct from b)");
        assertThat(TRINO.nullSafeEquals("a", "b")).isEqualTo("(a is not distinct from b)");

        assertThat(ORACLE.typedNull(DataKind.TEXT)).isEqualTo("cast(null as varchar2(4000))");
        assertThat(ORACLE.typedNull(DataKind.BOOLEAN)).isEqualTo("cast(null as number(1))");
        assertThat(REDSHIFT.typedNull(DataKind.NUMBER)).isEqualTo("cast(null as decimal(38,10))");
        assertThat(SNOWFLAKE.typedNull(DataKind.TIMESTAMP)).isEqualTo("cast(null as timestamp_ntz)");
        assertThat(BIGQUERY.typedNull(DataKind.BOOLEAN)).isEqualTo("cast(null as bool)");
        assertThat(TRINO.typedNull(DataKind.DATE)).isEqualTo("cast(null as date)");
    }

    @Test
    void textMasksAndLike() {
        assertThat(ORACLE.castToText("x")).isEqualTo("to_char(x)");
        assertThat(REDSHIFT.castToText("x")).isEqualTo("cast(x as varchar(65535))");
        assertThat(SNOWFLAKE.castToText("x")).isEqualTo("cast(x as varchar)");
        assertThat(BIGQUERY.castToText("x")).isEqualTo("cast(x as string)");
        assertThat(TRINO.castToText("x")).isEqualTo("cast(x as varchar)");

        assertThat(ORACLE.maskFull("c")).isEqualTo("case when c is null then null else "
                + "unistr('\\2022\\2022\\2022\\2022') end");
        assertThat(SNOWFLAKE.maskFull("c")).isEqualTo("case when c is null then null else '••••' end");
        assertThat(REDSHIFT.maskLast4("c")).isEqualTo("case when c is null then null when len(cast(c as "
                + "varchar(65535))) <= 4 then repeat('•', len(cast(c as varchar(65535)))) else repeat('•', len(cast(c as "
                + "varchar(65535))) - 4) || right(cast(c as varchar(65535)), 4) end");
        assertThat(SNOWFLAKE.maskLast4("c")).isEqualTo("case when c is null then null when length(cast(c as "
                + "varchar)) <= 4 then repeat('•', length(cast(c as varchar))) else repeat('•', length(cast(c as "
                + "varchar)) - 4) || right(cast(c as varchar), 4) end");
        assertThat(BIGQUERY.maskLast4("c")).startsWith("case when c is null then null when length(cast(c as string)) "
                + "<= 4 then repeat('•', length(cast(c as string)))");
        assertThat(TRINO.maskLast4("c")).isEqualTo("case when c is null then null when length(cast(c as varchar)) "
                + "<= 4 then lpad('', length(cast(c as varchar)), '•') else lpad(substr(cast(c as varchar), "
                + "length(cast(c as varchar)) - 3), length(cast(c as varchar)), '•') end");

        assertThat(ORACLE.likeInsensitive("x", ":p")).isEqualTo("lower(to_char(x)) like lower(:p) escape '!'");
        assertThat(REDSHIFT.likeInsensitive("x", ":p")).isEqualTo("cast(x as varchar(65535)) ilike :p escape '!'");
        assertThat(SNOWFLAKE.likeInsensitive("x", ":p")).isEqualTo("cast(x as varchar) ilike :p escape '!'");
        assertThat(BIGQUERY.likeInsensitive("x", ":p")).isEqualTo("lower(cast(x as string)) like lower(:p)");
        assertThat(TRINO.likeInsensitive("x", ":p")).isEqualTo("lower(cast(x as varchar)) like lower(:p) escape '!'");
        for (SqlDialect d : List.of(ORACLE, REDSHIFT, SNOWFLAKE, TRINO)) {
            assertThat(d.escapeLike("50%_off!")).as(d.name()).isEqualTo("50!%!_off!!");
        }
        assertThat(BIGQUERY.escapeLike("50%_\\")).isEqualTo("50\\%\\_\\\\");

        assertThat(ORACLE.textParameter(":p")).isEqualTo(":p");
        assertThat(REDSHIFT.textParameter(":p")).isEqualTo("cast(:p as varchar(65535))");
        assertThat(SNOWFLAKE.textParameter(":p")).isEqualTo("cast(:p as varchar)");
        assertThat(BIGQUERY.textParameter(":p")).isEqualTo("cast(:p as string)");
        assertThat(TRINO.textParameter(":p")).isEqualTo("cast(:p as varchar)");
    }

    @Test
    void stringFormulaFunctions() {
        assertThat(ORACLE.concat(List.of("a", "b"))).isEqualTo("(a || b)");
        assertThat(REDSHIFT.concat(List.of("a", "b"))).isEqualTo("(coalesce(cast(a as varchar(65535)), '') || "
                + "coalesce(cast(b as varchar(65535)), ''))");
        assertThat(SNOWFLAKE.concat(List.of("a", "b"))).isEqualTo("(coalesce(cast(a as varchar), '') || "
                + "coalesce(cast(b as varchar), ''))");
        assertThat(BIGQUERY.concat(List.of("a", "b"))).isEqualTo("concat(coalesce(cast(a as string), ''), "
                + "coalesce(cast(b as string), ''))");
        assertThat(TRINO.concat(List.of("a", "b"))).isEqualTo("concat(coalesce(cast(a as varchar), ''), "
                + "coalesce(cast(b as varchar), ''))");

        assertThat(ORACLE.left("t", "n")).isEqualTo("substr(t, 1, n)");
        assertThat(ORACLE.right("t", "n")).isEqualTo("case when n >= length(t) then t when n > 0 then substr(t, -n) "
                + "end");
        assertThat(TRINO.left("t", "n")).isEqualTo("substr(t, 1, n)");
        assertThat(TRINO.right("t", "n")).isEqualTo("case when n >= length(t) then t when n > 0 then substr(t, "
                + "length(t) - n + 1) else '' end");
        for (SqlDialect d : List.of(REDSHIFT, SNOWFLAKE, BIGQUERY)) {
            assertThat(d.left("t", "n")).as(d.name()).isEqualTo("left(t, n)");
            assertThat(d.right("t", "n")).as(d.name()).isEqualTo("right(t, n)");
        }
        for (SqlDialect d : List.of(ORACLE, REDSHIFT, SNOWFLAKE, BIGQUERY, TRINO)) {
            assertThat(d.length("t")).as(d.name()).isEqualTo("length(t)");
            assertThat(d.trim("t")).as(d.name()).isEqualTo("trim(t)");
        }
    }

    @Test
    void numberFormulaFunctions() {
        assertThat(ORACLE.divide("a", "b")).isEqualTo("(a / nullif(b, 0))");
        assertThat(REDSHIFT.divide("a", "b")).isEqualTo("(cast(a as double precision) / nullif(b, 0))");
        assertThat(SNOWFLAKE.divide("a", "b")).isEqualTo("(a / nullif(b, 0))");
        assertThat(BIGQUERY.divide("a", "b")).isEqualTo("safe_divide(a, b)");
        assertThat(TRINO.divide("a", "b")).isEqualTo("(cast(a as double) / nullif(b, 0))");

        assertThat(ORACLE.avg("x")).isEqualTo("avg(x)");
        assertThat(REDSHIFT.avg("x")).isEqualTo("avg(cast(x as double precision))");
        assertThat(ORACLE.castToInteger("x")).isEqualTo("cast(trunc(x) as integer)");
        assertThat(BIGQUERY.castToInteger("x")).isEqualTo("cast(x as int64)");
        assertThat(SNOWFLAKE.castToInteger("x")).isEqualTo("cast(x as integer)");
        for (SqlDialect d : List.of(ORACLE, REDSHIFT, SNOWFLAKE, BIGQUERY, TRINO)) {
            assertThat(d.round("x", 2)).as(d.name()).isEqualTo("round(x, 2)");
            assertThat(d.ceil("x")).as(d.name()).isEqualTo("ceil(x)");
        }
    }

    @Test
    void timeGrains() {
        assertThat(List.of(TimeGrain.values()).stream().map(g -> ORACLE.timeGrain(g, "x")).toList()).containsExactly(
                "trunc(x, 'DD')", "trunc(x, 'IW')", "trunc(x, 'MM')", "trunc(x, 'Q')", "trunc(x, 'YYYY')");
        assertThat(REDSHIFT.timeGrain(TimeGrain.WEEK, "x")).isEqualTo("cast(date_trunc('week', x) as date)");
        assertThat(REDSHIFT.timeGrain(TimeGrain.QUARTER, "x")).isEqualTo("cast(date_trunc('quarter', x) as date)");
        assertThat(SNOWFLAKE.timeGrain(TimeGrain.MONTH, "x")).isEqualTo("cast(date_trunc('month', x) as date)");
        assertThat(SNOWFLAKE.timeGrain(TimeGrain.WEEK, "x"))
                .isEqualTo("dateadd(day, 1 - dayofweekiso(x), cast(x as date))");
        assertThat(BIGQUERY.timeGrain(TimeGrain.WEEK, "x")).isEqualTo("date_trunc(cast(x as date), isoweek)");
        assertThat(BIGQUERY.timeGrain(TimeGrain.YEAR, "x")).isEqualTo("date_trunc(cast(x as date), year)");
        assertThat(TRINO.timeGrain(TimeGrain.DAY, "x")).isEqualTo("cast(date_trunc('day', x) as date)");
    }

    @Test
    void relativeDatesAndPeriodShifts() {
        assertThat(ORACLE.addPeriods(TimeGrain.DAY, "d", -3)).isEqualTo("(d + -3)");
        assertThat(ORACLE.addPeriods(TimeGrain.WEEK, "d", 2)).isEqualTo("(d + 14)");
        assertThat(ORACLE.addPeriods(TimeGrain.QUARTER, "d", -1)).isEqualTo("add_months(d, -3)");
        assertThat(ORACLE.addPeriods(TimeGrain.YEAR, "d", 1)).isEqualTo("add_months(d, 12)");
        assertThat(ORACLE.shiftTemporal(TimeGrain.MONTH, "t", 1)).isEqualTo("add_months(t, 1)");
        assertThat(REDSHIFT.addPeriods(TimeGrain.MONTH, "d", -1)).isEqualTo("cast(dateadd(month, -1, d) as date)");
        assertThat(REDSHIFT.shiftTemporal(TimeGrain.YEAR, "t", 1)).isEqualTo("dateadd(year, 1, t)");
        assertThat(SNOWFLAKE.addPeriods(TimeGrain.WEEK, "d", 1)).isEqualTo("cast(dateadd(week, 1, d) as date)");
        assertThat(SNOWFLAKE.shiftTemporal(TimeGrain.DAY, "t", 2)).isEqualTo("dateadd(day, 2, t)");
        assertThat(BIGQUERY.addPeriods(TimeGrain.QUARTER, "d", 1))
                .isEqualTo("date_add(cast(d as date), interval 1 quarter)");
        assertThat(TRINO.addPeriods(TimeGrain.YEAR, "d", -1)).isEqualTo("date_add('year', -1, cast(d as date))");
        assertThat(TRINO.shiftTemporal(TimeGrain.MONTH, "t", 1)).isEqualTo("date_add('month', 1, t)");

        LocalDate day = LocalDate.of(2026, 5, 14);
        assertThat(ORACLE.bindDate(day)).isEqualTo(day);
        assertThat(REDSHIFT.bindDate(day)).isEqualTo(java.sql.Date.valueOf(day));
        assertThat(SNOWFLAKE.bindDate(day)).isEqualTo("2026-05-14");
        assertThat(BIGQUERY.bindDate(day)).isEqualTo(day);
        assertThat(TRINO.bindDate(day)).isEqualTo(java.sql.Date.valueOf(day));
        LocalDateTime noon = day.atTime(12, 0);
        assertThat(SNOWFLAKE.bindTimestamp(noon)).isEqualTo("2026-05-14T12:00");
        assertThat(REDSHIFT.bindTimestamp(noon)).isEqualTo(java.sql.Timestamp.valueOf(noon));
        assertThat(ORACLE.dateParameter(":p")).isEqualTo("cast(:p as date)");
        assertThat(SNOWFLAKE.timestampParameter(":p")).isEqualTo("cast(:p as timestamp_ntz)");
    }

    @Test
    void datePartsAndDifferences() {
        assertThat(ORACLE.datePart(DatePart.QUARTER, "d")).isEqualTo("to_number(to_char(d, 'Q'))");
        assertThat(ORACLE.datePart(DatePart.DAY, "d")).isEqualTo("extract(day from d)");
        assertThat(REDSHIFT.datePart(DatePart.MONTH, "d")).isEqualTo("cast(date_part(month, d) as integer)");
        assertThat(SNOWFLAKE.datePart(DatePart.YEAR, "d")).isEqualTo("year(d)");
        assertThat(BIGQUERY.datePart(DatePart.QUARTER, "d")).isEqualTo("extract(quarter from d)");
        assertThat(TRINO.datePart(DatePart.DAY, "d")).isEqualTo("day(d)");

        assertThat(ORACLE.dateDiff(TimeGrain.DAY, "s", "e")).isEqualTo("(trunc(e) - trunc(s))");
        assertThat(ORACLE.dateDiff(TimeGrain.WEEK, "s", "e")).isEqualTo("trunc((trunc(e) - trunc(s)) / 7)");
        assertThat(ORACLE.dateDiff(TimeGrain.MONTH, "s", "e")).isEqualTo("((extract(year from e) - extract(year from "
                + "s)) * 12 + extract(month from e) - extract(month from s))");
        assertThat(ORACLE.dateDiff(TimeGrain.QUARTER, "s", "e")).isEqualTo("((extract(year from e) - extract(year "
                + "from s)) * 4 + to_number(to_char(e, 'Q')) - to_number(to_char(s, 'Q')))");
        assertThat(ORACLE.dateDiff(TimeGrain.YEAR, "s", "e")).isEqualTo("(extract(year from e) - extract(year from s))");
        assertThat(REDSHIFT.dateDiff(TimeGrain.MONTH, "s", "e")).isEqualTo("datediff(month, s, e)");
        assertThat(REDSHIFT.dateDiff(TimeGrain.WEEK, "s", "e")).isEqualTo("(datediff(day, s, e) / 7)");
        assertThat(SNOWFLAKE.dateDiff(TimeGrain.WEEK, "s", "e")).isEqualTo("trunc(datediff(day, s, e) / 7)");
        assertThat(SNOWFLAKE.dateDiff(TimeGrain.QUARTER, "s", "e")).isEqualTo("datediff(quarter, s, e)");
        assertThat(BIGQUERY.dateDiff(TimeGrain.DAY, "s", "e"))
                .isEqualTo("date_diff(cast(e as date), cast(s as date), day)");
        assertThat(BIGQUERY.dateDiff(TimeGrain.WEEK, "s", "e"))
                .isEqualTo("div(date_diff(cast(e as date), cast(s as date), day), 7)");
        assertThat(TRINO.dateDiff(TimeGrain.DAY, "s", "e"))
                .isEqualTo("date_diff('day', cast(s as date), cast(e as date))");
        assertThat(TRINO.dateDiff(TimeGrain.MONTH, "s", "e"))
                .isEqualTo("((year(e) - year(s)) * 12 + month(e) - month(s))");
        assertThat(TRINO.dateDiff(TimeGrain.YEAR, "s", "e")).isEqualTo("(year(e) - year(s))");
    }

    @Test
    void valuesAreBoundTyped() {
        assertThat(ORACLE.bind("true", DataKind.BOOLEAN)).isEqualTo(1);
        assertThat(ORACLE.bind("no", DataKind.BOOLEAN)).isEqualTo(0);
        assertThat(ORACLE.bind("2026-05-14", DataKind.DATE)).isEqualTo(LocalDate.of(2026, 5, 14));
        assertThat(ORACLE.bind("2026-05-14 10:30", DataKind.TIMESTAMP))
                .isEqualTo(LocalDateTime.of(2026, 5, 14, 10, 30));
        assertThat(REDSHIFT.bind("2026-05-14", DataKind.TIMESTAMP))
                .isEqualTo(java.sql.Timestamp.valueOf("2026-05-14 00:00:00"));
        assertThat(TRINO.bind("2026-05-14T08:00:00", DataKind.DATE)).isEqualTo(java.sql.Date.valueOf("2026-05-14"));
        assertThat(SNOWFLAKE.bind("2026-05-14", DataKind.DATE)).isEqualTo("2026-05-14");
        assertThat(SNOWFLAKE.bind("3.5", DataKind.NUMBER)).isEqualTo(new BigDecimal("3.5"));
        assertThat(BIGQUERY.bind("2026-05-14", DataKind.DATE)).isEqualTo(LocalDate.of(2026, 5, 14));
        assertThatThrownBy(() -> REDSHIFT.bind("yesterday", DataKind.DATE)).isInstanceOf(ApiException.class)
                .hasMessageContaining("does not match the type");
        assertThatThrownBy(() -> ORACLE.bind("x", DataKind.NUMBER)).isInstanceOf(ApiException.class);
    }
}
