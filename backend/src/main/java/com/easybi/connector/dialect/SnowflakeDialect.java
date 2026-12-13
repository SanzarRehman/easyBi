package com.easybi.connector.dialect;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Snowflake. Identifiers are always double-quoted, so the catalog's names (upper case for objects created without
 * quotes) are used exactly as stored, and EasyBI's lower-case aliases stay lower case. {@code CONCAT} is NULL when a
 * part is NULL, so parts are coalesced; weeks are computed from {@code DAYOFWEEKISO} so they start on Monday whatever
 * {@code WEEK_START} is set to. Dates and timestamps are bound as ISO text, which Snowflake converts to the compared
 * column's type.
 */
public final class SnowflakeDialect implements SqlDialect {

    public static final SnowflakeDialect INSTANCE = new SnowflakeDialect();

    private SnowflakeDialect() {
    }

    @Override
    public String name() {
        return "Snowflake";
    }

    @Override
    public String quote(String identifier) {
        return PostgresDialect.INSTANCE.quote(identifier);
    }

    @Override
    public String typedNull(DataKind kind) {
        return "cast(null as " + switch (kind) {
            case NUMBER -> "number(38,10)";
            case DATE -> "date";
            case TIMESTAMP -> "timestamp_ntz";
            case BOOLEAN -> "boolean";
            case TEXT -> "varchar";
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
        return "cast(" + expression + " as varchar)";
    }

    @Override
    public String maskFull(String c) {
        return "case when " + c + " is null then null else '••••' end";
    }

    @Override
    public String maskLast4(String c) {
        String text = castToText(c);
        String length = "length(" + text + ")";
        return "case when " + c + " is null then null"
                + " when " + length + " <= 4 then repeat('•', " + length + ")"
                + " else repeat('•', " + length + " - 4) || right(" + text + ", 4) end";
    }

    @Override
    public String timeGrain(TimeGrain grain, String x) {
        if (grain == TimeGrain.WEEK) {
            return "dateadd(day, 1 - dayofweekiso(" + x + "), cast(" + x + " as date))";
        }
        return "cast(date_trunc('" + grain.name().toLowerCase(Locale.ROOT) + "', " + x + ") as date)";
    }

    @Override
    public String distinctFrom(String expression, String parameter) {
        return expression + " is distinct from " + parameter;
    }

    @Override
    public String nullSafeEquals(String a, String b) {
        return "equal_null(" + a + ", " + b + ")";
    }

    @Override
    public String likeInsensitive(String expression, String parameter) {
        return castToText(expression) + " ilike " + parameter + " escape '!'";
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
    public String readOnlyTransaction() {
        // Snowflake has no read-only transactions; the role decides (grant it SELECT only).
        return null;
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
        return SqlDialect.typed(text, kind);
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
    public String addPeriods(TimeGrain grain, String date, int n) {
        return "cast(" + shiftTemporal(grain, date, n) + " as date)";
    }

    @Override
    public String shiftTemporal(TimeGrain grain, String value, int n) {
        return "dateadd(" + grain.name().toLowerCase(Locale.ROOT) + ", " + n + ", " + value + ")";
    }

    @Override
    public String textParameter(String parameter) {
        return "cast(" + parameter + " as varchar)";
    }

    @Override
    public String timestampParameter(String parameter) {
        return "cast(" + parameter + " as timestamp_ntz)";
    }

    @Override
    public String concat(List<String> parts) {
        return "(" + String.join(" || ", parts.stream().map(p -> "coalesce(" + castToText(p) + ", '')").toList())
                + ")";
    }

    @Override
    public String datePart(DatePart part, String date) {
        return switch (part) {
            case YEAR -> "year(" + date + ")";
            case QUARTER -> "quarter(" + date + ")";
            case MONTH -> "month(" + date + ")";
            case DAY -> "day(" + date + ")";
        };
    }

    @Override
    public String dateDiff(TimeGrain unit, String start, String end) {
        return switch (unit) {
            case WEEK -> "trunc(datediff(day, " + start + ", " + end + ") / 7)";
            default -> "datediff(" + unit.name().toLowerCase(Locale.ROOT) + ", " + start + ", " + end + ")";
        };
    }
}
