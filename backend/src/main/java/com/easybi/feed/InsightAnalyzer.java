package com.easybi.feed;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Finds what changed in a followed report's result. Pure: no database, no clock, so every rule is unit-tested.
 *
 * <ul>
 *   <li><b>Time series</b> (the result's only dimension has a time grain): the last complete period (the one
 *       before the period containing {@code today}) is compared with the period before it, per measure. For SUM,
 *       COUNT and COUNT_DISTINCT measures a period without a row counts as 0. A change of at least the threshold
 *       (in percent, either way) is a CHANGE; a last-period value above (below) every earlier period, with at least
 *       {@value #MIN_HISTORY} earlier periods, is a RECORD_HIGH (RECORD_LOW).</li>
 *   <li><b>Snapshot</b> (anything else): each measure's current total (the single row, or the sum over rows for SUM
 *       and COUNT measures) is compared with the last stored snapshot, and with all stored snapshots for records.
 *       The totals are returned so the caller can store them.</li>
 * </ul>
 * Nothing is compared from a previous value of 0 (the change has no percentage), and masked or non-numeric
 * columns are ignored.
 */
public final class InsightAnalyzer {

    static final int MIN_HISTORY = 3;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);

    private InsightAnalyzer() {
    }

    public enum Kind { CHANGE, RECORD_HIGH, RECORD_LOW }

    /**
     * One finding. {@code period} names the period (or "now"), {@code previousPeriod} what it was compared with,
     * {@code comparison} reads like "month over month" or "since the last check", {@code periodKey} identifies the
     * period for de-duplication.
     */
    public record Finding(Kind kind, String measure, String label, BigDecimal current, BigDecimal previous,
                          BigDecimal changePct, String period, String previousPeriod, String comparison,
                          String periodKey, int comparedPeriods) {
    }

    /** {@code totals}: measure values to store as snapshots (snapshot mode only; empty for a time series). */
    public record Analysis(boolean timeSeries, List<Finding> findings, Map<String, BigDecimal> totals) {
    }

    public static Analysis analyze(List<ResultColumn> columns, List<List<Object>> rows, boolean truncated,
                                   LocalDate today, BigDecimal thresholdPct,
                                   Map<String, List<BigDecimal>> snapshotHistory) {
        List<Integer> dimensions = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).role() == FieldRole.DIMENSION) {
                dimensions.add(i);
            }
        }
        if (dimensions.size() == 1 && columns.get(dimensions.getFirst()).timeGrain() != null) {
            return new Analysis(true, timeSeries(columns, rows, truncated, dimensions.getFirst(), today, thresholdPct),
                    Map.of());
        }
        return snapshot(columns, rows, truncated, dimensions.isEmpty(), today, thresholdPct,
                snapshotHistory == null ? Map.of() : snapshotHistory);
    }

    // ---- time series --------------------------------------------------------------------------------------------

    private static List<Finding> timeSeries(List<ResultColumn> columns, List<List<Object>> rows, boolean truncated,
                                            int dimension, LocalDate today, BigDecimal threshold) {
        TimeGrain grain = columns.get(dimension).timeGrain();
        LocalDate current = periodStart(today, grain);
        LocalDate last = minus(current, grain);
        LocalDate before = minus(last, grain);
        List<Finding> findings = new ArrayList<>();
        for (int m = 0; m < columns.size(); m++) {
            ResultColumn column = columns.get(m);
            if (column.role() != FieldRole.MEASURE || column.masked()) {
                continue;
            }
            TreeMap<LocalDate, BigDecimal> series = new TreeMap<>();
            for (List<Object> row : rows) {
                LocalDate period = date(row.get(dimension));
                BigDecimal value = number(row.get(m));
                if (period != null && value != null && period.isBefore(current)) {
                    series.merge(period, value, BigDecimal::add);
                }
            }
            boolean zeroWhenMissing = !truncated && additive(column.aggregation());
            BigDecimal now = valueAt(series, last, zeroWhenMissing);
            BigDecimal then = valueAt(series, before, zeroWhenMissing);
            String key = last + "/" + grain;
            BigDecimal pct = changePct(now, then);
            if (pct != null && pct.abs().compareTo(threshold) >= 0) {
                findings.add(new Finding(Kind.CHANGE, column.name(), column.label(), now, then, pct,
                        periodLabel(last, grain), periodLabel(before, grain), comparison(grain), key, 2));
            }
            if (!truncated && series.containsKey(last)) {
                List<BigDecimal> earlier = new ArrayList<>(series.headMap(last).values());
                record(column, series.get(last), earlier, periodLabel(last, grain), key, findings);
            }
        }
        return findings;
    }

    private static BigDecimal valueAt(Map<LocalDate, BigDecimal> series, LocalDate period, boolean zeroWhenMissing) {
        BigDecimal value = series.get(period);
        return value != null ? value : zeroWhenMissing ? BigDecimal.ZERO : null;
    }

    // ---- snapshots ----------------------------------------------------------------------------------------------

    private static Analysis snapshot(List<ResultColumn> columns, List<List<Object>> rows, boolean truncated,
                                     boolean singleRow, LocalDate today, BigDecimal threshold,
                                     Map<String, List<BigDecimal>> history) {
        Map<String, BigDecimal> totals = new LinkedHashMap<>();
        List<Finding> findings = new ArrayList<>();
        for (int m = 0; m < columns.size(); m++) {
            ResultColumn column = columns.get(m);
            if (column.role() != FieldRole.MEASURE || column.masked()) {
                continue;
            }
            BigDecimal total = total(rows, m, singleRow, truncated, column.aggregation());
            if (total == null) {
                continue;
            }
            totals.put(column.name(), total);
            List<BigDecimal> earlier = history.getOrDefault(column.name(), List.of());
            String key = today + "/CHECK";
            if (!earlier.isEmpty()) {
                BigDecimal pct = changePct(total, earlier.getFirst());
                if (pct != null && pct.abs().compareTo(threshold) >= 0) {
                    findings.add(new Finding(Kind.CHANGE, column.name(), column.label(), total, earlier.getFirst(),
                            pct, "now", "the last check", "since the last check", key, 2));
                }
            }
            record(column, total, earlier, "now", key, findings);
        }
        return new Analysis(false, findings, totals);
    }

    private static BigDecimal total(List<List<Object>> rows, int m, boolean singleRow, boolean truncated,
                                    Aggregation aggregation) {
        if (singleRow) {
            return rows.size() == 1 ? number(rows.getFirst().get(m)) : null;
        }
        if (truncated || !(aggregation == Aggregation.SUM || aggregation == Aggregation.COUNT) || rows.isEmpty()) {
            return null;
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (List<Object> row : rows) {
            BigDecimal value = number(row.get(m));
            if (value != null) {
                sum = sum.add(value);
            }
        }
        return sum;
    }

    // ---- shared -------------------------------------------------------------------------------------------------

    private static void record(ResultColumn column, BigDecimal value, List<BigDecimal> earlier, String period,
                               String key, List<Finding> findings) {
        if (earlier.size() < MIN_HISTORY) {
            return;
        }
        BigDecimal max = earlier.stream().reduce(BigDecimal::max).orElseThrow();
        BigDecimal min = earlier.stream().reduce(BigDecimal::min).orElseThrow();
        if (value.compareTo(max) > 0) {
            findings.add(new Finding(Kind.RECORD_HIGH, column.name(), column.label(), value, max, null, period,
                    null, null, key, earlier.size() + 1));
        } else if (value.compareTo(min) < 0) {
            findings.add(new Finding(Kind.RECORD_LOW, column.name(), column.label(), value, min, null, period,
                    null, null, key, earlier.size() + 1));
        }
    }

    /** Percentage change from {@code previous} to {@code current}, one decimal; null when it has none. */
    public static BigDecimal changePct(BigDecimal current, BigDecimal previous) {
        if (current == null || previous == null || previous.signum() == 0) {
            return null;
        }
        return current.subtract(previous).multiply(BigDecimal.valueOf(100))
                .divide(previous.abs(), 1, RoundingMode.HALF_UP);
    }

    static boolean additive(Aggregation aggregation) {
        return aggregation == Aggregation.SUM || aggregation == Aggregation.COUNT
                || aggregation == Aggregation.COUNT_DISTINCT;
    }

    static LocalDate periodStart(LocalDate day, TimeGrain grain) {
        return switch (grain) {
            case DAY -> day;
            case WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> day.withDayOfMonth(1);
            case QUARTER -> LocalDate.of(day.getYear(), (day.get(IsoFields.QUARTER_OF_YEAR) - 1) * 3 + 1, 1);
            case YEAR -> day.withDayOfYear(1);
        };
    }

    static LocalDate minus(LocalDate start, TimeGrain grain) {
        return switch (grain) {
            case DAY -> start.minusDays(1);
            case WEEK -> start.minusWeeks(1);
            case MONTH -> start.minusMonths(1);
            case QUARTER -> start.minusMonths(3);
            case YEAR -> start.minusYears(1);
        };
    }

    static String periodLabel(LocalDate start, TimeGrain grain) {
        return switch (grain) {
            case DAY -> DAY.format(start);
            case WEEK -> "the week of " + DAY.format(start);
            case MONTH -> MONTH.format(start);
            case QUARTER -> "Q" + start.get(IsoFields.QUARTER_OF_YEAR) + " " + start.getYear();
            case YEAR -> String.valueOf(start.getYear());
        };
    }

    static String comparison(TimeGrain grain) {
        return switch (grain) {
            case DAY -> "day over day";
            case WEEK -> "week over week";
            case MONTH -> "month over month";
            case QUARTER -> "quarter over quarter";
            case YEAR -> "year over year";
        };
    }

    public static LocalDate date(Object cell) {
        if (!(cell instanceof String s) || s.length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(s.substring(0, 10));
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    public static BigDecimal number(Object cell) {
        return switch (cell) {
            case BigDecimal b -> b;
            case Long l -> BigDecimal.valueOf(l);
            case Integer i -> BigDecimal.valueOf(i);
            case Short s -> BigDecimal.valueOf(s);
            case Double d -> d.isNaN() || d.isInfinite() ? null : BigDecimal.valueOf(d);
            case Float f -> f.isNaN() || f.isInfinite() ? null : BigDecimal.valueOf(f);
            case Number n -> new BigDecimal(n.toString());
            case null, default -> null;
        };
    }

    /** "1,234.5" (at most two decimals). */
    public static String format(BigDecimal value) {
        if (value == null) {
            return "–";
        }
        DecimalFormat format = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.ENGLISH));
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(value);
    }

    /** "18%" or "2.5%" (one decimal under 10%), without a sign. */
    public static String formatPct(BigDecimal pct) {
        BigDecimal abs = pct.abs();
        BigDecimal shown = abs.compareTo(BigDecimal.TEN) >= 0 ? abs.setScale(0, RoundingMode.HALF_UP)
                : abs.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros();
        return shown.toPlainString() + "%";
    }
}
