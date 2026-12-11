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
}
