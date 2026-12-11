package com.easybi.common;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The current time for schedules, the feed and the home page, in the server's business time zone
 * ({@code easybi.timezone}, blank for the JVM default). Wraps the {@link Clock} bean so tests can move time.
 */
@Component
public class AppClock {

    private final Clock clock;
    private final ZoneId zone;

    public AppClock(Clock clock, @Value("${easybi.timezone:}") String zone) {
        this.clock = clock;
        this.zone = zone == null || zone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(zone.trim());
    }

    public Instant now() {
        return clock.instant();
    }

    public OffsetDateTime offsetNow() {
        return OffsetDateTime.ofInstant(now(), zone);
    }

    public ZonedDateTime zonedNow() {
        return ZonedDateTime.ofInstant(now(), zone);
    }

    public LocalDate today() {
        return zonedNow().toLocalDate();
    }

    public ZoneId zone() {
        return zone;
    }

    /** Start of today in the business time zone. */
    public OffsetDateTime startOfToday() {
        return today().atStartOfDay(zone).toOffsetDateTime();
    }
}
