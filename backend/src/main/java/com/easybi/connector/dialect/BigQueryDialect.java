package com.easybi.connector.dialect;

import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Google BigQuery (GoogleSQL). Identifiers in backticks; {@code DATE_TRUNC(x, MONTH)} with ISO weeks; division
 * through {@code SAFE_DIVIDE}; LIKE has no ESCAPE clause, so wildcards are escaped with a backslash. EasyBI imports
 * BigQuery tables (see {@code BigQueryConnector}), so today this dialect writes the read of a source table; it is
 * complete so that a live BigQuery connection can use it.
 */
public final class BigQueryDialect implements SqlDialect {

    public static final BigQueryDialect INSTANCE = new BigQueryDialect();

    private BigQueryDialect() {
    }

    @Override
    public String name() {
        return "BigQuery";
    }

    @Override
    public String quote(String identifier) {
        SqlDialect.checkIdentifier(identifier);
        return '`' + identifier.replace("\\", "\\\\").replace("`", "\\`") + '`';
    }

    @Override
    public String typedNull(DataKind kind) {
        return "cast(null as " + switch (kind) {
            case NUMBER -> "numeric";
            case DATE -> "date";
            case TIMESTAMP -> "timestamp";
            case BOOLEAN -> "bool";
            case TEXT -> "string";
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
        return "cast(" + expression + " as string)";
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
        String part = grain == TimeGrain.WEEK ? "isoweek" : grain.name().toLowerCase(Locale.ROOT);
        return "date_trunc(cast(" + x + " as date), " + part + ")";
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
        return "lower(" + castToText(expression) + ") like lower(" + parameter + ")";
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
        return TypedValues.strict(text, kind, false);
    }

    @Override
    public Object bindDate(LocalDate date) {
        return date;
    }

    @Override
    public String divide(String dividend, String divisor) {
        return "safe_divide(" + dividend + ", " + divisor + ")";
    }

    @Override
    public String addPeriods(TimeGrain grain, String date, int n) {
        return "date_add(cast(" + date + " as date), interval " + n + " " + grain.name().toLowerCase(Locale.ROOT)
                + ")";
    }

    @Override
    public String textParameter(String parameter) {
        return "cast(" + parameter + " as string)";
    }

    @Override
    public String castToInteger(String expression) {
        return "cast(" + expression + " as int64)";
    }

    @Override
    public String concat(List<String> parts) {
        return "concat(" + String.join(", ", parts.stream().map(p -> "coalesce(" + castToText(p) + ", '')")
                .toList()) + ")";
    }

    @Override
    public String datePart(DatePart part, String date) {
        return "extract(" + part.name().toLowerCase(Locale.ROOT) + " from " + date + ")";
    }

    @Override
    public String dateDiff(TimeGrain unit, String start, String end) {
        String s = "cast(" + start + " as date)";
        String e = "cast(" + end + " as date)";
        return switch (unit) {
            case WEEK -> "div(date_diff(" + e + ", " + s + ", day), 7)";
            default -> "date_diff(" + e + ", " + s + ", " + unit.name().toLowerCase(Locale.ROOT) + ")";
        };
    }
}
