package com.easybi.ingest;

import com.easybi.common.AppClock;
import com.easybi.connector.ConnectorFields;
import com.easybi.ingest.ImportApi.ScheduleRequest;
import com.easybi.ingest.ImportApi.ScheduleView;
import com.easybi.ingest.ImportRepository.Frequency;
import com.easybi.ingest.ImportRepository.ImportTable;
import com.easybi.routine.RoutineApi;
import com.easybi.routine.RoutineRules;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Refresh schedules of API tables: MANUAL, HOURLY (at the minute of {@code time}), DAILY at HH:mm, WEEKLY on a
 * day at HH:mm, in the business time zone ({@code easybi.timezone}).
 */
@Component
public class ImportSchedules {

    private static final Pattern TIME = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");

    private final ImportRepository repository;
    private final AppClock clock;

    public ImportSchedules(ImportRepository repository, AppClock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** A checked schedule. */
    public record Schedule(Frequency frequency, String time, DayOfWeek day) {
    }

    public Schedule validate(ScheduleRequest request) {
        Frequency frequency = request == null || request.frequency() == null ? Frequency.MANUAL
                : request.frequency();
        if (frequency == Frequency.MANUAL) {
            return new Schedule(frequency, null, null);
        }
        String time = request.time() == null || request.time().isBlank()
                ? (frequency == Frequency.HOURLY ? "00:00" : null) : request.time().trim();
        if (time == null || !TIME.matcher(time).matches()) {
            throw ConnectorFields.bad("The time must be HH:mm (00:00 to 23:59)");
        }
        DayOfWeek day = null;
        if (frequency == Frequency.WEEKLY) {
            try {
                day = DayOfWeek.valueOf(String.valueOf(request.day()).trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw ConnectorFields.bad("A weekly schedule needs a day: MONDAY to SUNDAY");
            }
        }
        return new Schedule(frequency, time, day);
    }

    /** Stores the schedule and the table's next run. */
    public ScheduleView apply(ImportTable table, Schedule schedule) {
        Instant next = next(schedule, clock.now());
        repository.schedule(table.id(), schedule.frequency(), schedule.time(),
                schedule.day() == null ? null : schedule.day().name(), next);
        return view(repository.table(table.id()).orElseThrow(), true);
    }

    /** The first run strictly after {@code after}, or null for MANUAL. */
    public Instant next(Schedule schedule, Instant after) {
        if (schedule.frequency() == Frequency.MANUAL) {
            return null;
        }
        LocalTime at = LocalTime.parse(schedule.time());
        return RoutineRules.next(RoutineApi.Frequency.valueOf(schedule.frequency().name()), at, schedule.day(),
                clock.zone(), after);
    }

    /** The next run of a stored table's schedule after {@code after} (null when manual or unreadable). */
    public Instant next(ImportTable table, Instant after) {
        try {
            DayOfWeek day = table.scheduleDay() == null ? null : DayOfWeek.valueOf(table.scheduleDay());
            return next(new Schedule(table.frequency(), table.scheduleTime(), day), after);
        } catch (IllegalArgumentException | DateTimeParseException | NullPointerException e) {
            return null;
        }
    }

    public ScheduleView view(ImportTable table, boolean schedulable) {
        return new ScheduleView(table.frequency(), table.scheduleTime(), table.scheduleDay(), table.nextRunAt(),
                schedulable, clock.zone().getId());
    }
}
