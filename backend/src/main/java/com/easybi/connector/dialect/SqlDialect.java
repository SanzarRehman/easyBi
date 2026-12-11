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

    /** Caps a complete {@code select ...} statement at {@code :parameter} rows. */
    String limit(String select, String parameter);

    /** Whether {@code ORDER BY x ASC NULLS LAST} is understood. Otherwise the compiler emulates it. */
    boolean supportsNullsLast();

    /** Whether {@code GROUP BY 1, 2} (select-list positions) is understood. Otherwise expressions are repeated. */
    boolean supportsPositionalGroupBy();

    /**
     * A filter value (always received as text) as the parameter to bind for a column of the given kind. Engines that
     * cannot compare untyped text with every column type get typed values.
     */
    Object bind(String text, DataKind kind);

    /** A date bound as a parameter (relative date ranges). */
    Object bindDate(LocalDate date);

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
