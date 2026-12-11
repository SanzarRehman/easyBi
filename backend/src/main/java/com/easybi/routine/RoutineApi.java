package com.easybi.routine;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.OffsetDateTime;

/** Request and response shapes of routines (scheduled checks of a report). */
public final class RoutineApi {

    private RoutineApi() {
    }

    public enum Frequency { HOURLY, DAILY, WEEKLY }

    /**
     * GT, GTE, LT, LTE compare the measure's value with {@code threshold}. CHANGE_PCT_GT and CHANGE_PCT_LT compare
     * its change in percent since the routine's last successful run (for a drop of more than 10%, use
     * CHANGE_PCT_LT with -10); the first run, or a previous value of 0, never meets them.
     */
    public enum Operator { GT, GTE, LT, LTE, CHANGE_PCT_GT, CHANGE_PCT_LT }

    public enum RunStatus { SUCCESS, FAILED }

    public enum Trigger { SCHEDULED, MANUAL }

    /**
     * When the routine runs: {@code time} is "HH:mm" in {@code timezone} (an IANA zone such as "Europe/Berlin";
     * default the server's). HOURLY uses only the minutes; WEEKLY needs {@code dayOfWeek} (MONDAY..SUNDAY).
     */
    public record Schedule(Frequency frequency, String time, DayOfWeek dayOfWeek, String timezone) {
    }

    /** {@code measure} is a measure column name of the report's result, for example "total_amount__sum". */
    public record Condition(String measure, Operator operator, BigDecimal threshold) {
    }

    /** Create or replace a routine. {@code enabled} defaults to true. */
    public record RoutineRequest(String name, Long reportId, Schedule schedule, Condition condition,
                                 Boolean enabled) {
    }

    public record RoutineView(long id, String name, long reportId, String reportName, long workspaceId,
                              Schedule schedule, Condition condition, boolean enabled, OffsetDateTime nextRunAt,
                              OffsetDateTime lastRunAt, RunStatus lastStatus, int consecutiveFailures,
                              OffsetDateTime createdAt, OffsetDateTime updatedAt) {
    }

    /**
     * One run. {@code value} is the condition measure's value (null without a condition); {@code conditionMet} is
     * null without a condition.
     */
    public record RunView(long id, long routineId, Trigger trigger, OffsetDateTime startedAt, RunStatus status,
                          Integer rowCount, Long millis, Boolean conditionMet, BigDecimal value, String error) {
    }
}
