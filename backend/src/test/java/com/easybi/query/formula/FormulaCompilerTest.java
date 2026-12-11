package com.easybi.query.formula;

import com.easybi.common.ApiError;
import com.easybi.common.ApiErrorsException;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.formula.FormulaCompiler.Ref;
import com.easybi.query.formula.FormulaCompiler.Result;
import com.easybi.query.formula.FormulaCompiler.Shape;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

/** Type checking, errors and per-dialect SQL of formulas, against an in-memory scope. */
class FormulaCompilerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 5, 14);

    private final Map<String, Ref> fields = new HashMap<>();
    private final List<Object> params = new ArrayList<>();

    @BeforeEach
    void scope() {
        column("units", "t0.units", DataKind.NUMBER, "f");
        column("segment", "t0.segment", DataKind.TEXT, "f");
        column("day", "t0.day", DataKind.DATE, "f");
        column("at", "t0.at", DataKind.TIMESTAMP, "f");
        column("vip", "t1.vip", DataKind.BOOLEAN, "c");
        fields.put("email", new Ref.Column("email", "t1.email", DataKind.TEXT, true, "c"));
        fields.put("secret", new Ref.Denied(HttpStatus.FORBIDDEN, "FIELD_HIDDEN", "Field 'secret' is hidden"));
        fields.put("double", new Ref.Calculated("double", "[units] * 2"));
        fields.put("quad", new Ref.Calculated("quad", "[double] + [double]"));
        fields.put("total", new Ref.Calculated("total", "SUM([units])"));
        fields.put("ping", new Ref.Calculated("ping", "[pong] + 1"));
        fields.put("pong", new Ref.Calculated("pong", "[ping] * 2"));
        fields.put("broken", new Ref.Calculated("broken", "[segment] * 2"));
        fields.put("leaky", new Ref.Calculated("leaky", "UPPER([email])"));
    }

    private void column(String name, String sql, DataKind kind, String table) {
        fields.put(name, new Ref.Column(name, sql, kind, false, table));
    }

    private final FormulaCompiler.Scope scope = new FormulaCompiler.Scope() {
        @Override
        public Ref resolve(String name) {
            return fields.get(name);
        }

        @Override
        public String bind(Object value) {
            params.add(value);
            return ":p" + (params.size() - 1);
        }
    };

    private Result pg(String formula) {
        return compile(formula, PostgresDialect.INSTANCE);
    }

    private Result compile(String formula, SqlDialect dialect) {
        params.clear();
        return FormulaCompiler.compile(formula, scope, dialect, TODAY);
    }

    private String sql(String formula, SqlDialect dialect) {
        return compile(formula, dialect).sql();
    }

    private ApiErrorsException failure(String formula) {
        try {
            pg(formula);
        } catch (ApiErrorsException e) {
            return e;
        }
        throw new AssertionError("expected an error for " + formula);
    }

    private ApiError error(String formula) {
        return failure(formula).errors().getFirst();
    }

    // ---- types and shapes ---------------------------------------------------------------------------------------

    @Test
    void rowFormulasCompileWithBoundLiterals() {
        Result r = pg("[units] * 2 + 0.5");
        assertThat(r.sql()).isEqualTo("((t0.units * :p0) + :p1)");
        assertThat(params).containsExactly(2, new BigDecimal("0.5"));
        assertThat(r.type()).isEqualTo(DataKind.NUMBER);
        assertThat(r.shape()).isEqualTo(Shape.ROW);
        assertThat(r.aggregate()).isFalse();
        assertThat(r.tables()).containsExactly("f");
        assertThat(r.references()).containsExactly("units");
        assertThat(pg("[units] + 12345678901").sql()).isEqualTo("(t0.units + :p0)");
        assertThat(params).containsExactly(new BigDecimal("12345678901"));
        assertThat(pg("[units] * 2.000").sql()).isEqualTo("(t0.units * :p0)");
        assertThat(params).containsExactly(2);
    }

    @Test
    void aggregateFormulasTrackTablesAndRowCounts() {
        Result r = pg("SUM([units]) / COUNT()");
        assertThat(r.sql()).isEqualTo("(cast(sum(t0.units) as numeric) / nullif(count(*), 0))");
        assertThat(r.shape()).isEqualTo(Shape.AGGREGATE);
        assertThat(r.aggregate()).isTrue();
        assertThat(r.countsRows()).isTrue();
        assertThat(r.additiveTables()).containsExactly("f");

        Result max = pg("MAX([day])");
        assertThat(max.type()).isEqualTo(DataKind.DATE);
        assertThat(max.additiveTables()).as("MIN and MAX are safe from fan-out").isEmpty();
        assertThat(pg("MIN([segment])").type()).isEqualTo(DataKind.TEXT);
        assertThat(pg("AVG([units])").sql()).isEqualTo("avg(t0.units)");
        assertThat(pg("COUNT([vip])").sql()).isEqualTo("count(t1.vip)");
        assertThat(pg("COUNT_DISTINCT([segment])").sql()).isEqualTo("count(distinct t0.segment)");
        assertThat(pg("SUM([units]) + 1").shape()).as("constants mix with anything").isEqualTo(Shape.AGGREGATE);
    }

    @Test
    void calculatedFieldsExpandInPlace() {
        Result r = pg("[quad] - 1");
        assertThat(r.sql()).isEqualTo("(((t0.units * :p0) + (t0.units * :p1)) - :p2)");
        assertThat(params).containsExactly(2, 2, 1);
        assertThat(r.references()).as("only the fields named directly").containsExactly("quad");
        assertThat(pg("[total] * 2").aggregate()).isTrue();
    }

    @Test
    void conditionsAndBooleanValues() {
        assertThat(pg("[units] > 1 AND NOT [vip]").sql()).isEqualTo("(((t0.units > :p0) and (not (t1.vip))))");
        assertThat(pg("[vip] = TRUE").sql()).isEqualTo("((t1.vip = true))");
        assertThat(pg("[segment] IS NULL OR [units] IS NOT NULL").type()).isEqualTo(DataKind.BOOLEAN);
        assertThat(pg("[segment] NOT IN ('a', 'b')").sql())
                .isEqualTo("((t0.segment not in (cast(:p0 as text), cast(:p1 as text))))");
        assertThat(pg("IF([vip], 'yes', 'no')").sql())
                .isEqualTo("case when (t1.vip) then cast(:p0 as text) else cast(:p1 as text) end");
        assertThat(pg("IF([units] > 1, [units])").sql()).isEqualTo("case when (t0.units > :p0) then t0.units end");
        assertThat(pg("CASE [segment] WHEN 'a' THEN 1 WHEN 'b' THEN 2 ELSE NULL END").type())
                .isEqualTo(DataKind.NUMBER);
        assertThat(pg("CASE WHEN [vip] THEN [day] ELSE [at] END").type()).as("dates and timestamps mix")
                .isEqualTo(DataKind.TIMESTAMP);
        assertThat(pg("IF([units] > 1, NULL)").type()).as("all NULL reads as text").isEqualTo(DataKind.TEXT);
        assertThat(pg("COALESCE([vip], [units] > 2)").sql()).isEqualTo("coalesce(t1.vip, ((t0.units > :p0)))");
    }

    @Test
    void textLiteralsBecomeDatesWhereADateIsExpected() {
        assertThat(pg("[day] >= '2024-01-01'").sql()).isEqualTo("((t0.day >= cast(:p0 as date)))");
        assertThat(params).containsExactly("2024-01-01");
        assertThat(pg("'2024-01-01' < [day]").sql()).isEqualTo("((cast(:p0 as date) < t0.day))");
        assertThat(pg("[at] > '2024-01-01 10:30:00'").sql()).isEqualTo("((t0.at > cast(:p0 as timestamp)))");
        assertThat(params).containsExactly("2024-01-01T10:30");
        assertThat(pg("[day] IN ('2024-01-01')").sql()).isEqualTo("((t0.day in (cast(:p0 as date))))");
        assertThat(pg("CASE [day] WHEN '2024-01-01' THEN 1 END").sql())
                .isEqualTo("case t0.day when cast(:p0 as date) then :p1 end");
        assertThat(pg("DATEDIFF('day', '2024-01-01', [day])").sql())
                .isEqualTo("(cast(t0.day as date) - cast(cast(:p0 as date) as date))");
        assertThat(pg("YEAR(TODAY()) + [units]").sql()).isEqualTo("(cast(extract(year from cast(:p0 as date)) as integer) + t0.units)");
        assertThat(params).containsExactly("2026-05-14");
    }

    // ---- every function, on every engine ------------------------------------------------------------------------

    @Test
    void functionsOnPostgres() {
        SqlDialect d = PostgresDialect.INSTANCE;
        assertThat(sql("CONCAT([segment], '-', [units])", d))
                .isEqualTo("concat(t0.segment, cast(:p0 as text), t0.units)");
        assertThat(sql("UPPER([segment]) = LOWER([segment])", d)).isEqualTo("((upper(t0.segment) = lower(t0.segment)))");
        assertThat(sql("LENGTH(TRIM([segment]))", d)).isEqualTo("length(trim(t0.segment))");
        assertThat(sql("LEFT([segment], 2) = RIGHT([segment], 1)", d))
                .isEqualTo("((left(t0.segment, cast(:p0 as integer)) = right(t0.segment, cast(:p1 as integer))))");
        assertThat(sql("YEAR([day]) + QUARTER([day]) + MONTH([day]) + DAY([at])", d)).isEqualTo(
                "(((cast(extract(year from t0.day) as integer) + cast(extract(quarter from t0.day) as integer)) "
                        + "+ cast(extract(month from t0.day) as integer)) + cast(extract(day from t0.at) as integer))");
        assertThat(sql("DATE_TRUNC('Month', [day])", d)).isEqualTo("cast(date_trunc('month', t0.day) as date)");
        assertThat(sql("DATEDIFF('week', [day], [at])", d))
                .isEqualTo("((cast(t0.at as date) - cast(t0.day as date)) / 7)");
        assertThat(sql("DATEDIFF('month', [day], [at])", d)).contains("extract(year from").contains("* 12");
        assertThat(sql("DATEDIFF('year', [day], [at])", d))
                .isEqualTo("cast((extract(year from t0.at) - extract(year from t0.day)) as integer)");
        assertThat(sql("DATEDIFF('quarter', [day], [at])", d)).contains("quarter");
        assertThat(sql("ROUND([units] / 3, 2)", d))
                .isEqualTo("round(cast((cast(t0.units as numeric) / nullif(:p0, 0)) as numeric), 2)");
        assertThat(sql("ROUND([units])", d)).isEqualTo("round(cast(t0.units as numeric), 0)");
        assertThat(sql("ABS([units]) + FLOOR([units]) + CEIL([units])", d))
                .isEqualTo("((abs(t0.units) + floor(t0.units)) + ceil(t0.units))");
        assertThat(sql("- [units]", d)).isEqualTo("(- t0.units)");
        assertThat(sql("NULLIF([units], 0)", d)).isEqualTo("nullif(t0.units, :p0)");
    }

    @Test
    void functionsOnMySql() {
        SqlDialect d = MySqlDialect.INSTANCE;
        assertThat(sql("CONCAT([segment], '-', [units])", d)).isEqualTo("concat_ws('', t0.segment, :p0, t0.units)");
        assertThat(sql("LENGTH(TRIM([segment]))", d)).isEqualTo("char_length(trim(t0.segment))");
        assertThat(sql("LEFT([segment], 2)", d)).isEqualTo("left(t0.segment, cast(:p0 as signed))");
        assertThat(sql("YEAR([day]) + QUARTER([day]) + MONTH([day]) + DAY([day])", d))
                .isEqualTo("(((year(t0.day) + quarter(t0.day)) + month(t0.day)) + dayofmonth(t0.day))");
        assertThat(sql("DATEDIFF('day', [day], [at])", d)).isEqualTo("datediff(t0.at, t0.day)");
        assertThat(sql("DATEDIFF('week', [day], [at])", d)).isEqualTo("truncate(datediff(t0.at, t0.day) / 7, 0)");
        assertThat(sql("DATEDIFF('month', [day], [at])", d)).contains("year(t0.at)").contains("month(t0.day)");
        assertThat(sql("DATEDIFF('quarter', [day], [at])", d)).contains("quarter(t0.at)");
        assertThat(sql("DATEDIFF('year', [day], [at])", d)).isEqualTo("(year(t0.at) - year(t0.day))");
        assertThat(sql("[at] > '2024-01-01 10:00:00'", d)).isEqualTo("((t0.at > cast(:p0 as datetime)))");
        assertThat(params.getFirst()).isEqualTo(LocalDateTime.of(2024, 1, 1, 10, 0));
        assertThat(sql("[day] > '2024-01-01'", d)).isEqualTo("((t0.day > cast(:p0 as date)))");
        assertThat(params.getFirst()).isEqualTo(LocalDate.of(2024, 1, 1));
        assertThat(sql("[units] / 2", d)).isEqualTo("(t0.units / nullif(:p0, 0))");
        assertThat(sql("CEIL([units]) + ROUND([units], 1)", d)).isEqualTo("(ceil(t0.units) + round(t0.units, 1))");
        assertThat(sql("[vip] = FALSE", d)).isEqualTo("((t1.vip = false))");
    }

    @Test
    void functionsOnSqlServer() {
        SqlDialect d = SqlServerDialect.INSTANCE;
        assertThat(sql("[units] > 1", d)).as("a condition used as a value becomes a bit").isEqualTo(
                "case when (t0.units > :p0) then cast(1 as bit) when not ((t0.units > :p0)) then cast(0 as bit) end");
        assertThat(sql("IF([vip], 1, 0)", d)).isEqualTo("case when (t1.vip = 1) then :p0 else :p1 end");
        assertThat(sql("[vip] = TRUE", d)).contains("(t1.vip = cast(1 as bit))");
        assertThat(sql("NOT [vip] AND [units] > 1", d)).startsWith("case when ((not (t1.vip = 1)) and (t0.units > :p0))");
        assertThat(sql("CONCAT([segment], 'x')", d)).isEqualTo("concat(t0.segment, :p0)");
        assertThat(sql("LENGTH(TRIM([segment]))", d)).isEqualTo("len(ltrim(rtrim(t0.segment)))");
        assertThat(sql("LEFT([segment], 2)", d)).isEqualTo("left(t0.segment, cast(:p0 as int))");
        assertThat(sql("QUARTER([day]) + DAY([day]) + YEAR([day]) + MONTH([day])", d))
                .isEqualTo("(((datepart(quarter, t0.day) + day(t0.day)) + year(t0.day)) + month(t0.day))");
        assertThat(sql("DATEDIFF('month', [day], [at])", d)).isEqualTo("datediff(month, t0.day, t0.at)");
        assertThat(sql("DATEDIFF('week', [day], [at])", d)).isEqualTo("(datediff(day, t0.day, t0.at) / 7)");
        assertThat(sql("[units] / 2", d)).isEqualTo("(cast(t0.units as float) / nullif(:p0, 0))");
        assertThat(sql("CEIL([units])", d)).isEqualTo("ceiling(t0.units)");
        assertThat(sql("[at] > '2024-01-01 10:00:00'", d)).startsWith("case when (t0.at > cast(:p0 as datetime2)) then cast(1 as bit)");
        assertThat(sql("AVG([units])", d)).isEqualTo(SqlServerDialect.INSTANCE.avg("t0.units"));
        assertThat(sql("DATE_TRUNC('year', [day])", d)).isEqualTo(d.timeGrain(
                com.easybi.query.QueryDefinition.TimeGrain.YEAR, "t0.day"));
    }

    // ---- errors -------------------------------------------------------------------------------------------------

    @Test
    void unknownAndForbiddenFieldsAreReportedWhereTheyAre() {
        ApiError unknown = error("SUM([units]) + [nope]");
        assertThat(unknown).isEqualTo(new ApiError("UNKNOWN_FIELD", "There is no field 'nope'", null, null, 15, 6));

        ApiErrorsException hidden = failure("UPPER([secret])");
        assertThat(hidden.status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(hidden.errors().getFirst().code()).isEqualTo("FIELD_HIDDEN");
        assertThat(hidden.errors().getFirst().position()).isEqualTo(6);

        ApiErrorsException masked = failure("LENGTH([email])");
        assertThat(masked.status()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(masked.errors().getFirst().code()).isEqualTo("FIELD_MASKED");
        assertThat(error("COUNT(UPPER([email]))").code()).as("only the field itself can be counted")
                .isEqualTo("FIELD_MASKED");
        assertThat(error("[email] IS NULL").code()).isEqualTo("FIELD_MASKED");
        assertThat(pg("COUNT([email])").sql()).isEqualTo("count(t1.email)");
        assertThat(pg("COUNT_DISTINCT([email])").sql()).isEqualTo("count(distinct t1.email)");

        ApiError viaCalculated = error("[leaky] = 'X'");
        assertThat(viaCalculated.code()).isEqualTo("FIELD_MASKED");
        assertThat(viaCalculated.field()).as("the formula the problem is in").isEqualTo("leaky");
        assertThat(viaCalculated.position()).isEqualTo(6);
        ApiError brokenInside = error("[broken] + 1");
        assertThat(brokenInside.code()).isEqualTo("TYPE_MISMATCH");
        assertThat(brokenInside.field()).isEqualTo("broken");
    }

    @Test
    void cyclesAndDepthAreRejected() {
        ApiError cycle = error("[ping]");
        assertThat(cycle.code()).isEqualTo("CIRCULAR_REFERENCE");
        assertThat(cycle.message()).contains("ping -> pong -> ping");
        for (int i = 0; i < 12; i++) {
            fields.put("c" + i, new Ref.Calculated("c" + i, "[c" + (i + 1) + "] + 1"));
        }
        fields.put("c12", new Ref.Calculated("c12", "[units]"));
        assertThat(error("[c0]").code()).isEqualTo("FORMULA_TOO_COMPLEX");
        assertThat(pg("[c4]").sql()).contains("t0.units");
        assertThat(error("[units] IN (" + "1, ".repeat(1000) + "1)").code()).isEqualTo("FORMULA_TOO_COMPLEX");
    }

    @Test
    void expansionAcrossReferenceLevelsIsBounded() {
        // Each level refers to the one below 200 times: 200^10 nodes once expanded, unless the compiler stops it.
        fields.put("e0", new Ref.Calculated("e0", "[units]"));
        for (int i = 1; i <= 10; i++) {
            fields.put("e" + i, new Ref.Calculated("e" + i, ("[e" + (i - 1) + "] + ").repeat(199) + "[e" + (i - 1) + "]"));
        }
        long start = System.nanoTime();
        ApiError tooBig = error("[e10]");
        assertThat(tooBig.code()).isEqualTo("FORMULA_TOO_COMPLEX");
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(5));
        assertThat(pg("[e1]").sql()).contains("t0.units");
    }

    @Test
    void expandedSqlLengthIsBounded() {
        // Few nodes, but each level doubles the SQL text.
        fields.put("w0", new Ref.Calculated("w0", "[segment]"));
        for (int i = 1; i <= 10; i++) {
            fields.put("w" + i, new Ref.Calculated("w" + i, ("CONCAT([w" + (i - 1) + "], [w" + (i - 1) + "])")));
        }
        fields.put("long", new Ref.Column("long", "t0." + "x".repeat(200), DataKind.TEXT, false, "f"));
        fields.put("w0", new Ref.Calculated("w0", "[long]"));
        assertThat(error("[w10]").code()).isEqualTo("FORMULA_TOO_COMPLEX");
    }

    @Test
    void typeAndShapeErrorsHaveCodes() {
        Map<String, String> cases = new java.util.LinkedHashMap<>();
        cases.put("[segment] + 1", "TYPE_MISMATCH");
        cases.put("-[segment]", "TYPE_MISMATCH");
        cases.put("NOT [units]", "TYPE_MISMATCH");
        cases.put("[units] AND [vip]", "TYPE_MISMATCH");
        cases.put("[vip] OR [segment]", "TYPE_MISMATCH");
        cases.put("[vip] > TRUE", "TYPE_MISMATCH");
        cases.put("[units] = 'a'", "TYPE_MISMATCH");
        cases.put("[segment] IN (1)", "TYPE_MISMATCH");
        cases.put("[day] > 'soon'", "TYPE_MISMATCH");
        cases.put("IF([units], 1, 2)", "TYPE_MISMATCH");
        cases.put("IF([vip], 1, 'x')", "TYPE_MISMATCH");
        cases.put("CASE WHEN [units] THEN 1 END", "TYPE_MISMATCH");
        cases.put("CASE [segment] WHEN 1 THEN 1 END", "TYPE_MISMATCH");
        cases.put("UPPER([units])", "TYPE_MISMATCH");
        cases.put("LEFT([segment], 'x')", "TYPE_MISMATCH");
        cases.put("YEAR([units])", "TYPE_MISMATCH");
        cases.put("ROUND([segment])", "TYPE_MISMATCH");
        cases.put("SUM([segment])", "TYPE_MISMATCH");
        cases.put("MAX([vip])", "TYPE_MISMATCH");
        cases.put("[segment] = NULL", "USE_IS_NULL");
        cases.put("NULLIF([units], NULL)", "USE_IS_NULL");
        cases.put("SUM([units]) + [units]", "MIXED_AGGREGATION");
        cases.put("SUM(COUNT())", "NESTED_AGGREGATE");
        cases.put("FOO(1)", "UNKNOWN_FUNCTION");
        cases.put("IF([vip])", "WRONG_ARGUMENT_COUNT");
        cases.put("CONCAT([segment])", "WRONG_ARGUMENT_COUNT");
        cases.put("ROUND([units], 1, 2)", "WRONG_ARGUMENT_COUNT");
        cases.put("TODAY(1)", "WRONG_ARGUMENT_COUNT");
        cases.put("DATE_TRUNC('hour', [day])", "INVALID_ARGUMENT");
        cases.put("DATE_TRUNC([segment], [day])", "INVALID_ARGUMENT");
        cases.put("ROUND([units], 11)", "INVALID_ARGUMENT");
        cases.put("ROUND([units], 1.5)", "INVALID_ARGUMENT");
        cases.put("ROUND([units], [units])", "INVALID_ARGUMENT");
        cases.put("1 + 2", "CONSTANT_FORMULA");
        cases.put("TODAY()", "CONSTANT_FORMULA");
        cases.forEach((formula, code) -> assertThat(error(formula).code()).as(formula).isEqualTo(code));

        assertThat(error("FOO(1)").message()).contains("Available: ABS, AVG");
        assertThat(error("FOO(1)").length()).isEqualTo(3);
        assertThat(error("IF([vip])").message()).isEqualTo("IF takes 2 to 3 arguments, not 1");
        assertThat(error("CONCAT([segment])").message()).isEqualTo("CONCAT takes at least 2 arguments, not 1");
        assertThat(error("UPPER()").message()).isEqualTo("UPPER takes 1 argument, not 0");
        assertThat(error("[segment] + 1").message()).contains("use CONCAT");
        assertThat(error("[segment] + 1").position()).isZero();
        assertThat(error("[units] + [segment]").position()).isEqualTo(10);
        assertThat(error("[" + "x".repeat(100) + "]").message()).endsWith("…'");
        assertThat(FormulaCompiler.FUNCTIONS).hasSize(27);
    }
}
