package com.easybi.routine;

import com.easybi.dataset.DatasetModel.Aggregation;
import com.easybi.dataset.DatasetModel.FieldRole;
import com.easybi.feed.InsightAnalyzer;
import com.easybi.query.QueryCompiler.ResultColumn;
import com.easybi.routine.RoutineApi.Frequency;
import com.easybi.routine.RoutineApi.Operator;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

/** Schedules and conditions of routines. Pure functions, unit-tested. */
public final class RoutineRules {

    private RoutineRules() {
    }

    /** A condition that cannot be checked against a result; the run fails with this message. */
    public static class NotEvaluable extends RuntimeException {
        public NotEvaluable(String message) {
            super(message);
        }
    }

    /**
     * The first run time strictly after {@code after}. Wall-clock times that do not exist on a day (daylight saving
     * gaps) move forward with the clock.
     */
    public static Instant next(Frequency frequency, LocalTime at, DayOfWeek dayOfWeek, ZoneId zone, Instant after) {
        ZonedDateTime now = after.atZone(zone);
        ZonedDateTime candidate = switch (frequency) {
            case HOURLY -> {
                ZonedDateTime c = now.truncatedTo(ChronoUnit.HOURS).withMinute(at.getMinute());
                yield c.isAfter(now) ? c : c.plusHours(1);
            }
            case DAILY -> {
                ZonedDateTime c = ZonedDateTime.of(now.toLocalDate(), at, zone);
                yield c.isAfter(now) ? c : ZonedDateTime.of(now.toLocalDate().plusDays(1), at, zone);
            }
            case WEEKLY -> {
                LocalDate day = now.toLocalDate().with(TemporalAdjusters.nextOrSame(dayOfWeek));
                ZonedDateTime c = ZonedDateTime.of(day, at, zone);
                yield c.isAfter(now) ? c : ZonedDateTime.of(day.plusWeeks(1), at, zone);
            }
        };
        return candidate.toInstant();
    }

    /**
     * The value a condition looks at: the measure in the only row; with a time grain, in the latest period (summed
     * for SUM and COUNT measures when other dimensions split it); otherwise the sum over all rows for SUM and COUNT
     * measures. An empty result counts as 0 for SUM and COUNT measures.
     */
    public static BigDecimal observe(List<ResultColumn> columns, List<List<Object>> rows, boolean truncated,
                                     String measure) {
        int index = -1;
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).role() == FieldRole.MEASURE && columns.get(i).name().equals(measure)) {
                index = i;
            }
        }
        if (index < 0) {
            throw new NotEvaluable("The report no longer has the measure '" + measure + "'");
        }
        ResultColumn column = columns.get(index);
        boolean additive = column.aggregation() == Aggregation.SUM || column.aggregation() == Aggregation.COUNT;
        if (rows.isEmpty()) {
            if (additive) {
                return BigDecimal.ZERO;
            }
            throw new NotEvaluable("The report returned no rows");
        }
        if (rows.size() == 1) {
            return value(rows.getFirst().get(index), measure);
        }
        int time = -1;
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).role() == FieldRole.DIMENSION && columns.get(i).timeGrain() != null) {
                time = i;
            }
        }
        List<List<Object>> considered = rows;
        if (time >= 0) {
            int t = time;
            LocalDate latest = rows.stream().map(r -> InsightAnalyzer.date(r.get(t))).filter(d -> d != null)
                    .max(LocalDate::compareTo).orElse(null);
            considered = rows.stream().filter(r -> latest != null && latest.equals(InsightAnalyzer.date(r.get(t))))
                    .toList();
            if (considered.size() == 1) {
                return value(considered.getFirst().get(index), measure);
            }
        }
        if (!additive || truncated || considered.isEmpty()) {
            throw new NotEvaluable("The condition cannot be checked: the report returns several rows for '"
                    + measure + "'; use a report with one row, a time grain, or a SUM or COUNT measure");
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (List<Object> row : considered) {
            BigDecimal v = InsightAnalyzer.number(row.get(index));
            sum = v == null ? sum : sum.add(v);
        }
        return sum;
    }

    /** Whether the condition holds; {@code previous} is the value at the last successful run (may be null). */
    public static boolean met(Operator operator, BigDecimal threshold, BigDecimal value, BigDecimal previous) {
        return switch (operator) {
            case GT -> value.compareTo(threshold) > 0;
            case GTE -> value.compareTo(threshold) >= 0;
            case LT -> value.compareTo(threshold) < 0;
            case LTE -> value.compareTo(threshold) <= 0;
            case CHANGE_PCT_GT, CHANGE_PCT_LT -> {
                BigDecimal pct = InsightAnalyzer.changePct(value, previous);
                yield pct != null && (operator == Operator.CHANGE_PCT_GT ? pct.compareTo(threshold) > 0
                        : pct.compareTo(threshold) < 0);
            }
        };
    }

    /** "above 100", "at or below 5", "more than +10% change", ... for alert titles. */
    public static String describe(Operator operator, BigDecimal threshold) {
        String t = InsightAnalyzer.format(threshold);
        return switch (operator) {
            case GT -> "above " + t;
            case GTE -> "at or above " + t;
            case LT -> "below " + t;
            case LTE -> "at or below " + t;
            case CHANGE_PCT_GT -> "a change of more than " + t + "% since the last run";
            case CHANGE_PCT_LT -> "a change of less than " + t + "% since the last run";
        };
    }

    private static BigDecimal value(Object cell, String measure) {
        BigDecimal value = InsightAnalyzer.number(cell);
        if (value == null) {
            throw new NotEvaluable("The measure '" + measure + "' has no numeric value");
        }
        return value;
    }
}
