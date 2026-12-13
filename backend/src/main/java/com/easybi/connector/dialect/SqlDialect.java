package com.easybi.connector.dialect;

import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.DataKind;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Locale;
import org.springframework.http.HttpStatus;

/**
 * Everything that differs between SQL engines in the queries EasyBi generates: identifier quoting, row caps,
 * case-insensitive matching, time grains, masking, boolean conditions, NULLS LAST and parameter types.
 *
 * <p>The query compiler, the secured query builder and the preview all build SQL only through a dialect, so row and
 * column security are expressed the same way on every engine. Identifiers always come from the catalog and are
 * quoted here; values are always bound parameters, never SQL text.
 */
public interface SqlDialect {

    /** Engine name for logs and tests. */
    String name();

    /** Quotes one identifier so it cannot break out of its position. Rejects empty names and NUL characters. */
    String quote(String identifier);

    /** {@code alias.column} (both quoted), or just the quoted column when the alias is null. */
    default String column(String tableAlias, String column) {
        return tableAlias == null ? quote(column) : quote(tableAlias) + '.' + quote(column);
    }

    /** {@code schema.table}, both quoted. */
    default String table(String schema, String table) {
        return quote(schema) + '.' + quote(table);
    }

    /** A condition that is always true (used when a table has no row restriction). */
    String trueCondition();

    /** A condition that is always false (used when the user may see no row of a table). */
    String falseCondition();

    /** The expression as text. */
    String castToText(String expression);

    /** The value replaced by four bullets; NULL stays NULL. */
    String maskFull(String expression);

    /** Bullets for all but the last four characters; NULL stays NULL. */
    String maskLast4(String expression);

    /** The first day of the period (as a DATE) the date or timestamp expression falls in. Weeks start on Monday. */
    String timeGrain(TimeGrain grain, String expression);

    /** "Not equal, and NULL counts as different": {@code IS DISTINCT FROM} or its equivalent. */
    String distinctFrom(String expression, String parameter);

    /**
     * Case-insensitive LIKE of the expression (as text) against a bound pattern that was escaped with
     * {@link #escapeLike}.
     */
    String likeInsensitive(String expression, String parameter);

    /** Escapes LIKE wildcards in a value, for the escape character {@link #likeInsensitive} declares. */
    String escapeLike(String value);

    /** Average that is exact for integer columns too. */
    default String avg(String expression) {
        return "avg(" + expression + ")";
    }

    /**
     * A table alias after a FROM or JOIN item: {@code  as "x"}. Oracle has no AS before a table alias, so the
     * compiler never writes one itself.
     */
    default String aliasAs(String alias) {
        return " as " + quote(alias);
    }

    /** Caps a complete {@code select ...} statement at a fixed number of rows (copies, column probes). */
    default String limitRows(String select, long rows) {
        return select + " limit " + rows;
    }

    /** The statement that makes the current transaction read-only, or null when the engine has none. */
    default String readOnlyTransaction() {
        return "set transaction read only";
    }

    /** Caps a complete {@code select ...} statement at {@code :parameter} rows. */
    String limit(String select, String parameter);

    /** Whether {@code ORDER BY x ASC NULLS LAST} is understood. Otherwise the compiler emulates it. */
    boolean supportsNullsLast();

    /** Whether {@code GROUP BY 1, 2} (select-list positions) is understood. Otherwise expressions are repeated. */
    boolean supportsPositionalGroupBy();

    /** Whether {@code FULL OUTER JOIN} exists (MySQL and MariaDB have none; datasets there cannot use FULL joins). */
    default boolean supportsFullOuterJoin() {
        return true;
    }

    /**
     * A filter value (always received as text) as the parameter to bind for a column of the given kind. Engines that
     * cannot compare untyped text with every column type get typed values.
     */
    Object bind(String text, DataKind kind);

    /** A date bound as a parameter (relative date ranges). */
    Object bindDate(LocalDate date);

    // ---- formulas and analytic measures ---------------------------------------------------------------------------

    /** Parts of a date a formula can extract. */
    enum DatePart { YEAR, QUARTER, MONTH, DAY }

    /**
     * An empty value of the given kind in a select list, typed where the engine needs it: PostgreSQL resolves the
     * column types of {@code a UNION ALL b UNION ALL c} pairwise, so a column that is NULL in both {@code a} and
     * {@code b} would become text and then clash with a number in {@code c}.
     */
    default String typedNull(DataKind kind) {
        return "null";
    }

    /** Equality where two NULLs count as equal (joins of aggregated rows on their dimensions). */
    default String nullSafeEquals(String a, String b) {
        return "(" + a + " = " + b + " or (" + a + " is null and " + b + " is null))";
    }

    /** Decimal division (never integer division); NULL when the divisor is zero. */
    default String divide(String dividend, String divisor) {
        return "(" + dividend + " / nullif(" + divisor + ", 0))";
    }

    /** The date {@code n} periods of {@code grain} after the date expression ({@code n} may be negative). */
    String addPeriods(TimeGrain grain, String date, int n);

    /**
     * A date or timestamp expression moved {@code n} periods of {@code grain} later, keeping its time of day (for
     * comparing a row's date, shifted, with a filter's bounds).
     */
    default String shiftTemporal(TimeGrain grain, String value, int n) {
        return addPeriods(grain, value, n);
    }

    /** A condition used as a value (a select column, a function argument). */
    default String booleanValue(String condition) {
        return "(" + condition + ")";
    }

    /** A boolean value used as a condition. */
    default String booleanCondition(String value) {
        return "(" + value + ")";
    }

    /** TRUE or FALSE as a value. */
    default String booleanLiteral(boolean value) {
        return value ? "true" : "false";
    }

    /** A bound text parameter, typed where the engine cannot infer it. */
    default String textParameter(String parameter) {
        return parameter;
    }

    /** A bound parameter read as a date (the value comes from {@link #bindDate}). */
    default String dateParameter(String parameter) {
        return "cast(" + parameter + " as date)";
    }

    /** A bound parameter read as a timestamp (the value comes from {@link #bindTimestamp}). */
    default String timestampParameter(String parameter) {
        return "cast(" + parameter + " as timestamp)";
    }

    /** A timestamp bound as a parameter (formula literals compared with timestamp fields). */
    default Object bindTimestamp(java.time.LocalDateTime timestamp) {
        return timestamp;
    }

    default String castToInteger(String expression) {
        return "cast(" + expression + " as integer)";
    }

    /** Concatenation of two or more values as text; NULL parts count as empty text. */
    default String concat(java.util.List<String> parts) {
        return "concat(" + String.join(", ", parts) + ")";
    }

    /** Number of characters. */
    default String length(String text) {
        return "length(" + text + ")";
    }

    /** The first {@code count} characters of the text. */
    default String left(String text, String count) {
        return "left(" + text + ", " + count + ")";
    }

    /** The last {@code count} characters of the text. */
    default String right(String text, String count) {
        return "right(" + text + ", " + count + ")";
    }

    /** Text without leading and trailing spaces. */
    default String trim(String text) {
        return "trim(" + text + ")";
    }

    default String ceil(String number) {
        return "ceil(" + number + ")";
    }

    /** Rounded to {@code digits} decimal places (a constant the compiler checked). */
    default String round(String number, int digits) {
        return "round(" + number + ", " + digits + ")";
    }

    /** The year, quarter, month or day of month of a date or timestamp, as an integer. */
    String datePart(DatePart part, String date);

    /**
     * Whole {@code unit}s from {@code start} to {@code end} (negative when end is earlier): days between the dates,
     * whole weeks (days / 7, truncated), or the number of month, quarter or year boundaries crossed.
     */
    String dateDiff(TimeGrain unit, String start, String end);

    /**
     * For engines without positional GROUP BY ({@link #supportsPositionalGroupBy()} false): a FROM-clause item
     * that computes {@code expression} once per row as column {@code v} of {@code alias}, so GROUP BY can name it
     * instead of repeating an expression with parameters.
     */
    default String crossApply(String expression, String alias) {
        throw new UnsupportedOperationException(name() + " groups by position");
    }

    /** Rejects identifiers that can never be valid (empty, or containing NUL). */
    static void checkIdentifier(String identifier) {
        if (identifier == null || identifier.isEmpty() || identifier.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid identifier");
        }
    }

    /** Typed binding shared by engines without untyped parameters: numbers as BigDecimal, booleans as Boolean. */
    static Object typed(String text, DataKind kind) {
        return switch (kind) {
            case NUMBER -> {
                try {
                    yield new BigDecimal(text.trim());
                } catch (NumberFormatException e) {
                    throw new ApiException(HttpStatus.BAD_REQUEST,
                            "A filter or row-policy value does not match the type of its field");
                }
            }
            case BOOLEAN -> switch (text.trim().toLowerCase(Locale.ROOT)) {
                case "true", "1", "t", "yes", "y" -> Boolean.TRUE;
                case "false", "0", "f", "no", "n" -> Boolean.FALSE;
                default -> throw new ApiException(HttpStatus.BAD_REQUEST,
                        "A filter or row-policy value does not match the type of its field");
            };
            case DATE, TIMESTAMP, TEXT -> text;
        };
    }
}
