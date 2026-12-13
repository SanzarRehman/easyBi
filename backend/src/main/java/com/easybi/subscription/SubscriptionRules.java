package com.easybi.subscription;

import com.easybi.routine.RoutineApi;
import com.easybi.routine.RoutineRules;
import com.easybi.subscription.SubscriptionApi.Frequency;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Schedules of subscriptions: the routine schedules plus MONTHLY. Pure functions, unit-tested. */
public final class SubscriptionRules {

    private SubscriptionRules() {
    }

    /**
     * The first send time strictly after {@code after}. MONTHLY runs on {@code dayOfMonth}, or the month's last day
     * when it is shorter.
     */
    public static Instant next(Frequency frequency, LocalTime at, DayOfWeek dayOfWeek, Integer dayOfMonth,
                               ZoneId zone, Instant after) {
        if (frequency != Frequency.MONTHLY) {
            return RoutineRules.next(RoutineApi.Frequency.valueOf(frequency.name()), at, dayOfWeek, zone, after);
        }
        ZonedDateTime now = after.atZone(zone);
        YearMonth month = YearMonth.from(now);
        for (int i = 0; i < 3; i++) {
            YearMonth m = month.plusMonths(i);
            LocalDate day = m.atDay(Math.min(dayOfMonth, m.lengthOfMonth()));
            ZonedDateTime candidate = ZonedDateTime.of(day, at, zone);
            if (candidate.isAfter(now)) {
                return candidate.toInstant();
            }
        }
        throw new IllegalStateException("No monthly run found");
    }
}
