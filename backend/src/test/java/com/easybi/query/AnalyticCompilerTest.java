package com.easybi.query;

import com.easybi.access.AccessPlanner.PlannedColumn;
import com.easybi.access.AccessPlanner.RowFilter;
import com.easybi.access.AccessPlanner.TableAccessPlan;
import com.easybi.access.AccessPolicyService.ColumnAction;
import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.common.ApiException;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.BigQueryDialect;
import com.easybi.connector.dialect.OracleDialect;
import com.easybi.connector.dialect.RedshiftDialect;
import com.easybi.connector.dialect.SnowflakeDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.connector.dialect.TrinoDialect;
import com.easybi.dataset.DatasetModel;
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
import com.easybi.query.QueryCompiler.ResultColumn;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Compilation of measure modifiers, HAVING, top N and calculated fields. Dataset: kpi_fact (f) with segment, day,
 * units and a many-to-one customer (c) with region and email. Queries are written as JSON, as clients send them.
 */
class AnalyticCompilerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 5, 14);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private Map<String, TableAccessPlan> plans;
    private List<DatasetModel.CalculatedField> calculated;

    @BeforeEach
    void open() {
        calculated = new ArrayList<>();
        plans = new java.util.HashMap<>(QueryCompiler.openPlans(dataset()));
    }

    private Dataset dataset() {
        List<DatasetTable> tables = List.of(
                new DatasetTable("f", 1, "analytics", "kpi_fact", true, null, null, null, null, null, List.of()),
                new DatasetTable("c", 2, "sales", "customer", true, "f", JoinType.LEFT, Cardinality.MANY_TO_ONE,
                        Relationship.FOREIGN_KEY, "fk_c", List.of(new JoinColumn("customer_id", "id"))));
        List<DatasetField> fields = List.of(
                field("id", "f", "id", FieldRole.DIMENSION, Aggregation.NONE, "integer"),
                field("segment", "f", "segment", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("day", "f", "day", FieldRole.DIMENSION, Aggregation.NONE, "date"),
                field("units", "f", "units", FieldRole.MEASURE, Aggregation.SUM, "numeric(10,2)"),
                field("region", "c", "region", FieldRole.DIMENSION, Aggregation.NONE, "text"),
                field("email", "c", "email", FieldRole.DIMENSION, Aggregation.NONE, "text"));
        return new Dataset(7, 1, "Kpi", null, Status.PUBLISHED, 1, tables, fields, "a", null, "a", null, null, null,
                calculated);
    }

    private static DatasetField field(String name, String alias, String column, FieldRole role, Aggregation agg,
                                      String type) {
        return new DatasetField(name, alias, column, name, null, role, agg, FieldFormat.NUMBER, type);
    }

    private void datasetCalc(String name, String expression, FieldRole role, Aggregation aggregation) {
        calculated.add(new DatasetModel.CalculatedField(name, "Label " + name, null, expression, role, aggregation,
                FieldFormat.NUMBER));
    }

    private void policy(String alias, String column, ColumnAction action) {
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

    private void restrict(String alias, String column, String... values) {
        TableAccessPlan p = plans.get(alias);
        plans.put(alias, new TableAccessPlan(p.tableId(), p.schema(), p.table(), p.columns(), p.hiddenColumns(),
                List.of(new RowFilter(column, "segment", List.of(values))), false, null));
    }

    private static QueryDefinition q(String json) {
        return JSON.readValue("{\"datasetId\": 7, " + json.replace('\'', '"').replace('`', '\'') + "}", QueryDefinition.class);
    }

    private Compiled compile(String json) {
        return compile(json, PostgresDialect.INSTANCE);
    }

    private Compiled compile(String json, SqlDialect dialect) {
        return QueryCompiler.compile(dataset(), plans, q(json), TODAY, dialect);
    }

    private ApiErrorsException failure(String json) {
        return failure(json, PostgresDialect.INSTANCE);
    }

    private ApiErrorsException failure(String json, SqlDialect dialect) {
        try {
            compile(json, dialect);
        } catch (ApiErrorsException e) {
            return e;
        } catch (ApiException e) {
            throw new AssertionError("expected structured errors, got: " + e.getMessage(), e);
        }
        throw new AssertionError("expected an error for " + json);
    }

    private ApiError error(String json) {
        return failure(json).errors().getFirst();
    }

    private static final String SEGMENT_MONTH = "'dimensions': [{'field': 'segment'}, {'field': 'day', 'timeGrain': "
            + "'MONTH'}], ";

    private String window(String modifier) {
        return compile(SEGMENT_MONTH + "'measures': [{'field': 'units', 'modifier': " + modifier + "}]").sql();
    }

    // ---- modifiers ----------------------------------------------------------------------------------------------

    @Test
    void modifiersAreWindowsOverTheAggregatedRows() {
        Compiled c = compile(SEGMENT_MONTH + "'measures': [{'field': 'units', 'modifier': {'type': 'RUNNING_TOTAL'}},"
                + " {'field': 'units', 'modifier': {'type': 'PREVIOUS_PERIOD_VALUE'}}]");
        assertThat(c.sql()).isEqualTo("with \"q1\" as (select \"t0\".\"segment\" as \"a0\", cast(date_trunc('month', "
                + "\"t0\".\"day\") as date) as \"a1\", sum(\"t0\".\"units\") as \"a2\" from \"analytics\".\"kpi_fact\" as "
                + "\"t0\" group by 1, 2), \"q2\" as (select \"x\".*, sum(\"x\".\"a2\") over (partition by \"x\".\"a0\" "
                + "order by \"x\".\"a1\" asc nulls last rows between unbounded preceding and current row) as \"w0\", "
                + "\"p0\".\"a2\" as \"w1\" from \"q1\" as \"x\" left join \"q1\" as \"p0\" on \"p0\".\"a1\" = "
                + "cast(\"x\".\"a1\" + interval '1 month' * -1 as date) and (\"p0\".\"a0\" is not distinct from "
                + "\"x\".\"a0\")) select \"x\".\"a0\" as \"c0\", \"x\".\"a1\" as \"c1\", \"x\".\"w0\" as \"c2\", "
                + "\"x\".\"w1\" as \"c3\" from \"q2\" as \"x\" order by \"x\".\"a0\" asc nulls last, \"x\".\"a1\" asc "
                + "nulls last limit :limit");
        assertThat(c.params()).containsExactly(Map.entry("limit", 501));
        assertThat(c.columns()).extracting(ResultColumn::name).containsExactly("segment", "day__month",
                "units__sum__running_total", "units__sum__previous_period_value");
        ResultColumn running = c.columns().get(2);
        assertThat(running.modifier()).isEqualTo(QueryDefinition.ModifierType.RUNNING_TOTAL);
        assertThat(running.label()).isEqualTo("units (running total)");
        assertThat(running.dataType()).isEqualTo(DataKind.NUMBER);
        assertThat(running.field()).isEqualTo("units");

        assertThat(compile(SEGMENT_MONTH + "'measures': [{'field': 'units', 'modifier': {'type': "
                + "'PREVIOUS_PERIOD_VALUE'}}]", MySqlDialect.INSTANCE).sql()).contains("left join `q1` as `p0` on "
                + "`p0`.`a1` = date_add(`x`.`a1`, interval -1 month) and (`p0`.`a0` <=> `x`.`a0`)");
        String sqlServer = compile(SEGMENT_MONTH + "'measures': [{'field': 'units', 'modifier': {'type': "
                + "'PREVIOUS_PERIOD_VALUE'}}]", SqlServerDialect.INSTANCE).sql();
        assertThat(sqlServer).startsWith("with [q1] as (select [t0].[segment] as [a0], datefromparts(")
                .contains("group by [t0].[segment], datefromparts(year([t0].[day]), month([t0].[day]), 1))")
                .contains("on [p0].[a1] = dateadd(month, -1, [x].[a1]) and ([p0].[a0] = [x].[a0] or "
                        + "([p0].[a0] is null and [x].[a0] is null))")
                .contains(") select top (:limit) [x].[a0] as [c0]");
    }

    @Test
    void everyModifierHasItsWindow() {
        assertThat(window("{'type': 'PERCENT_OF_TOTAL'}")).contains("(cast(\"x\".\"a2\" as numeric) / "
                + "nullif(sum(\"x\".\"a2\") over (), 0)) as \"w0\"");
        assertThat(window("{'type': 'PERCENT_OF_TOTAL', 'partitionBy': ['segment']}"))
                .contains("nullif(sum(\"x\".\"a2\") over (partition by \"x\".\"a0\"), 0)");
        assertThat(window("{'type': 'RANK'}")).contains("rank() over (order by \"x\".\"a2\" desc nulls last) as \"w0\"");
        assertThat(window("{'type': 'DENSE_RANK', 'direction': 'ASC', 'partitionBy': ['day']}"))
                .contains("dense_rank() over (partition by \"x\".\"a1\" order by \"x\".\"a2\" asc nulls last)");
        assertThat(window("{'type': 'MOVING_AVERAGE', 'periods': 3}")).contains("avg(\"x\".\"a2\") over (partition by "
                + "\"x\".\"a0\" order by \"x\".\"a1\" asc nulls last rows between 2 preceding and current row)");
        assertThat(window("{'type': 'RUNNING_TOTAL', 'along': 'segment'}")).contains("over (partition by \"x\".\"a1\" "
                + "order by \"x\".\"a0\" asc nulls last rows between unbounded preceding and current row)");
        assertThat(window("{'type': 'PREVIOUS_PERIOD_DIFFERENCE'}")).contains("(\"x\".\"a2\" - \"p0\".\"a2\") as \"w0\"");
        assertThat(window("{'type': 'PREVIOUS_PERIOD_PERCENT_CHANGE'}")).contains("(cast((\"x\".\"a2\" - \"p0\".\"a2\") "
                + "as numeric) / nullif(\"p0\".\"a2\", 0)) as \"w0\"");
        assertThat(window("{'type': 'LAST_YEAR_VALUE'}")).contains("interval '1 year' * -1");
        assertThat(window("{'type': 'LAST_YEAR_DIFFERENCE'}")).contains("(\"x\".\"a2\" - \"p0\".\"a2\")");
        assertThat(window("{'type': 'LAST_YEAR_PERCENT_CHANGE'}")).contains("nullif(\"p0\".\"a2\", 0)");

        String weekly = compile("'dimensions': [{'field': 'day', 'timeGrain': 'WEEK'}], 'measures': [{'field': "
                + "'units', 'modifier': {'type': 'LAST_YEAR_VALUE'}}]").sql();
        assertThat(weekly).as("a year back is 52 weeks, so weekdays line up").contains("interval '7 days' * -52");
        String daily = compile("'dimensions': [{'field': 'day'}], 'measures': [{'field': 'units', 'modifier': "
                + "{'type': 'PREVIOUS_PERIOD_VALUE'}}]").sql();
        assertThat(daily).as("a date without grain moves by days").contains("interval '1 day' * -1");

        Compiled two = compile(SEGMENT_MONTH + "'measures': [{'field': 'units', 'modifier': {'type': "
                + "'PREVIOUS_PERIOD_VALUE'}}, {'field': 'units', 'modifier': {'type': 'LAST_YEAR_VALUE'}}, "
                + "{'field': 'units', 'modifier': {'type': 'LAST_YEAR_DIFFERENCE'}}, {'field': 'units', 'aggregation': "
                + "'MAX', 'modifier': {'type': 'RANK'}}]");
        assertThat(two.sql()).as("one join per period shift, one stage-1 item per measure").contains("\"p0\"")
                .contains("\"p1\"").doesNotContain("\"p2\"").contains("max(\"t0\".\"units\") as \"a3\"")
                .doesNotContain("\"a4\"");
        assertThat(two.columns().get(5).name()).isEqualTo("units__max__rank");
        assertThat(two.columns().get(5).label()).isEqualTo("Max of units (rank)");
        assertThat(two.columns().get(4).label()).isEqualTo("units (change vs last year)");
    }

    @Test
    void percentModifiersArePercentages() {
        Compiled c = compile("'dimensions': [{'field': 'segment'}], 'measures': [{'aggregation': 'COUNT', "
                + "'modifier': {'type': 'PERCENT_OF_TOTAL'}}, {'field': 'id', 'aggregation': 'COUNT_DISTINCT', "
                + "'modifier': {'type': 'RANK'}}]");
        assertThat(c.columns().get(1).format()).isEqualTo(FieldFormat.PERCENT);
        assertThat(c.columns().get(1).name()).isEqualTo("row_count__percent_of_total");
        assertThat(c.columns().get(2).format()).isEqualTo(FieldFormat.NUMBER);
        assertThat(c.columns().get(2).name()).isEqualTo("id__count_distinct__rank");
    }

    @Test
    void modifierMistakesAreExplained() {
        Map<String, String> cases = new java.util.LinkedHashMap<>();
        cases.put("{}", "INVALID_MODIFIER");
        cases.put("{'type': 'RUNNING_TOTAL', 'partitionBy': ['segment']}", "INVALID_MODIFIER");
        cases.put("{'type': 'RANK', 'along': 'day'}", "INVALID_MODIFIER");
        cases.put("{'type': 'RANK', 'periods': 3}", "INVALID_MODIFIER");
        cases.put("{'type': 'RUNNING_TOTAL', 'direction': 'ASC'}", "INVALID_MODIFIER");
        cases.put("{'type': 'RANK', 'partitionBy': ['segment', 'segment']}", "INVALID_MODIFIER");
        cases.put("{'type': 'MOVING_AVERAGE'}", "INVALID_MODIFIER");
        cases.put("{'type': 'MOVING_AVERAGE', 'periods': 1}", "INVALID_MODIFIER");
        cases.put("{'type': 'MOVING_AVERAGE', 'periods': 367}", "INVALID_MODIFIER");
        cases.put("{'type': 'RUNNING_TOTAL', 'along': 'units'}", "NOT_A_DIMENSION");
        cases.put("{'type': 'RANK', 'partitionBy': ['region']}", "NOT_A_DIMENSION");
        cases.put("{'type': 'PREVIOUS_PERIOD_VALUE', 'along': 'segment'}", "MODIFIER_NEEDS_TIME_GRAIN");
        cases.forEach((modifier, code) -> {
            ApiError e = error(SEGMENT_MONTH + "'measures': [{'field': 'units', 'modifier': " + modifier + "}]");
            assertThat(e.code()).as(modifier).isEqualTo(code);
            assertThat(e.path()).as(modifier).startsWith("measures[0].modifier");
        });
        assertThat(error("'dimensions': [{'field': 'segment'}, {'field': 'id'}], 'measures': [{'field': 'units', "
                + "'modifier': {'type': 'RUNNING_TOTAL'}}]").code()).isEqualTo("MODIFIER_NEEDS_ALONG");
        assertThat(error("'dimensions': [{'field': 'day', 'timeGrain': 'MONTH'}, {'field': 'day', 'timeGrain': "
                + "'YEAR'}], 'measures': [{'field': 'units', 'modifier': {'type': 'RUNNING_TOTAL'}}]").code())
                .as("two time dimensions: say which").isEqualTo("MODIFIER_NEEDS_ALONG");
        assertThat(error("'measures': [{'field': 'units', 'modifier': {'type': 'RUNNING_TOTAL'}}]").code())
                .isEqualTo("MODIFIER_NEEDS_ALONG");
        assertThat(error(SEGMENT_MONTH + "'measures': [{'field': 'segment', 'aggregation': 'MIN', 'modifier': "
                + "{'type': 'RUNNING_TOTAL'}}]").message()).contains("numeric measure");
        assertThat(compile(SEGMENT_MONTH + "'measures': [{'field': 'segment', 'aggregation': 'MIN', 'modifier': "
                + "{'type': 'RANK'}}]").columns().get(2).dataType()).as("text can be ranked").isEqualTo(DataKind.NUMBER);
    }

    // ---- HAVING and top N ---------------------------------------------------------------------------------------

    @Test
    void havingAndTopNWithOthers() {
        String query = "'dimensions': [{'field': 'segment'}], 'measures': [{'field': 'units'}, {'field': 'units', "
                + "'modifier': {'type': 'PERCENT_OF_TOTAL'}}], 'having': [{'field': 'units__sum', 'operator': 'GT', "
                + "'values': [5]}, {'field': 'units__sum__percent_of_total', 'operator': 'LT', 'values': [0.5]}], "
                + "'topN': {'field': 'units', 'n': 2, 'others': true}";
        Compiled c = compile(query);
        assertThat(c.sql()).isEqualTo("with \"q1\" as (select \"t0\".\"segment\" as \"a0\", sum(\"t0\".\"units\") as "
                + "\"a1\" from \"analytics\".\"kpi_fact\" as \"t0\" group by 1 having sum(\"t0\".\"units\") > :p0), "
                + "\"q2\" as (select \"x\".*, (cast(\"x\".\"a1\" as numeric) / nullif(sum(\"x\".\"a1\") over (), 0)) as "
                + "\"w0\" from \"q1\" as \"x\"), \"q3\" as (select \"x\".*, row_number() over (order by \"x\".\"a1\" desc "
                + "nulls last, \"x\".\"a0\" asc nulls last) as \"rn\" from \"q2\" as \"x\" where \"x\".\"w0\" < :p1) "
                + "select \"u\".\"c0\", \"u\".\"c1\", \"u\".\"c2\" from (select \"x\".\"a0\" as \"c0\", \"x\".\"a1\" as "
                + "\"c1\", \"x\".\"w0\" as \"c2\", 0 as \"o\", \"x\".\"rn\" as \"r\" from \"q3\" as \"x\" where "
                + "\"x\".\"rn\" <= :p2 union all select cast(:p3 as text) as \"c0\", sum(\"x\".\"a1\") as \"c1\", null as "
                + "\"c2\", 1 as \"o\", 0 as \"r\" from \"q3\" as \"x\" where \"x\".\"rn\" > :p2 having count(*) > 0) "
                + "\"u\" order by \"u\".\"o\", \"u\".\"r\" limit :limit");
        assertThat(c.params()).containsEntry("p2", 2).containsEntry("p3", "Others");
        assertThat(c.warnings()).anySatisfy(w -> assertThat(w).contains("Others"));
        assertThat(compile(query, MySqlDialect.INSTANCE).sql()).contains("from `q2` as `x` where `x`.`w0` < :p1)")
                .contains("union all select :p3 as `c0`");
        assertThat(compile(query, SqlServerDialect.INSTANCE).sql()).contains("select top (:limit) [u].[c0]")
                .contains("group by [t0].[segment] having sum([t0].[units]) > :p0");

        Compiled sorted = compile("'dimensions': [{'field': 'day'}], 'measures': [{'field': 'units'}], 'sort': "
                + "[{'field': 'units__sum', 'direction': 'ASC'}], 'topN': {'field': 'units__sum', 'n': 3, "
                + "'others': true}");
        assertThat(sorted.sql()).as("a date dimension becomes text for the Others label")
                .contains("cast(\"x\".\"a0\" as text) as \"c0\"").endsWith("order by \"u\".\"o\", \"u\".\"c1\" asc "
                        + "nulls last limit :limit");
        assertThat(sorted.columns().getFirst().dataType()).isEqualTo(DataKind.TEXT);
    }

    @Test
    void topNPerGroupAndHavingOnOtherMeasures() {
        Compiled c = compile("'dimensions': [{'field': 'segment'}, {'field': 'day', 'timeGrain': 'YEAR'}], "
                + "'measures': [{'field': 'units'}], 'topN': {'field': 'units', 'n': 1, 'direction': 'BOTTOM', "
                + "'partitionBy': ['segment']}");
        assertThat(c.sql()).isEqualTo("with \"q1\" as (select \"t0\".\"segment\" as \"a0\", cast(date_trunc('year', "
                + "\"t0\".\"day\") as date) as \"a1\", sum(\"t0\".\"units\") as \"a2\" from \"analytics\".\"kpi_fact\" as "
                + "\"t0\" group by 1, 2), \"q3\" as (select \"x\".*, row_number() over (partition by \"x\".\"a0\" order "
                + "by \"x\".\"a2\" asc nulls last, \"x\".\"a1\" asc nulls last) as \"rn\" from \"q1\" as \"x\") select "
                + "\"x\".\"a0\" as \"c0\", \"x\".\"a1\" as \"c1\", \"x\".\"a2\" as \"c2\" from \"q3\" as \"x\" where "
                + "\"x\".\"rn\" <= :p0 order by \"x\".\"a0\" asc nulls last, \"x\".\"rn\" asc nulls last limit :limit");

        Compiled hidden = compile("'dimensions': [{'field': 'segment'}], 'measures': [{'field': 'units'}], "
                + "'having': [{'field': 'id', 'aggregation': 'COUNT_DISTINCT', 'operator': 'BETWEEN', "
                + "'values': [2, 3]}], 'topN': {'field': 'id', 'aggregation': 'COUNT', 'n': 1}");
        assertThat(hidden.sql()).as("measures the query does not show")
                .contains("having count(distinct \"t0\".\"id\") between :p0 and :p1")
                .contains("count(\"t0\".\"id\") as \"a2\"").contains("order by \"x\".\"a2\" desc nulls last");
        assertThat(hidden.columns()).hasSize(2);

        Compiled plain = compile("'dimensions': [{'field': 'segment'}], 'measures': [{'field': 'units'}], "
                + "'having': [{'field': 'units__sum', 'operator': 'IS_NOT_NULL'}]");
        assertThat(plain.sql()).as("HAVING alone keeps the simple statement").startsWith("select ")
                .contains("group by 1 having sum(\"t0\".\"units\") is not null order by");
    }

    @Test
    void havingAndTopNMistakes() {
        String base = "'dimensions': [{'field': 'segment'}], 'measures': [{'field': 'units'}], ";
        assertThat(error(base + "'having': [{'field': 'segment', 'operator': 'EQ', 'values': ['a']}]").code())
                .isEqualTo("NOT_A_MEASURE");
        assertThat(error(base + "'having': [{'field': 'units', 'operator': 'STARTS_WITH', 'values': ['1']}]").code())
                .isEqualTo("OPERATOR_NOT_ALLOWED");
        assertThat(error(base + "'having': [{'field': 'units', 'values': [1]}]").code()).isEqualTo("INVALID_FILTER");
        assertThat(compile(base + "'having': [{'operator': 'GT', 'values': [1]}]").sql()).as("no field: rows")
                .contains("having count(*) > :p0");
        assertThat(error(base + "'having': [{'field': 'nope', 'operator': 'GT', 'values': [1]}]").path())
                .isEqualTo("having[0]");
        assertThat(error(base + "'having': [{'field': 'units', 'operator': 'GT', 'values': [{'a': 1}]}]").code())
                .isEqualTo("INVALID_FILTER_VALUE");
        assertThat(error(base + "'topN': {'field': 'units', 'n': 0}").code()).isEqualTo("INVALID_TOP_N");
        assertThat(error(base + "'topN': {'field': 'units', 'n': 1001}").code()).isEqualTo("INVALID_TOP_N");
        assertThat(error(base + "'topN': {'n': 3}").code()).isEqualTo("INVALID_TOP_N");
        assertThat(error(base + "'topN': {'field': 'units', 'n': 3, 'partitionBy': ['segment']}").code())
                .isEqualTo("INVALID_TOP_N");
        assertThat(error("'measures': [{'field': 'units'}], 'topN': {'field': 'units', 'n': 3}").code())
                .isEqualTo("INVALID_TOP_N");
        ApiError others = error("'dimensions': [{'field': 'segment'}, {'field': 'id'}], 'measures': [{'field': "
                + "'units'}], 'topN': {'field': 'units', 'n': 3, 'others': true}");
        assertThat(others.code()).isEqualTo("INVALID_TOP_N");
        assertThat(others.path()).isEqualTo("topN");
        assertThat(error(base + "'topN': {'field': 'units', 'n': 3, 'partitionBy': ['nope']}").code())
                .isEqualTo("NOT_A_DIMENSION");
        String many = String.join(", ", java.util.Collections.nCopies(21, "{'field': 'units', 'operator': 'GT', "
                + "'values': [1]}"));
        assertThat(error(base + "'having': [" + many + "]").code()).isEqualTo("TOO_MANY_ITEMS");
    }

    // ---- calculated fields --------------------------------------------------------------------------------------

    @Test
    void calculatedFieldsAsDimensionsMeasuresAndFilters() {
        String query = "'dimensions': [{'field': 'band'}], 'measures': [{'field': 'units'}], 'calculatedFields': "
                + "[{'name': 'band', 'expression': 'IF([units] > 10, `big`, `small`)'}]";
        assertThat(compile(query).sql()).isEqualTo("select case when (\"t0\".\"units\" > :p0) then cast(:p1 as text) "
                + "else cast(:p2 as text) end as \"c0\", sum(\"t0\".\"units\") as \"c1\" from \"analytics\".\"kpi_fact\" "
                + "as \"t0\" group by 1 order by \"c0\" asc nulls last limit :limit");
        assertThat(compile(query).params()).containsEntry("p0", 10).containsEntry("p1", "big");
        assertThat(compile(query, SqlServerDialect.INSTANCE).sql()).as("SQL Server groups by a cross-applied value")
                .isEqualTo("select top (:limit) * from (select [k0].[v] as [c0], sum([t0].[units]) as [c1] from "
                        + "[analytics].[kpi_fact] as [t0] cross apply (select case when ([t0].[units] > :p0) then :p1 "
                        + "else :p2 end as [v]) as [k0] group by [k0].[v]) [q] order by case when [c0] is null then 1 "
                        + "else 0 end, [c0] asc");
        assertThat(compile(query, MySqlDialect.INSTANCE).sql()).contains("group by 1");

        Compiled ratio = compile("'dimensions': [{'field': 'month'}], 'measures': [{'field': 'ratio'}, {'field': "
                + "'double', 'aggregation': 'AVG'}], 'filters': [{'field': 'recent', 'operator': 'EQ', 'values': "
                + "[true]}], 'calculatedFields': [{'name': 'ratio', 'expression': 'SUM([units]) / COUNT()', "
                + "'label': 'Ratio', 'format': 'PERCENT'}, {'name': 'double', 'expression': '[units] * 2'}, "
                + "{'name': 'month', 'expression': 'DATE_TRUNC(`month`, [day])'}, {'name': 'recent', 'expression': "
                + "'[day] >= `2024-01-01`'}, {'name': 'unused', 'expression': '[region]'}]");
        assertThat(ratio.sql()).contains("(cast(sum(\"t0\".\"units\") as numeric) / nullif(count(*), 0)) as \"c1\"")
                .contains("avg((\"t0\".\"units\" * :p").contains("(\"t0\".\"day\" >= cast(:p")
                .as("an unused calculated field joins nothing").doesNotContain("customer");
        assertThat(ratio.columns()).extracting(ResultColumn::name).containsExactly("month", "ratio", "double__avg");
        assertThat(ratio.columns().get(1).label()).isEqualTo("Ratio");
        assertThat(ratio.columns().get(1).format()).isEqualTo(FieldFormat.PERCENT);
        assertThat(ratio.columns().get(0).dataType()).isEqualTo(DataKind.DATE);
        assertThat(ratio.columns().get(2).label()).isEqualTo("Avg of Double");

        Compiled grained = compile("'dimensions': [{'field': 'when', 'timeGrain': 'YEAR'}], 'measures': "
                + "[{'aggregation': 'COUNT'}], 'calculatedFields': [{'name': 'when', 'expression': "
                + "'COALESCE([day], TODAY())'}]");
        assertThat(grained.sql()).contains("date_trunc('year', coalesce(\"t0\".\"day\", cast(:p0 as date)))");
        assertThat(grained.params()).containsEntry("p0", "2026-05-14");
    }

    @Test
    void datasetCalculatedFieldsUseTheirSettings() {
        datasetCalc("double_units", "[units] * 2", FieldRole.MEASURE, Aggregation.MAX);
        datasetCalc("avg_units", "SUM([units]) / COUNT()", FieldRole.MEASURE, Aggregation.NONE);
        datasetCalc("big", "[double_units] > 40", FieldRole.DIMENSION, Aggregation.NONE);
        Compiled c = compile("'dimensions': [{'field': 'big'}], 'measures': [{'field': 'double_units'}, "
                + "{'field': 'avg_units', 'modifier': {'type': 'RANK'}}], 'sort': [{'field': 'avg_units__rank'}]");
        assertThat(c.sql()).contains("max((\"t0\".\"units\" * :p").contains("rank() over (order by \"x\".\"a2\" desc");
        assertThat(c.columns()).extracting(ResultColumn::name).containsExactly("big", "double_units__max",
                "avg_units__rank");
        assertThat(c.columns().get(0).label()).isEqualTo("Label big");
        assertThat(c.columns().get(0).dataType()).isEqualTo(DataKind.BOOLEAN);

        assertThat(QueryCompiler.describe(dataset(), null, "big"))
                .isEqualTo(new QueryCompiler.FormulaInfo(DataKind.BOOLEAN, false, List.of("double_units")));
        assertThat(QueryCompiler.describe(dataset(), plans, "avg_units").aggregate()).isTrue();

        ApiError clash = error("'measures': [{'field': 'x'}], 'calculatedFields': [{'name': 'avg_units', "
                + "'expression': '[units]'}]");
        assertThat(clash.code()).isEqualTo("NAME_CONFLICT");
        assertThat(clash.path()).startsWith("calculatedFields[0]");
        assertThat(error("'measures': [{'field': 'avg_units', 'aggregation': 'SUM'}]").code())
                .isEqualTo("INVALID_AGGREGATION");
        assertThat(error("'dimensions': [{'field': 'avg_units'}]").code()).isEqualTo("AGGREGATE_AS_DIMENSION");
        assertThat(error("'dimensions': [{'field': 'double_units', 'timeGrain': 'YEAR'}]").code())
                .isEqualTo("INVALID_TIME_GRAIN");
    }

    @Test
    void calculatedFieldMistakes() {
        String base = "'measures': [{'field': 'x'}], 'calculatedFields': ";
        ApiError unknown = error(base + "[{'name': 'x', 'expression': 'SUM([units]) + [nope]'}]");
        assertThat(unknown).isEqualTo(new ApiError("UNKNOWN_FIELD", "There is no field 'nope'",
                "calculatedFields[0].expression", "x", 15, 6));
        assertThat(error(base + "[{'name': '1x', 'expression': '[units]'}]").code()).isEqualTo("INVALID_NAME");
        assertThat(error(base + "[{'name': 'x', 'label': '" + "l".repeat(201) + "', 'expression': '[units]'}]").code())
                .isEqualTo("INVALID_NAME");
        assertThat(error(base + "[{'name': 'segment', 'expression': '[units]'}]").code()).isEqualTo("NAME_CONFLICT");
        assertThat(error(base + "[{'name': 'x', 'expression': '[units]'}, {'name': 'x', 'expression': '[id]'}]")
                .code()).isEqualTo("NAME_CONFLICT");
        assertThat(error(base + "[{'name': 'x', 'expression': '[y]'}, {'name': 'y', 'expression': '[x]'}]").code())
                .isEqualTo("CIRCULAR_REFERENCE");
        assertThat(error(base + "[{'name': 'x', 'expression': ''}]").code()).isEqualTo("EMPTY_FORMULA");
        assertThat(compile(base + "[{'name': 'x', 'expression': '[segment]'}]").columns().getFirst().name())
                .as("text is counted").isEqualTo("x__count");
        assertThat(error("'measures': [{'field': 'x', 'aggregation': 'NONE'}], 'calculatedFields': [{'name': 'x', "
                + "'expression': '[units]'}]").code()).isEqualTo("INVALID_AGGREGATION");
        assertThat(error("'measures': [{'aggregation': 'COUNT'}], 'filters': [{'field': 'x', 'operator': 'GT', "
                + "'values': [1]}], 'calculatedFields': [{'name': 'x', 'expression': 'SUM([units])'}]").code())
                .isEqualTo("AGGREGATE_IN_FILTER");
        String many = String.join(", ", java.util.stream.IntStream.range(0, 51)
                .mapToObj(i -> "{'name': 'f" + i + "', 'expression': '[units]'}").toList());
        assertThat(error(base + "[" + many + "]").code()).isEqualTo("TOO_MANY_ITEMS");
    }

    // ---- security -----------------------------------------------------------------------------------------------

    @Test
    void rowSecurityIsInsideTheFirstStage() {
        restrict("f", "segment", "A", "B");
        Compiled c = compile(SEGMENT_MONTH + "'measures': [{'field': 'units', 'modifier': {'type': "
                + "'PERCENT_OF_TOTAL'}}], 'topN': {'field': 'units', 'n': 1, 'partitionBy': ['segment']}");
        String q1 = c.sql().substring(0, c.sql().indexOf("\"q2\""));
        assertThat(q1).contains("\"t0\".\"segment\" in (");
        assertThat(c.security().rowFilters()).hasSize(1);
    }

    @Test
    void maskedAndHiddenFieldsCannotLeak() {
        policy("f", "units", ColumnAction.MASK_FULL);
        policy("c", "email", ColumnAction.HIDE);
        ApiErrorsException sum = failure("'measures': [{'field': 'x'}], 'calculatedFields': [{'name': 'x', "
                + "'expression': 'SUM([units])'}]");
        assertThat(sum.status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(sum.errors().getFirst()).isEqualTo(new ApiError("FIELD_MASKED", sum.getMessage(),
                "calculatedFields[0].expression", "x", 4, 7));
        assertThat(failure("'dimensions': [{'field': 'segment'}], 'measures': [{'aggregation': 'COUNT'}], "
                + "'topN': {'field': 'units', 'n': 1}").errors().getFirst().code()).isEqualTo("FIELD_MASKED");
        assertThat(failure("'dimensions': [{'field': 'segment'}], 'measures': [{'aggregation': 'COUNT'}], "
                + "'having': [{'field': 'units', 'aggregation': 'MAX', 'operator': 'GT', 'values': [1]}]")
                .errors().getFirst().path()).isEqualTo("having[0]");
        ApiErrorsException hidden = failure("'measures': [{'field': 'x'}], 'calculatedFields': [{'name': 'x', "
                + "'expression': 'COUNT([email])'}]");
        assertThat(hidden.status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(hidden.errors().getFirst().code()).isEqualTo("FIELD_HIDDEN");

        Compiled counted = compile("'dimensions': [{'field': 'day', 'timeGrain': 'YEAR'}], 'measures': [{'field': "
                + "'x'}, {'field': 'units', 'aggregation': 'COUNT', 'modifier': {'type': 'RUNNING_TOTAL'}}], "
                + "'calculatedFields': [{'name': 'x', 'expression': 'COUNT_DISTINCT([units])'}]");
        assertThat(counted.sql()).contains("count(distinct \"t0\".\"units\")").contains("count(\"t0\".\"units\")");
    }

    @Test
    void queriesWithoutTheNewPartsCompileAsBefore() {
        Compiled c = compile("'dimensions': [{'field': 'segment'}], 'measures': [{'field': 'units'}]");
        assertThat(c.sql()).isEqualTo("select \"t0\".\"segment\" as \"c0\", sum(\"t0\".\"units\") as \"c1\" from "
                + "\"analytics\".\"kpi_fact\" as \"t0\" group by 1 order by \"c0\" asc nulls last limit :limit");
        QueryDefinition parsed = q("'measures': [{'field': 'units', 'modifier': null}], 'having': null, 'topN': null,"
                + " 'calculatedFields': null");
        assertThat(parsed.having()).isEmpty();
        assertThat(parsed.calculatedFields()).isEmpty();
        assertThat(parsed.topN()).isNull();
        assertThat(parsed.withDatasetId(9L).measures()).isEqualTo(parsed.measures());
        assertThat(parsed.withExtraFilters(List.of()).calculatedFields()).isEmpty();
    }

    @Test
    void oracleTopNWithOthersHasNoTableAsAndFetchFirst() {
        String query = "'dimensions': [{'field': 'segment'}], 'measures': [{'field': 'units'}, {'field': 'units', "
                + "'modifier': {'type': 'PERCENT_OF_TOTAL'}}], 'having': [{'field': 'units__sum', 'operator': 'GT', "
                + "'values': [5]}, {'field': 'units__sum__percent_of_total', 'operator': 'LT', 'values': [0.5]}], "
                + "'topN': {'field': 'units', 'n': 2, 'others': true}";
        assertThat(compile(query, OracleDialect.INSTANCE).sql()).isEqualTo("with \"q1\" as (select \"t0\".\"segment\" "
                + "as \"a0\", sum(\"t0\".\"units\") as \"a1\" from \"analytics\".\"kpi_fact\" \"t0\" group by "
                + "\"t0\".\"segment\" having sum(\"t0\".\"units\") > :p0), \"q2\" as (select \"x\".*, (\"x\".\"a1\" / "
                + "nullif(sum(\"x\".\"a1\") over (), 0)) as \"w0\" from \"q1\" \"x\"), \"q3\" as (select \"x\".*, "
                + "row_number() over (order by \"x\".\"a1\" desc nulls last, \"x\".\"a0\" asc nulls last) as \"rn\" "
                + "from \"q2\" \"x\" where \"x\".\"w0\" < :p1) select \"u\".\"c0\", \"u\".\"c1\", \"u\".\"c2\" from "
                + "(select \"x\".\"a0\" as \"c0\", \"x\".\"a1\" as \"c1\", \"x\".\"w0\" as \"c2\", 0 as \"o\", "
                + "\"x\".\"rn\" as \"r\" from \"q3\" \"x\" where \"x\".\"rn\" <= :p2 union all select :p3 as \"c0\", "
                + "sum(\"x\".\"a1\") as \"c1\", null as \"c2\", 1 as \"o\", 0 as \"r\" from \"q3\" \"x\" where "
                + "\"x\".\"rn\" > :p2 having count(*) > 0) \"u\" order by \"u\".\"o\", \"u\".\"r\" fetch first :limit "
                + "rows only");
        assertThat(compile(query, SnowflakeDialect.INSTANCE).sql())
                .contains("union all select cast(:p3 as varchar) as \"c0\"").endsWith(" limit :limit");
        assertThat(compile(query, RedshiftDialect.INSTANCE).sql())
                .contains("(cast(\"x\".\"a1\" as double precision) / nullif(sum(\"x\".\"a1\") over (), 0))")
                .contains("union all select cast(:p3 as varchar(65535)) as \"c0\"");
        assertThat(compile(query, BigQueryDialect.INSTANCE).sql())
                .contains("safe_divide(`x`.`a1`, sum(`x`.`a1`) over ()) as `w0` from `q1` as `x`")
                .contains("union all select cast(:p3 as string) as `c0`");
        assertThat(compile(query, TrinoDialect.INSTANCE).sql())
                .contains("(cast(\"x\".\"a1\" as double) / nullif(sum(\"x\".\"a1\") over (), 0))");
    }

    @Test
    void previousPeriodOnTheNewEngines() {
        String query = "'dimensions': [{'field': 'day', 'timeGrain': 'MONTH'}], 'measures': [{'field': 'units', "
                + "'modifier': {'type': 'PREVIOUS_PERIOD_VALUE'}}]";
        assertThat(compile(query, OracleDialect.INSTANCE).sql()).isEqualTo("with \"q1\" as (select "
                + "trunc(\"t0\".\"day\", 'MM') as \"a0\", sum(\"t0\".\"units\") as \"a1\" from "
                + "\"analytics\".\"kpi_fact\" \"t0\" group by trunc(\"t0\".\"day\", 'MM')), \"q2\" as (select "
                + "\"x\".*, \"p0\".\"a1\" as \"w0\" from \"q1\" \"x\" left join \"q1\" \"p0\" on \"p0\".\"a0\" = "
                + "add_months(\"x\".\"a0\", -1)) select \"x\".\"a0\" as \"c0\", \"x\".\"w0\" as \"c1\" from "
                + "\"q2\" \"x\" order by \"x\".\"a0\" asc nulls last fetch first :limit rows only");
        assertThat(compile(query, SnowflakeDialect.INSTANCE).sql())
                .contains("on \"p0\".\"a0\" = cast(dateadd(month, -1, \"x\".\"a0\") as date)");
        assertThat(compile(query, RedshiftDialect.INSTANCE).sql())
                .contains("on \"p0\".\"a0\" = cast(dateadd(month, -1, \"x\".\"a0\") as date)");
        assertThat(compile(query, BigQueryDialect.INSTANCE).sql())
                .contains("on `p0`.`a0` = date_add(cast(`x`.`a0` as date), interval -1 month)");
        assertThat(compile(query, TrinoDialect.INSTANCE).sql())
                .contains("on \"p0\".\"a0\" = date_add('month', -1, cast(\"x\".\"a0\" as date))");
    }

    @Test
    void oracleGroupsAFormulaByACrossAppliedValue() {
        datasetCalc("short_seg", "CONCAT(LEFT([segment], 2), '-', RIGHT([segment], 1))", FieldRole.DIMENSION,
                Aggregation.NONE);
        String query = "'dimensions': [{'field': 'short_seg'}], 'measures': [{'field': 'units'}]";
        assertThat(compile(query, OracleDialect.INSTANCE).sql()).isEqualTo("select \"k0\".\"v\" as \"c0\", "
                + "sum(\"t0\".\"units\") as \"c1\" from \"analytics\".\"kpi_fact\" \"t0\" cross apply (select "
                + "(substr(\"t0\".\"segment\", 1, cast(trunc(:p0) as integer)) || :p1 || case when cast(trunc(:p2) as "
                + "integer) >= length(\"t0\".\"segment\") then \"t0\".\"segment\" when cast(trunc(:p2) as integer) > 0 "
                + "then substr(\"t0\".\"segment\", -cast(trunc(:p2) as integer)) end) as \"v\" from dual) \"k0\" group by "
                + "\"k0\".\"v\" order by \"c0\" asc nulls last fetch first :limit rows only");
        assertThat(compile(query, TrinoDialect.INSTANCE).sql()).contains("concat(coalesce(cast(substr("
                + "\"t0\".\"segment\", 1, cast(:p0 as integer)) as varchar), '')").contains("group by 1");
        assertThat(compile(query, BigQueryDialect.INSTANCE).sql())
                .contains("coalesce(cast(right(`t0`.`segment`, cast(:p2 as int64)) as string), '')");
    }
}
