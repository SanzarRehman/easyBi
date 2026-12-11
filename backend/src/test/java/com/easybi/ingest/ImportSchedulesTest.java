package com.easybi.ingest;

import com.easybi.common.ApiException;
import com.easybi.common.AppClock;
import com.easybi.ingest.ImportApi.ScheduleRequest;
import com.easybi.ingest.ImportRepository.Frequency;
import com.easybi.ingest.ImportRepository.ImportTable;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImportSchedulesTest {

    private static final Instant NOW = Instant.parse("2026-05-14T10:20:00Z"); // a Thursday
    private final ImportSchedules schedules = new ImportSchedules(null,
            new AppClock(Clock.fixed(NOW, ZoneOffset.UTC), "Europe/Berlin"));

    @Test
    void schedulesAreValidated() {
        assertThat(schedules.validate(null)).isEqualTo(new ImportSchedules.Schedule(Frequency.MANUAL, null, null));
        assertThat(schedules.validate(new ScheduleRequest(Frequency.HOURLY, null, null)).time()).isEqualTo("00:00");
        assertThat(schedules.validate(new ScheduleRequest(Frequency.WEEKLY, "07:30", "monday")).day())
                .isEqualTo(DayOfWeek.MONDAY);
        assertThatThrownBy(() -> schedules.validate(new ScheduleRequest(Frequency.DAILY, null, null)))
                .isInstanceOf(ApiException.class).hasMessageContaining("HH:mm");
        assertThatThrownBy(() -> schedules.validate(new ScheduleRequest(Frequency.DAILY, "24:00", null)))
                .hasMessageContaining("HH:mm");
        assertThatThrownBy(() -> schedules.validate(new ScheduleRequest(Frequency.WEEKLY, "07:00", "someday")))
                .hasMessageContaining("MONDAY to SUNDAY");
    }

    @Test
    void nextRunsUseTheBusinessTimeZone() {
        assertThat(schedules.next(new ImportSchedules.Schedule(Frequency.MANUAL, null, null), NOW)).isNull();
        assertThat(schedules.next(new ImportSchedules.Schedule(Frequency.HOURLY, "00:45", null), NOW))
                .isEqualTo(Instant.parse("2026-05-14T10:45:00Z"));
        assertThat(schedules.next(new ImportSchedules.Schedule(Frequency.DAILY, "06:00", null), NOW))
                .as("06:00 Berlin (UTC+2) tomorrow").isEqualTo(Instant.parse("2026-05-15T04:00:00Z"));
        assertThat(schedules.next(new ImportSchedules.Schedule(Frequency.WEEKLY, "08:00", DayOfWeek.MONDAY), NOW))
                .isEqualTo(Instant.parse("2026-05-18T06:00:00Z"));
        ImportTable broken = new ImportTable(1, 1, "t", "REST_API", "/", Map.of(), List.of(), null, null,
                Frequency.WEEKLY, "08:00", "NOT_A_DAY", null, null, null, null, null, null);
        assertThat(schedules.next(broken, NOW)).isNull();
        ImportTable daily = new ImportTable(1, 1, "t", "REST_API", "/", Map.of(), List.of(), null, null,
                Frequency.DAILY, "12:00", null, null, null, null, null, null, null);
        assertThat(schedules.next(daily, NOW)).isEqualTo(Instant.parse("2026-05-14T10:00:00Z").plusSeconds(86400));
        assertThat(schedules.view(daily, true).timeZone()).isEqualTo("Europe/Berlin");
    }
}
