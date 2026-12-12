package com.easybi.query;

import static org.assertj.core.api.Assertions.assertThat;

import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.dataset.DatasetModel.DatasetField;
import com.easybi.dataset.DatasetModel.DatasetTable;
import com.easybi.dataset.DatasetModel.FieldFormat;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.dataset.DatasetModel.Status;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Comparisons and moving averages under a filter on the date they run along: the earlier periods they read come
 * from look-back aggregates (the date filter applied to the row's date moved forward by the offset), the output rows
 * from the filtered first stage only, with row security in every stage, in every dialect.
 */
class LookBackCompilerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String MONTHLY = "'dimensions': [{'field': 'segment'}, {'field': 'day', 'timeGrain': "
            + "'MONTH'}], ";
    private static final String IN_2026 = "'filters': [{'field': 'day', 'operator': 'BETWEEN', 'values': "
            + "['2026-01-01', '2026-12-31']}, {'field': 'segment', 'operator': 'EQ', 'values': ['A']}]";

    private Map<String, TableAccessPlan> plans;

    private static Dataset dataset() {
        List<DatasetTable> tables = List.of(new DatasetTable("f", 1, "analytics", "kpi_fact", true, null, null, null,
                null, null, List.of()));
        List<DatasetField> fields = List.of(
                new DatasetField("segment", "f", "segment", "segment", null, FieldRole.DIMENSION, Aggregation.NONE,
                        FieldFormat.TEXT, "text"),
                new DatasetField("day", "f", "day", "day", null, FieldRole.DIMENSION, Aggregation.NONE,
                        FieldFormat.DATE, "date"),
                new DatasetField("units", "f", "units", "units", null, FieldRole.MEASURE, Aggregation.SUM,
                        FieldFormat.NUMBER, "numeric(10,2)"));
        return new Dataset(7, 1, "Kpi", null, Status.PUBLISHED, 1, tables, fields, "a", null, "a", null, null, null,
                List.of());
    }

    @BeforeEach
    void open() {
        plans = new HashMap<>(QueryCompiler.openPlans(dataset()));
    }

    private String sql(String json, SqlDialect dialect) {
        QueryDefinition q = JSON.readValue("{\"datasetId\": 7, " + json.replace('\'', '"') + "}",
                QueryDefinition.class);
        return QueryCompiler.compile(dataset(), plans, q, LocalDate.of(2026, 5, 14), dialect).sql();
    }

    private String sql(String json) {
        return sql(json, PostgresDialect.INSTANCE);
    }

    private static String modifier(String modifier) {
        return "'measures': [{'field': 'units'}, {'field': 'units', 'modifier': " + modifier + "}], ";
    }

    /** The text of one common table expression. */
    private static String cte(String sql, String name, String next) {
        int start = sql.indexOf(name + " as (");
        assertThat(start).as(name + " in " + sql).isGreaterThanOrEqualTo(0);
        return sql.substring(start, sql.indexOf(next + " as (", start));
    }

    @Test
    void aPreviousPeriodReadsItsMonthFromALookBackAggregate() {
        String sql = sql(MONTHLY + modifier("{'type': 'PREVIOUS_PERIOD_VALUE'}") + IN_2026);
        String q1 = cte(sql, "\"q1\"", "\"e0\"");
        assertThat(q1).contains("where \"t0\".\"day\" between ").contains("\"t0\".\"segment\" = ")
                .doesNotContain("interval");
        String e0 = cte(sql, "\"e0\"", "\"q2\"");
        assertThat(e0).as("the date filter holds for the row's date a month later")
                .contains("(\"t0\".\"day\" + interval '1 month' * 1) between ")
                .as("other filters stay as they are").contains("\"t0\".\"segment\" = ")
                .doesNotContain("where \"t0\".\"day\" between");
        assertThat(sql).contains("from \"q1\" as \"x\" left join \"e0\" as \"p0\" on \"p0\".\"a1\" = "
                + "cast(\"x\".\"a1\" + interval '1 month' * -1 as date)")
                .as("output rows come from the filtered stage only").contains("from \"q2\" as \"x\"");
    }

    @Test
    void lastYearAndOneAggregatePerOffset() {
        String sql = sql(MONTHLY + "'measures': [{'field': 'units', 'modifier': {'type': 'LAST_YEAR_VALUE'}}, "
                + "{'field': 'units', 'modifier': {'type': 'LAST_YEAR_DIFFERENCE'}}, {'field': 'units', "
                + "'modifier': {'type': 'PREVIOUS_PERIOD_VALUE'}}], " + IN_2026);
        assertThat(cte(sql, "\"e0\"", "\"e1\"")).contains("(\"t0\".\"day\" + interval '1 year' * 1) between ");
        assertThat(cte(sql, "\"e1\"", "\"q2\"")).contains("(\"t0\".\"day\" + interval '1 month' * 1) between ");
        assertThat(sql).doesNotContain("\"e2\"").contains("left join \"e0\" as \"p0\"")
                .contains("left join \"e1\" as \"p1\"");

        String weekly = sql("'dimensions': [{'field': 'day', 'timeGrain': 'WEEK'}], "
                + modifier("{'type': 'LAST_YEAR_VALUE'}") + IN_2026);
        assertThat(weekly).contains("(\"t0\".\"day\" + interval '7 days' * 52) between ");
    }

    @Test
    void aMovingAverageReadsEveryPeriodItCovers() {
        String sql = sql(MONTHLY + modifier("{'type': 'MOVING_AVERAGE', 'periods': 3}") + IN_2026);
        String m0 = cte(sql, "\"m0\"", "\"n0\"");
        assertThat(m0).contains("((\"t0\".\"day\" between ").contains(") or ((\"t0\".\"day\" + interval "
                + "'1 month' * 1) between ").contains(") or ((\"t0\".\"day\" + interval '1 month' * 2) between ");
        assertThat(sql).contains("\"n0\" as (select \"x\".*, avg(\"x\".\"a2\") over (partition by \"x\".\"a0\" "
                + "order by \"x\".\"a1\" asc nulls last rows between 2 preceding and current row) as \"v\" from "
                + "\"m0\" as \"x\")")
                .contains("left join \"n0\" as \"pm0\" on (\"pm0\".\"a0\" is not distinct from \"x\".\"a0\") and "
                        + "(\"pm0\".\"a1\" is not distinct from \"x\".\"a1\")")
                .contains("\"pm0\".\"v\" as \"w0\"");
    }

    @Test
    void withoutAFilterOnTheirDateModifiersReadTheFirstStage() {
        String sql = sql(MONTHLY + modifier("{'type': 'PREVIOUS_PERIOD_VALUE'}")
                + "'filters': [{'field': 'segment', 'operator': 'EQ', 'values': ['A']}]");
        assertThat(sql).doesNotContain("\"e0\"").contains("left join \"q1\" as \"p0\"");
        assertThat(sql(MONTHLY + modifier("{'type': 'MOVING_AVERAGE', 'periods': 2}") + "'filters': []")).doesNotContain("\"m1\"");
        assertThat(sql(MONTHLY + modifier("{'type': 'RUNNING_TOTAL'}") + IN_2026))
                .as("a running total starts within the filter").doesNotContain("\"e0\"").doesNotContain("\"m1\"");
        assertThat(sql(MONTHLY + modifier("{'type': 'MOVING_AVERAGE', 'periods': 2, 'along': 'segment'}")
                + IN_2026)).as("not along the filtered date").doesNotContain("\"m1\"");
    }

    @Test
    void relativeDatesAreShiftedToo() {
        String sql = sql(MONTHLY + modifier("{'type': 'PREVIOUS_PERIOD_VALUE'}")
                + "'filters': [{'field': 'day', 'operator': 'RELATIVE_DATE', 'values': ['THIS_YEAR']}]");
        assertThat(cte(sql, "\"e0\"", "\"q2\"")).contains("((\"t0\".\"day\" + interval '1 month' * 1) >= ");
    }

    @Test
    void rowSecurityAppliesInEveryLookBackAggregate() {
        TableAccessPlan p = plans.get("f");
        plans.put("f", new TableAccessPlan(p.tableId(), p.schema(), p.table(), p.columns(), p.hiddenColumns(),
                List.of(new RowFilter("segment", "segment", List.of("A"))), false, null));
        String sql = sql(MONTHLY + "'measures': [{'field': 'units', 'modifier': {'type': 'PREVIOUS_PERIOD_VALUE'}}, "
                + "{'field': 'units', 'modifier': {'type': 'MOVING_AVERAGE', 'periods': 2}}], " + IN_2026);
        assertThat(cte(sql, "\"q1\"", "\"e0\"")).contains("\"t0\".\"segment\" in (");
        assertThat(cte(sql, "\"e0\"", "\"m1\"")).contains("\"t0\".\"segment\" in (");
        assertThat(cte(sql, "\"m1\"", "\"n1\"")).contains("\"t0\".\"segment\" in (");
    }

    @Test
    void mySqlAndSqlServerShiftTheirWay() {
        String query = MONTHLY + "'measures': [{'field': 'units', 'modifier': {'type': 'PREVIOUS_PERIOD_VALUE'}}, "
                + "{'field': 'units', 'modifier': {'type': 'MOVING_AVERAGE', 'periods': 2}}], " + IN_2026;
        String mysql = sql(query, MySqlDialect.INSTANCE);
        assertThat(mysql).contains("`e0` as (select ").contains("date_add(`t0`.`day`, interval 1 month) between ")
                .contains("left join `e0` as `p0` on `p0`.`a1` = date_add(`x`.`a1`, interval -1 month)")
                .contains("left join `n1` as `pm1` on (`pm1`.`a0` <=> `x`.`a0`)");
        String sqlServer = sql(query, SqlServerDialect.INSTANCE);
        assertThat(sqlServer).contains("[e0] as (select ").contains("dateadd(month, 1, [t0].[day]) between ")
                .contains("left join [e0] as [p0] on [p0].[a1] = dateadd(month, -1, [x].[a1])")
                .contains("left join [n1] as [pm1] on ([pm1].[a0] = [x].[a0] or ([pm1].[a0] is null and "
                        + "[x].[a0] is null))");
    }
}
