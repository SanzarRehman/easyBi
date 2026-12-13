package com.easybi.connector.dialect;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;

/**
 * Oracle Database 12.2+ (19c, 21c, 23ai). Double-quoted identifiers (case-sensitive, so catalog names are used as
 * stored); no AS before a table alias; rows capped with {@code FETCH FIRST}; no boolean values in SQL before 23ai, so
 * conditions used as values are 1/0; GROUP BY repeats expressions (computed once per row with CROSS APPLY where
 * they carry parameters). The empty string is NULL in Oracle, which suits "NULL parts count as empty text".
 */
public final class OracleDialect implements SqlDialect {

    public static final OracleDialect INSTANCE = new OracleDialect();

    private static final String BULLET = "unistr('\\2022')";

    private OracleDialect() {
    }

    @Override
    public String name() {
        return "Oracle";
    }

    @Override
    public String quote(String identifier) {
        SqlDialect.checkIdentifier(identifier);
        if (identifier.indexOf('"') >= 0) {
            // Oracle cannot quote a double quote inside an identifier at all.
            throw new IllegalArgumentException("Invalid identifier");
        }
        return '"' + identifier + '"';
    }

    @Override
    public String aliasAs(String alias) {
        return " " + quote(alias);
    }

    @Override
    public String typedNull(DataKind kind) {
        return "cast(null as " + switch (kind) {
            case NUMBER -> "number";
            case DATE -> "date";
            case TIMESTAMP -> "timestamp";
            case BOOLEAN -> "number(1)";
            case TEXT -> "varchar2(4000)";
        } + ")";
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
        return "to_char(" + expression + ")";
    }

    @Override
    public String maskFull(String c) {
        // unistr keeps the bullets intact whatever the database character set is.
        return "case when " + c + " is null then null else unistr('\\2022\\2022\\2022\\2022') end";
    }

    @Override
    public String maskLast4(String c) {
        String text = castToText(c);
        String length = "length(" + text + ")";
        return "case when " + c + " is null then null"
                + " when " + length + " <= 4 then rpad(" + BULLET + ", " + length + ", " + BULLET + ")"
                + " else lpad(substr(" + text + ", -4), " + length + ", " + BULLET + ") end";
    }

    @Override
    public String timeGrain(TimeGrain grain, String x) {
        String format = switch (grain) {
            case DAY -> "DD";
            case WEEK -> "IW";
            case MONTH -> "MM";
            case QUARTER -> "Q";
            case YEAR -> "YYYY";
        };
        return "trunc(" + x + ", '" + format + "')";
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
        return select + " fetch first :" + parameter + " rows only";
    }

    @Override
    public String limitRows(String select, long rows) {
        return select + " fetch first " + rows + " rows only";
    }

    @Override
    public boolean supportsNullsLast() {
        return true;
    }

    @Override
    public boolean supportsPositionalGroupBy() {
        return false;
    }

    @Override
    public Object bind(String text, DataKind kind) {
        return switch (kind) {
            // Oracle stores flags as NUMBER(1): bind 1 or 0.
            case BOOLEAN -> Boolean.TRUE.equals(SqlDialect.typed(text, kind)) ? 1 : 0;
            case DATE, TIMESTAMP -> TypedValues.temporal(text, kind);
            default -> SqlDialect.typed(text, kind);
        };
    }

    @Override
    public Object bindDate(LocalDate date) {
        return date;
    }

    @Override
    public String addPeriods(TimeGrain grain, String date, int n) {
        return switch (grain) {
            case DAY -> "(" + date + " + " + n + ")";
            case WEEK -> "(" + date + " + " + (7 * n) + ")";
            case MONTH -> "add_months(" + date + ", " + n + ")";
            case QUARTER -> "add_months(" + date + ", " + (3 * n) + ")";
            case YEAR -> "add_months(" + date + ", " + (12 * n) + ")";
        };
    }

    @Override
    public String booleanValue(String condition) {
        return "case when " + condition + " then 1 when not (" + condition + ") then 0 end";
    }

    @Override
    public String booleanCondition(String value) {
        return "(" + value + " = 1)";
    }

    @Override
    public String booleanLiteral(boolean value) {
        return value ? "1" : "0";
    }

    @Override
    public String castToInteger(String expression) {
        return "cast(trunc(" + expression + ") as integer)";
    }

    @Override
    public String concat(java.util.List<String> parts) {
        // || skips NULLs in Oracle (NULL and the empty string are the same).
        return "(" + String.join(" || ", parts) + ")";
    }

    @Override
    public String left(String text, String count) {
        return "substr(" + text + ", 1, " + count + ")";
    }

    @Override
    public String right(String text, String count) {
        // substr(x, -n) is NULL when n is longer than x: take all of it then.
        return "case when " + count + " >= length(" + text + ") then " + text + " when " + count
                + " > 0 then substr(" + text + ", -" + count + ") end";
    }

    @Override
    public String datePart(DatePart part, String date) {
        return switch (part) {
            case YEAR -> "extract(year from " + date + ")";
            case QUARTER -> "to_number(to_char(" + date + ", 'Q'))";
            case MONTH -> "extract(month from " + date + ")";
            case DAY -> "extract(day from " + date + ")";
        };
    }

    @Override
    public String dateDiff(TimeGrain unit, String start, String end) {
        String days = "(trunc(" + end + ") - trunc(" + start + "))";
        String years = "(extract(year from " + end + ") - extract(year from " + start + "))";
        return switch (unit) {
            case DAY -> days;
            case WEEK -> "trunc(" + days + " / 7)";
            case MONTH -> "(" + years + " * 12 + extract(month from " + end + ") - extract(month from " + start
                    + "))";
            case QUARTER -> "(" + years + " * 4 + to_number(to_char(" + end + ", 'Q')) - to_number(to_char("
                    + start + ", 'Q')))";
            case YEAR -> years;
        };
    }

    @Override
    public String crossApply(String expression, String alias) {
        return " cross apply (select " + expression + " as " + quote("v") + " from dual) " + quote(alias);
    }
}
