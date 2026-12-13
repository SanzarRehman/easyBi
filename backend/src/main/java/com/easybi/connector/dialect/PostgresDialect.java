package com.easybi.connector.dialect;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;
import java.util.Locale;

/**
 * PostgreSQL (live sources and EasyBi's managed data store). Parameters are sent untyped
 * ({@code stringtype=unspecified}), so Postgres reads text values as the compared column's type and keeps using its
 * indexes.
 */
public final class PostgresDialect implements SqlDialect {

    public static final PostgresDialect INSTANCE = new PostgresDialect();

    private PostgresDialect() {
    }

    @Override
    public String name() {
        return "PostgreSQL";
    }

    @Override
    public String quote(String identifier) {
        SqlDialect.checkIdentifier(identifier);
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }

    @Override
    public String typedNull(DataKind kind) {
        return "cast(null as " + switch (kind) {
            case NUMBER -> "numeric";
            case DATE -> "date";
            case TIMESTAMP -> "timestamp";
            case BOOLEAN -> "boolean";
            case TEXT -> "text";
        } + ")";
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
        return "cast(" + expression + " as text)";
    }

    @Override
    public String maskFull(String c) {
        return "case when " + c + " is null then null else '••••' end";
    }

    @Override
    public String maskLast4(String c) {
        return "case when " + c + " is null then null"
                + " when length(" + c + "::text) <= 4 then repeat('•', length(" + c + "::text))"
                + " else repeat('•', length(" + c + "::text) - 4) || right(" + c + "::text, 4) end";
    }

    @Override
    public String timeGrain(TimeGrain grain, String expression) {
        return "cast(date_trunc('" + grain.name().toLowerCase(Locale.ROOT) + "', " + expression + ") as date)";
    }

    @Override
    public String distinctFrom(String expression, String parameter) {
        return expression + " is distinct from " + parameter;
    }

    @Override
    public String likeInsensitive(String expression, String parameter) {
        return castToText(expression) + " ilike " + parameter + " escape '\\'";
    }

    @Override
    public String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Override
    public String limit(String select, String parameter) {
        return select + " limit :" + parameter;
    }

    @Override
    public boolean supportsNullsLast() {
        return true;
    }

    @Override
    public boolean supportsPositionalGroupBy() {
        return true;
    }

    @Override
    public Object bind(String text, DataKind kind) {
        return text;
    }

    @Override
    public Object bindDate(LocalDate date) {
        return date.toString();
    }

    @Override
    public Object bindTimestamp(java.time.LocalDateTime timestamp) {
        return timestamp.toString();
    }

    @Override
    public String nullSafeEquals(String a, String b) {
        return "(" + a + " is not distinct from " + b + ")";
    }

    @Override
    public String divide(String dividend, String divisor) {
        return "(cast(" + dividend + " as numeric) / nullif(" + divisor + ", 0))";
    }

    @Override
    public String addPeriods(TimeGrain grain, String date, int n) {
        return "cast(" + date + " + interval '" + unit(grain) + "' * " + n + " as date)";
    }

    @Override
    public String shiftTemporal(TimeGrain grain, String value, int n) {
        return "(" + value + " + interval '" + unit(grain) + "' * " + n + ")";
    }

    private static String unit(TimeGrain grain) {
        return switch (grain) {
            case DAY -> "1 day";
            case WEEK -> "7 days";
            case MONTH -> "1 month";
            case QUARTER -> "3 months";
            case YEAR -> "1 year";
        };
    }

    @Override
    public String textParameter(String parameter) {
        return "cast(" + parameter + " as text)";
    }

    @Override
    public String round(String number, int digits) {
        return "round(cast(" + number + " as numeric), " + digits + ")";
    }

    @Override
    public String datePart(DatePart part, String date) {
        return "cast(extract(" + part.name().toLowerCase(Locale.ROOT) + " from " + date + ") as integer)";
    }

    @Override
    public String dateDiff(TimeGrain unit, String start, String end) {
        String days = "(cast(" + end + " as date) - cast(" + start + " as date))";
        String years = "(extract(year from " + end + ") - extract(year from " + start + "))";
        return switch (unit) {
            case DAY -> days;
            case WEEK -> "(" + days + " / 7)";
            case MONTH -> "cast(" + years + " * 12 + extract(month from " + end + ") - extract(month from " + start
                    + ") as integer)";
            case QUARTER -> "cast(" + years + " * 4 + extract(quarter from " + end + ") - extract(quarter from "
                    + start + ") as integer)";
            case YEAR -> "cast(" + years + " as integer)";
        };
    }
}
