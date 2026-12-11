package com.easybi.connector.dialect;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;

/**
 * MySQL 8 and MariaDB 10.6+. Identifiers in backticks; NULLS LAST is emulated by the compiler; LIKE uses {@code !}
 * as its escape character, so the SQL never depends on how the server treats backslashes in literals.
 */
public final class MySqlDialect implements SqlDialect {

    public static final MySqlDialect INSTANCE = new MySqlDialect();

    private MySqlDialect() {
    }

    @Override
    public String name() {
        return "MySQL";
    }

    @Override
    public String quote(String identifier) {
        SqlDialect.checkIdentifier(identifier);
        return '`' + identifier.replace("`", "``") + '`';
    }

    @Override
    public String trueCondition() {
        return "true";
    }

    @Override
    public String falseCondition() {
        return "false";
    }

    @Override
    public String castToText(String expression) {
        return "cast(" + expression + " as char)";
    }

    @Override
    public String maskFull(String c) {
        return "case when " + c + " is null then null else '••••' end";
    }

    @Override
    public String maskLast4(String c) {
        String text = castToText(c);
        String length = "char_length(" + text + ")";
        return "case when " + c + " is null then null"
                + " when " + length + " <= 4 then repeat('•', " + length + ")"
                + " else concat(repeat('•', " + length + " - 4), right(" + text + ", 4)) end";
    }

    @Override
    public String timeGrain(TimeGrain grain, String x) {
        return switch (grain) {
            case DAY -> "date(" + x + ")";
            case WEEK -> "date_sub(date(" + x + "), interval weekday(" + x + ") day)";
            case MONTH -> "date_sub(date(" + x + "), interval (dayofmonth(" + x + ") - 1) day)";
            case QUARTER -> "(makedate(year(" + x + "), 1) + interval (quarter(" + x + ") - 1) quarter)";
            case YEAR -> "makedate(year(" + x + "), 1)";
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
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    @Override
    public String limit(String select, String parameter) {
        return select + " limit :" + parameter;
    }

    @Override
    public boolean supportsNullsLast() {
        return false;
    }

    @Override
    public boolean supportsPositionalGroupBy() {
        return true;
    }

    @Override
    public boolean supportsFullOuterJoin() {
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
    public String nullSafeEquals(String a, String b) {
        return "(" + a + " <=> " + b + ")";
    }

    @Override
    public String addPeriods(TimeGrain grain, String date, int n) {
        return "date_add(" + date + ", interval " + n + " " + grain.name().toLowerCase(java.util.Locale.ROOT) + ")";
    }

    @Override
    public String timestampParameter(String parameter) {
        return "cast(" + parameter + " as datetime)";
    }

    @Override
    public String castToInteger(String expression) {
        return "cast(" + expression + " as signed)";
    }

    @Override
    public String concat(java.util.List<String> parts) {
        // concat() is NULL when any part is NULL; concat_ws skips NULLs like the other engines.
        return "concat_ws('', " + String.join(", ", parts) + ")";
    }

    @Override
    public String length(String text) {
        return "char_length(" + text + ")";
    }

    @Override
    public String datePart(DatePart part, String date) {
        return switch (part) {
            case YEAR -> "year(" + date + ")";
            case QUARTER -> "quarter(" + date + ")";
            case MONTH -> "month(" + date + ")";
            case DAY -> "dayofmonth(" + date + ")";
        };
    }

    @Override
    public String dateDiff(TimeGrain unit, String start, String end) {
        String years = "(year(" + end + ") - year(" + start + "))";
        return switch (unit) {
            case DAY -> "datediff(" + end + ", " + start + ")";
            case WEEK -> "truncate(datediff(" + end + ", " + start + ") / 7, 0)";
            case MONTH -> "(" + years + " * 12 + month(" + end + ") - month(" + start + "))";
            case QUARTER -> "(" + years + " * 4 + quarter(" + end + ") - quarter(" + start + "))";
            case YEAR -> years;
        };
    }
}
