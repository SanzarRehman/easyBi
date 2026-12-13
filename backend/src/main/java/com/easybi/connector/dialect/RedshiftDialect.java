package com.easybi.connector.dialect;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Amazon Redshift (provisioned and Serverless). PostgreSQL-like, with these differences from
 * {@link PostgresDialect}: no {@code IS [NOT] DISTINCT FROM}; {@code TEXT} is only VARCHAR(256), so text casts use
 * VARCHAR(65535); {@code AVG} of an integer column is an integer and {@code NUMERIC} without precision has no
 * decimals, so averages and divisions use DOUBLE PRECISION; backslashes escape in string literals, so LIKE uses
 * {@code !}; dates move with {@code DATEADD} (no interval multiplication); parameters are bound typed (the Redshift
 * driver does not send untyped text).
 */
public final class RedshiftDialect implements SqlDialect {

    public static final RedshiftDialect INSTANCE = new RedshiftDialect();

    private static final String TEXT = "varchar(65535)";

    private RedshiftDialect() {
    }

    @Override
    public String name() {
        return "Redshift";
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
            case TEXT -> TEXT;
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
        return "cast(" + expression + " as " + TEXT + ")";
    }

    @Override
    public String maskFull(String c) {
        return "case when " + c + " is null then null else '••••' end";
    }

    @Override
    public String maskLast4(String c) {
        String text = castToText(c);
        String length = "len(" + text + ")";
        return "case when " + c + " is null then null"
                + " when " + length + " <= 4 then repeat('•', " + length + ")"
                + " else repeat('•', " + length + " - 4) || right(" + text + ", 4) end";
    }

    @Override
    public String timeGrain(TimeGrain grain, String expression) {
        return "cast(date_trunc('" + grain.name().toLowerCase(Locale.ROOT) + "', " + expression + ") as date)";
    }

    @Override
    public String distinctFrom(String expression, String parameter) {
        return "(" + expression + " is null or " + expression + " <> " + parameter + ")";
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
    public String avg(String expression) {
        return "avg(cast(" + expression + " as double precision))";
    }

    @Override
    public String limit(String select, String parameter) {
        return select + " limit :" + parameter;
    }

    @Override
    public String readOnlyTransaction() {
        // Redshift has no SET TRANSACTION READ ONLY; EasyBI relies on a read-only user (see the connector).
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
        return "(cast(" + dividend + " as double precision) / nullif(" + divisor + ", 0))";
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
        return "cast(" + parameter + " as " + TEXT + ")";
    }

    @Override
    public String concat(List<String> parts) {
        return "(" + String.join(" || ", parts.stream().map(p -> "coalesce(" + castToText(p) + ", '')").toList())
                + ")";
    }

    @Override
    public String datePart(DatePart part, String date) {
        return "cast(date_part(" + part.name().toLowerCase(Locale.ROOT) + ", " + date + ") as integer)";
    }

    @Override
    public String dateDiff(TimeGrain unit, String start, String end) {
        return switch (unit) {
            case WEEK -> "(datediff(day, " + start + ", " + end + ") / 7)";
            default -> "datediff(" + unit.name().toLowerCase(Locale.ROOT) + ", " + start + ", " + end + ")";
        };
    }
}
