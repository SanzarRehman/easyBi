package com.easybi.connector.dialect;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;

/**
 * Microsoft SQL Server 2016+ and Azure SQL. Identifiers in brackets; rows capped with {@code TOP}; no boolean
 * literals; GROUP BY repeats expressions; weeks start on Monday whatever {@code DATEFIRST} is set to.
 */
public final class SqlServerDialect implements SqlDialect {

    public static final SqlServerDialect INSTANCE = new SqlServerDialect();

    private SqlServerDialect() {
    }

    @Override
    public String name() {
        return "SQL Server";
    }

    @Override
    public String quote(String identifier) {
        SqlDialect.checkIdentifier(identifier);
        return '[' + identifier.replace("]", "]]") + ']';
    }

    @Override
    public String trueCondition() {
        return "1 = 1";
    }

    @Override
    public String falseCondition() {
        return "1 = 0";
    }

    @Override
    public String castToText(String expression) {
        return "cast(" + expression + " as nvarchar(4000))";
    }

    @Override
    public String maskFull(String c) {
        return "case when " + c + " is null then null else N'••••' end";
    }

    @Override
    public String maskLast4(String c) {
        String text = castToText(c);
        String length = "len(" + text + ")";
        return "case when " + c + " is null then null"
                + " when " + length + " <= 4 then replicate(N'•', " + length + ")"
                + " else replicate(N'•', " + length + " - 4) + right(" + text + ", 4) end";
    }

    @Override
    public String timeGrain(TimeGrain grain, String x) {
        return switch (grain) {
            case DAY -> "cast(" + x + " as date)";
            case WEEK -> "dateadd(day, -((datepart(weekday, " + x + ") + @@datefirst - 2) % 7), cast(" + x
                    + " as date))";
            case MONTH -> "datefromparts(year(" + x + "), month(" + x + "), 1)";
            case QUARTER -> "datefromparts(year(" + x + "), (datepart(quarter, " + x + ") - 1) * 3 + 1, 1)";
            case YEAR -> "datefromparts(year(" + x + "), 1, 1)";
        };
    }

    @Override
    public String distinctFrom(String expression, String parameter) {
        return "(" + expression + " is null or " + expression + " <> " + parameter + ")";
    }

    @Override
    public String likeInsensitive(String expression, String parameter) {
        return "lower(" + castToText(expression) + ") like lower(" + parameter + ") escape '!'";
    }

    @Override
    public String escapeLike(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_").replace("[", "![");
    }

    @Override
    public String avg(String expression) {
        // avg() of an integer column is an integer on SQL Server.
        return "avg(cast(" + expression + " as float))";
    }

    @Override
    public String limit(String select, String parameter) {
        if (!select.startsWith("select ")) {
            throw new IllegalArgumentException("Not a select statement");
        }
        return "select top (:" + parameter + ") " + select.substring("select ".length());
    }

    @Override
    public String limitRows(String select, long rows) {
        if (!select.startsWith("select ")) {
            throw new IllegalArgumentException("Not a select statement");
        }
        return "select top (" + rows + ") " + select.substring("select ".length());
    }

    @Override
    public String readOnlyTransaction() {
        // SQL Server has no read-only transactions; it relies on its read-only login.
        return null;
    }

    @Override
    public boolean supportsNullsLast() {
        return false;
    }

    @Override
    public boolean supportsPositionalGroupBy() {
        return false;
    }

    @Override
    public Object bind(String text, DataKind kind) {
        return SqlDialect.typed(text, kind);
    }

    @Override
    public Object bindDate(LocalDate date) {
        return date;
    }

    @Override
    public String divide(String dividend, String divisor) {
        return "(cast(" + dividend + " as float) / nullif(" + divisor + ", 0))";
    }

    @Override
    public String addPeriods(TimeGrain grain, String date, int n) {
        return "dateadd(" + grain.name().toLowerCase(java.util.Locale.ROOT) + ", " + n + ", " + date + ")";
    }

    @Override
    public String booleanValue(String condition) {
        return "case when " + condition + " then cast(1 as bit) when not (" + condition
                + ") then cast(0 as bit) end";
    }

    @Override
    public String booleanCondition(String value) {
        return "(" + value + " = 1)";
    }

    @Override
    public String booleanLiteral(boolean value) {
        return value ? "cast(1 as bit)" : "cast(0 as bit)";
    }

    @Override
    public String timestampParameter(String parameter) {
        return "cast(" + parameter + " as datetime2)";
    }

    @Override
    public String castToInteger(String expression) {
        return "cast(" + expression + " as int)";
    }

    @Override
    public String length(String text) {
        return "len(" + text + ")";
    }

    @Override
    public String trim(String text) {
        return "ltrim(rtrim(" + text + "))";
    }

    @Override
    public String ceil(String number) {
        return "ceiling(" + number + ")";
    }

    @Override
    public String datePart(DatePart part, String date) {
        return switch (part) {
            case YEAR -> "year(" + date + ")";
            case QUARTER -> "datepart(quarter, " + date + ")";
            case MONTH -> "month(" + date + ")";
            case DAY -> "day(" + date + ")";
        };
    }

    @Override
    public String dateDiff(TimeGrain unit, String start, String end) {
        return switch (unit) {
            case WEEK -> "(datediff(day, " + start + ", " + end + ") / 7)";
            default -> "datediff(" + unit.name().toLowerCase(java.util.Locale.ROOT) + ", " + start + ", " + end + ")";
        };
    }

    @Override
    public String crossApply(String expression, String alias) {
        return " cross apply (select " + expression + " as " + quote("v") + ") as " + quote(alias);
    }
}
