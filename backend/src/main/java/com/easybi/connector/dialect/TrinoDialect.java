package com.easybi.connector.dialect;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Trino and Presto, as used by Amazon Athena (engine version 3). Double-quoted identifiers; integer division
 * truncates, so divisions use DOUBLE; {@code concat} is NULL when a part is NULL and there is no string
 * {@code repeat}, so masks pad with {@code lpad}; {@code date_diff} counts whole units, so month, quarter and year
 * differences count boundaries from the parts, like the other engines. No implicit text-to-date conversion, so
 * values are bound typed. EasyBI imports Athena tables (see {@code AthenaConnector}); today this dialect writes the
 * read of a source table.
 */
public final class TrinoDialect implements SqlDialect {

    public static final TrinoDialect INSTANCE = new TrinoDialect();

    private static final String BULLET = "'•'";

    private TrinoDialect() {
    }

    @Override
    public String name() {
        return "Trino";
    }

    @Override
    public String quote(String identifier) {
        return PostgresDialect.INSTANCE.quote(identifier);
    }

    @Override
    public String typedNull(DataKind kind) {
        return "cast(null as " + switch (kind) {
            case NUMBER -> "decimal(38,10)";
            case DATE -> "date";
            case TIMESTAMP -> "timestamp";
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
                + " when " + length + " <= 4 then lpad('', " + length + ", " + BULLET + ")"
                + " else lpad(substr(" + text + ", " + length + " - 3), " + length + ", " + BULLET + ") end";
    }

    @Override
    public String timeGrain(TimeGrain grain, String x) {
        return "cast(date_trunc('" + grain.name().toLowerCase(Locale.ROOT) + "', " + x + ") as date)";
    }

    @Override
    public String distinctFrom(String expression, String parameter) {
        return expression + " is distinct from " + parameter;
    }

    @Override
    public String nullSafeEquals(String a, String b) {
        return "(" + a + " is not distinct from " + b + ")";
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
    public String readOnlyTransaction() {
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
        return TypedValues.strict(text, kind, true);
    }

    @Override
    public Object bindDate(LocalDate date) {
        return java.sql.Date.valueOf(date);
    }

    @Override
    public Object bindTimestamp(java.time.LocalDateTime timestamp) {
        return java.sql.Timestamp.valueOf(timestamp);
    }

    @Override
    public String divide(String dividend, String divisor) {
        return "(cast(" + dividend + " as double) / nullif(" + divisor + ", 0))";
    }

    @Override
    public String addPeriods(TimeGrain grain, String date, int n) {
        return "date_add('" + grain.name().toLowerCase(Locale.ROOT) + "', " + n + ", cast(" + date + " as date))";
    }

    @Override
    public String shiftTemporal(TimeGrain grain, String value, int n) {
        return "date_add('" + grain.name().toLowerCase(Locale.ROOT) + "', " + n + ", " + value + ")";
    }

    @Override
    public String textParameter(String parameter) {
        return "cast(" + parameter + " as varchar)";
    }

    @Override
    public String concat(List<String> parts) {
        return "concat(" + String.join(", ", parts.stream().map(p -> "coalesce(" + castToText(p) + ", '')")
                .toList()) + ")";
    }

    @Override
    public String left(String text, String count) {
        return "substr(" + text + ", 1, " + count + ")";
    }

    @Override
    public String right(String text, String count) {
        return "case when " + count + " >= length(" + text + ") then " + text + " when " + count
                + " > 0 then substr(" + text + ", length(" + text + ") - " + count + " + 1) else '' end";
    }

    @Override
    public String datePart(DatePart part, String date) {
        return part.name().toLowerCase(Locale.ROOT) + "(" + date + ")";
    }

    @Override
    public String dateDiff(TimeGrain unit, String start, String end) {
        String days = "date_diff('day', cast(" + start + " as date), cast(" + end + " as date))";
        String years = "(year(" + end + ") - year(" + start + "))";
        return switch (unit) {
            case DAY -> days;
            case WEEK -> "(" + days + " / 7)";
            case MONTH -> "(" + years + " * 12 + month(" + end + ") - month(" + start + "))";
            case QUARTER -> "(" + years + " * 4 + quarter(" + end + ") - quarter(" + start + "))";
            case YEAR -> years;
        };
    }
}
