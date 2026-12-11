package com.easybi.query;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/**
 * Relative date periods for the RELATIVE_DATE filter, resolved to a half-open range {@code [from, to)} of dates on
 * the server's calendar. Bounds are computed here and bound as parameters, so the SQL never changes with the date.
 */
public final class RelativeDates {

    private RelativeDates() {
    }

    public enum Period {
        TODAY, YESTERDAY, LAST_7_DAYS, LAST_30_DAYS, LAST_90_DAYS, LAST_12_MONTHS, THIS_WEEK, THIS_MONTH,
        THIS_QUARTER, THIS_YEAR, PREVIOUS_WEEK, PREVIOUS_MONTH, PREVIOUS_QUARTER, PREVIOUS_YEAR
    }

    /** {@code from} inclusive, {@code to} exclusive. */
    public record Range(LocalDate from, LocalDate to) {
    }

    /** The "last N days" periods include today. */
    public static Range range(Period period, LocalDate today) {
        LocalDate tomorrow = today.plusDays(1);
        LocalDate week = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate month = today.withDayOfMonth(1);
        LocalDate quarter = month.withMonth((today.getMonthValue() - 1) / 3 * 3 + 1);
        LocalDate year = today.withDayOfYear(1);
        return switch (period) {
            case TODAY -> new Range(today, tomorrow);
            case YESTERDAY -> new Range(today.minusDays(1), today);
            case LAST_7_DAYS -> new Range(today.minusDays(6), tomorrow);
            case LAST_30_DAYS -> new Range(today.minusDays(29), tomorrow);
            case LAST_90_DAYS -> new Range(today.minusDays(89), tomorrow);
            case LAST_12_MONTHS -> new Range(today.minusMonths(12).plusDays(1), tomorrow);
            case THIS_WEEK -> new Range(week, week.plusWeeks(1));
            case THIS_MONTH -> new Range(month, month.plusMonths(1));
            case THIS_QUARTER -> new Range(quarter, quarter.plusMonths(3));
            case THIS_YEAR -> new Range(year, year.plusYears(1));
            case PREVIOUS_WEEK -> new Range(week.minusWeeks(1), week);
            case PREVIOUS_MONTH -> new Range(month.minusMonths(1), month);
            case PREVIOUS_QUARTER -> new Range(quarter.minusMonths(3), quarter);
            case PREVIOUS_YEAR -> new Range(year.minusYears(1), year);
        };
    }
}
