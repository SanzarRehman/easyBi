package com.easybi.ingest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Reading text values of files and APIs as typed values: type detection over a sample, and conversion of every
 * value into the canonical text PostgreSQL's COPY reads. Dates are tried strictly against a list of patterns
 * (day-first before month-first); the first pattern that fits every sampled value wins.
 */
public final class Values {

    /** ISO-8601, with or without offset ({@code 2024-05-01T10:00:00Z}); offsets are converted to UTC. */
    public static final String ISO = "ISO";

    static final List<String> DEFAULT_DATE_FORMATS = List.of("uuuu-MM-dd", "dd.MM.uuuu", "dd/MM/uuuu",
            "MM/dd/uuuu", "uuuu/MM/dd", "d.M.uuuu", "d/M/uuuu", "M/d/uuuu");
    static final List<String> DEFAULT_TIMESTAMP_FORMATS = List.of(ISO, "uuuu-MM-dd HH:mm:ss", "uuuu-MM-dd HH:mm",
            "uuuu-MM-dd HH:mm:ss.SSS", "dd.MM.uuuu HH:mm:ss", "dd.MM.uuuu HH:mm", "dd/MM/uuuu HH:mm:ss",
            "dd/MM/uuuu HH:mm", "MM/dd/uuuu HH:mm:ss", "MM/dd/uuuu HH:mm");

    private static final Pattern INTEGER = Pattern.compile("[-+]?(0|[1-9]\\d{0,17})");
    private static final Pattern INTEGER_LENIENT = Pattern.compile("[-+]?\\d{1,18}");
    private static final Pattern NUMBER_POINT = Pattern.compile("[-+]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][-+]?\\d+)?");
    private static final Pattern NUMBER_COMMA = Pattern.compile("[-+]?(\\d+(,\\d*)?|,\\d+)");
    private static final Pattern LEADING_ZERO = Pattern.compile("[-+]?0\\d.*");

    private Values() {
    }

    /** How values are read: the decimal separator and the date patterns to try (null/empty: the defaults). */
    public record Parsing(char decimalSeparator, List<String> dateFormats) {
        public static final Parsing DEFAULT = new Parsing('.', List.of());

        public Parsing {
            dateFormats = dateFormats == null ? List.of() : List.copyOf(dateFormats);
        }

        List<String> datePatterns() {
            return dateFormats.isEmpty() ? DEFAULT_DATE_FORMATS : dateFormats.stream().map(Values::strict).toList();
        }

        List<String> timestampPatterns() {
            return dateFormats.isEmpty() ? DEFAULT_TIMESTAMP_FORMATS
                    : dateFormats.stream().map(Values::strict).toList();
        }
    }

    /** A value that does not fit its column. The message is safe to show (it quotes at most 40 characters). */
    public static class InvalidValue extends RuntimeException {
        public InvalidValue(String message) {
            super(message);
        }
    }

    // ---- detection -----------------------------------------------------------------------------------------------

    /** What a sample of one column looks like. */
    public record Detected(ColumnType type, String format, boolean nullable) {
    }

    /** Collects the values of one column and decides its type. */
    public static final class Detector {
        private final Parsing parsing;
        private boolean bool = true;
        private boolean integer = true;
        private boolean number = true;
        private final List<String> dates;
        private final List<String> timestamps;
        private boolean nullable;
        private int seen;

        public Detector(Parsing parsing) {
            this.parsing = parsing;
            this.dates = new ArrayList<>(parsing.datePatterns());
            this.timestamps = new ArrayList<>(parsing.timestampPatterns());
        }

        public void accept(String raw) {
            if (raw == null || raw.isBlank()) {
                nullable = true;
                return;
            }
            String v = raw.trim();
            seen++;
            bool &= booleanValue(v) != null && !v.equals("1") && !v.equals("0");
            integer &= INTEGER.matcher(v).matches();
            number &= !LEADING_ZERO.matcher(v).matches() && numberValue(v, parsing.decimalSeparator()) != null;
            dates.removeIf(p -> parseDate(v, p) == null);
            timestamps.removeIf(p -> parseTimestamp(v, p) == null);
        }

        public Detected result() {
            if (seen == 0) {
                return new Detected(ColumnType.TEXT, null, true);
            }
            if (bool) {
                return new Detected(ColumnType.BOOLEAN, null, nullable);
            }
            if (integer) {
                return new Detected(ColumnType.INTEGER, null, nullable);
            }
            if (number) {
                return new Detected(ColumnType.NUMBER, null, nullable);
            }
            if (!dates.isEmpty()) {
                return new Detected(ColumnType.DATE, dates.getFirst(), nullable);
            }
            if (!timestamps.isEmpty()) {
                return new Detected(ColumnType.TIMESTAMP, timestamps.getFirst(), nullable);
            }
            return new Detected(ColumnType.TEXT, null, nullable);
        }
    }

    // ---- conversion ----------------------------------------------------------------------------------------------

    /**
     * The value as COPY text for the column, or null for an empty value. Throws {@link InvalidValue} when it does
     * not fit.
     */
    public static String convert(ColumnSpec column, String raw, Parsing parsing) {
        if (raw == null) {
            return null;
        }
        if (column.type() == ColumnType.TEXT) {
            return raw.indexOf('\0') >= 0 ? raw.replace("\0", "") : raw;
        }
        String v = raw.trim();
        if (v.isEmpty()) {
            return null;
        }
        String converted = switch (column.type()) {
            case INTEGER -> INTEGER_LENIENT.matcher(v).matches() ? Long.toString(Long.parseLong(v)) : null;
            case NUMBER -> {
                BigDecimal n = numberValue(v, parsing.decimalSeparator());
                yield n == null ? null : n.toPlainString();
            }
            case BOOLEAN -> {
                Boolean b = booleanValue(v);
                yield b == null ? null : b.toString();
            }
            case DATE -> {
                LocalDate d = null;
                for (String p : column.format() == null ? parsing.datePatterns() : List.of(column.format())) {
                    d = d == null ? parseDate(v, p) : d;
                }
                yield d == null ? null : d.toString();
            }
            case TIMESTAMP -> {
                LocalDateTime t = null;
                for (String p : column.format() == null ? parsing.timestampPatterns() : List.of(column.format())) {
                    t = t == null ? parseTimestamp(v, p) : t;
                }
                if (t == null && column.format() == null) {
                    for (String p : parsing.datePatterns()) {
                        LocalDate d = t == null ? parseDate(v, p) : null;
                        t = d == null ? t : d.atStartOfDay();
                    }
                }
                yield t == null ? null : t.toString().replace('T', ' ');
            }
            case TEXT -> v;
        };
        if (converted == null) {
            throw new InvalidValue("'" + shorten(v) + "' is not " + article(column.type()));
        }
        return converted;
    }

    static Boolean booleanValue(String v) {
        return switch (v.toLowerCase(Locale.ROOT)) {
            case "true", "yes", "y", "t", "1" -> Boolean.TRUE;
            case "false", "no", "n", "f", "0" -> Boolean.FALSE;
            default -> null;
        };
    }

    static BigDecimal numberValue(String v, char decimalSeparator) {
        boolean comma = decimalSeparator == ',';
        if (!(comma ? NUMBER_COMMA : NUMBER_POINT).matcher(v).matches()) {
            return null;
        }
        try {
            return new BigDecimal(comma ? v.replace(',', '.') : v);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static LocalDate parseDate(String v, String pattern) {
        if (ISO.equals(pattern)) {
            pattern = "uuuu-MM-dd";
        }
        try {
            return LocalDate.parse(v, formatter(pattern));
        } catch (DateTimeParseException | IllegalArgumentException e) {
            return null;
        }
    }

    static LocalDateTime parseTimestamp(String v, String pattern) {
        try {
            if (ISO.equals(pattern)) {
                if (v.length() < 16 || v.charAt(10) != 'T') {
                    return null;
                }
                try {
                    return OffsetDateTime.parse(v).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
                } catch (DateTimeParseException e) {
                    return LocalDateTime.parse(v);
                }
            }
            return LocalDateTime.parse(v, formatter(pattern));
        } catch (DateTimeParseException | IllegalArgumentException e) {
            return null;
        }
    }

    private static DateTimeFormatter formatter(String pattern) {
        return DateTimeFormatter.ofPattern(pattern, Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    }

    /** Year patterns as {@code u}, which strict resolution needs ({@code y} would need an era). */
    static String strict(String pattern) {
        return ISO.equals(pattern) ? pattern : pattern.replace('y', 'u');
    }

    private static String article(ColumnType type) {
        return switch (type) {
            case INTEGER -> "a whole number";
            case NUMBER -> "a number";
            case DATE -> "a date";
            case TIMESTAMP -> "a date and time";
            case BOOLEAN -> "true or false";
            case TEXT -> "text";
        };
    }

    static String shorten(String v) {
        return v.length() <= 40 ? v : v.substring(0, 40) + "…";
    }
}
