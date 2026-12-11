package com.easybi.identity;

import com.easybi.common.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdentityUnitTest {

    /** A clock the test can move forward. */
    private static final class MovableClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-10T10:00:00Z"));

        void advance(Duration duration) {
            now.updateAndGet(i -> i.plus(duration));
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }

    @Test
    void limiterBlocksAfterFiveFailuresAndForgetsAfterTheWindow() {
        MovableClock clock = new MovableClock();
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(clock);

        for (int i = 0; i < LoginAttemptLimiter.MAX_FAILURES; i++) {
            assertThat(limiter.isBlocked("Alice", "10.0.0.1")).isFalse();
            limiter.recordFailure("alice", "10.0.0.1");
        }
        assertThat(limiter.isBlocked("ALICE", "10.0.0.1")).as("usernames are case-insensitive").isTrue();
        assertThat(limiter.isBlocked("alice", "10.0.0.2")).as("other addresses unaffected").isFalse();

        clock.advance(LoginAttemptLimiter.WINDOW.plusSeconds(1));
        assertThat(limiter.isBlocked("alice", "10.0.0.1")).isFalse();
    }

    @Test
    void successfulLoginClearsFailures() {
        LoginAttemptLimiter limiter = new LoginAttemptLimiter(new MovableClock());
        for (int i = 0; i < LoginAttemptLimiter.MAX_FAILURES - 1; i++) {
            limiter.recordFailure("bob", "ip");
        }
        limiter.recordSuccess("bob", "ip");
        limiter.recordFailure("bob", "ip");
        assertThat(limiter.isBlocked("bob", "ip")).isFalse();
    }

    @Test
    void passwordPolicy() {
        assertThatThrownBy(() -> UserService.validatePassword("short")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> UserService.validatePassword(null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> UserService.validatePassword("x".repeat(129))).isInstanceOf(ApiException.class);
        assertThatCode(() -> UserService.validatePassword("long-enough-pw")).doesNotThrowAnyException();
    }

    @Test
    void appUserExposesRolesAsAuthoritiesAndDropsPassword() {
        AppUser user = new AppUser(1, "ann", "Ann", "{bcrypt}hash", true,
                java.util.Set.of(Role.ANALYST, Role.VIEWER));
        assertThat(user.getAuthorities()).extracting(Object::toString)
                .containsExactlyInAnyOrder("ROLE_ANALYST", "ROLE_VIEWER");
        assertThat(user.withoutPassword().getPassword()).isEmpty();
        assertThat(user.hasRole(Role.PLATFORM_ADMIN)).isFalse();
    }
}
