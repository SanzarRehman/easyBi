package com.easybi.subscription;

import com.easybi.subscription.SubscriptionApi.Frequency;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SubscriptionRulesTest {

    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final LocalTime EIGHT = LocalTime.of(8, 0);

    @Test
    void monthlyRunsOnTheDayOrTheMonthsLastDay() {
        assertThat(SubscriptionRules.next(Frequency.MONTHLY, EIGHT, null, 15, UTC, Instant.parse("2024-03-10T00:00:00Z")))
                .isEqualTo(Instant.parse("2024-03-15T08:00:00Z"));
        assertThat(SubscriptionRules.next(Frequency.MONTHLY, EIGHT, null, 15, UTC, Instant.parse("2024-03-15T08:00:00Z")))
                .as("strictly after").isEqualTo(Instant.parse("2024-04-15T08:00:00Z"));
        assertThat(SubscriptionRules.next(Frequency.MONTHLY, EIGHT, null, 31, UTC, Instant.parse("2024-02-01T00:00:00Z")))
                .as("leap February").isEqualTo(Instant.parse("2024-02-29T08:00:00Z"));
        assertThat(SubscriptionRules.next(Frequency.MONTHLY, EIGHT, null, 31, UTC, Instant.parse("2024-04-30T09:00:00Z")))
                .isEqualTo(Instant.parse("2024-05-31T08:00:00Z"));
        assertThat(SubscriptionRules.next(Frequency.MONTHLY, EIGHT, null, 1, BERLIN, Instant.parse("2024-06-30T23:00:00Z")))
                .as("in the subscription's time zone").isEqualTo(Instant.parse("2024-07-01T06:00:00Z"));
    }

    @Test
    void otherFrequenciesFollowTheRoutines() {
        Instant now = Instant.parse("2024-03-10T06:00:00Z");
        assertThat(SubscriptionRules.next(Frequency.DAILY, EIGHT, null, null, UTC, now))
                .isEqualTo(Instant.parse("2024-03-10T08:00:00Z"));
        assertThat(SubscriptionRules.next(Frequency.WEEKLY, EIGHT, DayOfWeek.FRIDAY, null, UTC, now))
                .isEqualTo(Instant.parse("2024-03-15T08:00:00Z"));
        assertThat(SubscriptionRules.next(Frequency.HOURLY, LocalTime.of(0, 30), null, null, UTC, now))
                .isEqualTo(Instant.parse("2024-03-10T06:30:00Z"));
    }

    @Test
    void linksNeedAnAbsoluteAddress() {
        PublicLinks links = new PublicLinks("https://bi.example.com//");
        assertThat(links.item(SubscriptionApi.ItemType.REPORT, 4)).isEqualTo("https://bi.example.com/reports/4");
        assertThat(links.item(SubscriptionApi.ItemType.DASHBOARD, 5)).isEqualTo("https://bi.example.com/dashboards/5");
        assertThat(links.subscriptions()).isEqualTo("https://bi.example.com/routines?tab=subscriptions");
        assertThat(new PublicLinks("/").item(SubscriptionApi.ItemType.REPORT, 4)).isNull();
        assertThat(new PublicLinks(null).subscriptions()).isNull();
        assertThat(new PublicLinks("http://localhost:4200").item(SubscriptionApi.ItemType.REPORT, 1))
                .isEqualTo("http://localhost:4200/reports/1");
    }
}
