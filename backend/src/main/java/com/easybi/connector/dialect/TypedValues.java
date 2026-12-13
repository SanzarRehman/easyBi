package com.easybi.connector.dialect;

import com.easybi.common.ApiException;
import com.easybi.dataset.DatasetModel.DataKind;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import org.springframework.http.HttpStatus;

/**
 * Filter values for engines that compare a date column only with a date (Oracle, Redshift, Trino/Athena): the text
 * of a DATE or TIMESTAMP filter read as a date or timestamp, never compared as text.
 */
public final class TypedValues {

    private TypedValues() {
    }

    /** {@code 2026-05-14}, {@code 2026-05-14 10:30}, {@code 2026-05-14T10:30:00.5} as LocalDate or LocalDateTime. */
    public static Object temporal(String text, DataKind kind) {
        String t = text.trim().replace(' ', 'T');
        try {
            if (kind == DataKind.DATE) {
                return t.length() > 10 ? LocalDateTime.parse(t).toLocalDate() : LocalDate.parse(t);
            }
            return t.length() == 10 ? LocalDate.parse(t).atStartOfDay() : LocalDateTime.parse(t);
        } catch (DateTimeParseException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "A filter or row-policy value does not match the type of its field");
        }
    }

    /** As {@link #temporal}, as {@code java.sql.Date} or {@code java.sql.Timestamp} (drivers without java.time). */
    public static Object sqlTemporal(String text, DataKind kind) {
        Object value = temporal(text, kind);
        return value instanceof LocalDate d ? java.sql.Date.valueOf(d)
                : java.sql.Timestamp.valueOf((LocalDateTime) value);
    }

    /** Typed binding for engines without implicit text conversion: numbers, booleans, dates and timestamps. */
    public static Object strict(String text, DataKind kind, boolean sqlTypes) {
        return switch (kind) {
            case DATE, TIMESTAMP -> sqlTypes ? sqlTemporal(text, kind) : temporal(text, kind);
            default -> SqlDialect.typed(text, kind);
        };
    }
}
