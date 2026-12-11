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
    public Object bind(String text, DataKind kind) {
        return SqlDialect.typed(text, kind);
    }

    @Override
    public Object bindDate(LocalDate date) {
        return date;
    }
}
