package com.easybi.embed;

import com.easybi.MutableClock;
import com.easybi.common.ApiException;
import com.easybi.embed.EmbedTokenService.Grant;
import com.easybi.query.QueryCompiler.AppliedRowFilter;
import com.easybi.query.QueryCompiler.AppliedSecurity;
import com.easybi.query.QueryResult;
import com.easybi.share.ShareApi.ItemType;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class EmbedUnitTest {

    @Test
    void originsAreNormalisedAndAnythingElseIsRefused() {
        assertThat(Origins.normalize(List.of(" HTTPS://Intranet.Example.com/ ", "http://localhost:8080",
                "https://*.example.org", "https://intranet.example.com", ""))).containsExactly(
                "https://intranet.example.com", "http://localhost:8080", "https://*.example.org");
        assertThat(Origins.normalize(null)).isEmpty();
        for (String bad : List.of("intranet.example.com", "https://a.example.com/path", "https://a b.com",
                "https://x.com; script-src *", "'self'", "*", "ftp://x.com", "https://*.*.x.com", "https://x.com:123456",
                "javascript:alert(1)", "https://-bad.com")) {
            assertThatThrownBy(() -> Origins.normalize(List.of(bad))).as(bad)
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("is not a web origin");
        }
        String[] many = new String[21];
        Arrays.setAll(many, i -> "https://h" + i + ".example.com");
        assertThatThrownBy(() -> Origins.normalize(List.of(many))).hasMessageContaining("At most 20");
        assertThat(Origins.split(" https://a.com,https://b.com\nhttps://c.com ")).containsExactly("https://a.com",
                "https://b.com", "https://c.com");
        assertThat(Origins.split(null)).isEmpty();
        assertThat(Origins.split(" ")).isEmpty();
    }

    @Test
    void propertiesHaveSafeDefaultsAndRefuseBadOrigins() {
        EmbedProperties d = EmbedProperties.defaults();
        assertThat(d.publicEnabled()).isTrue();
        assertThat(d.allowedOrigins()).isEmpty();
        assertThat(d.publicRateLimitPerMinute()).isEqualTo(120);
        assertThat(d.defaultExpiryDays()).isEqualTo(30);
        assertThat(d.maxExpiryDays()).isEqualTo(365);
        EmbedProperties tight = new EmbedProperties(false, List.of("https://portal.example.com"), 0, 400, 10);
        assertThat(tight.publicEnabled()).isFalse();
        assertThat(tight.publicRateLimitPerMinute()).isEqualTo(1);
        assertThat(tight.maxExpiryDays()).isEqualTo(10);
        assertThat(tight.defaultExpiryDays()).as("never above the maximum").isEqualTo(10);
        assertThat(new EmbedProperties(null, null, null, null, 7).defaultExpiryDays()).isEqualTo(7);
        assertThatThrownBy(() -> new EmbedProperties(null, List.of("https://x.com/path"), null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void framePolicyFollowsThePageAndItsToken() {
        EmbedTokenService tokens = mock(EmbedTokenService.class);
        FramePolicy policy = new FramePolicy(tokens, new EmbedProperties(null,
                List.of("https://portal.example.com"), null, null, null));
        assertThat(policy.secure()).isEqualTo("'self' https://portal.example.com");
        assertThat(new FramePolicy(tokens, EmbedProperties.defaults()).secure()).isEqualTo("'self'");
        assertThat(policy.forPage("/embed/dashboards/12")).isEqualTo("'self' https://portal.example.com");
        assertThat(policy.forPage("/embed/reports/3/?x=1")).isEqualTo("'self' https://portal.example.com");
        assertThat(policy.forPage("/dashboards/12")).isEqualTo("'none'");
        assertThat(policy.forPage("/embed/signed-in")).isEqualTo("'none'");
        assertThat(policy.forPage(null)).isEqualTo("'none'");
        assertThat(policy.forPage("/embed/dashboards/1?" + "x".repeat(5000))).isEqualTo("'none'");

        String token = "ebe_" + "a".repeat(43);
        org.mockito.Mockito.doThrow(new ApiException(HttpStatus.NOT_FOUND, "no")).when(tokens)
                .resolve(anyString(), org.mockito.ArgumentMatchers.any(), anyLong(), anyBoolean());
        org.mockito.Mockito.doReturn(new Grant(1, null, null, List.of("https://a.example.com",
                "https://b.example.com"))).when(tokens).resolve(token, ItemType.DASHBOARD, 12, false);
        org.mockito.Mockito.doReturn(new Grant(1, null, null, List.of())).when(tokens)
                .resolve(token, ItemType.REPORT, 4, false);
        assertThat(policy.forPage("/embed/dashboards/12?a=b&token=" + token))
                .isEqualTo("https://a.example.com https://b.example.com");
        assertThat(policy.forPage("/embed/reports/4?token=" + token)).as("no origins: any site").isEqualTo("*");
        assertThat(policy.forPage("/embed/reports/4?token=bad")).isEqualTo("'none'");
        assertThat(policy.forPage("/embed/reports/4?token=%zz")).isEqualTo("'none'");
        assertThat(FramePolicy.forToken(List.of())).isEqualTo("*");
        verify(tokens, never()).resolve(anyString(), eq(ItemType.DASHBOARD), eq(12L), eq(true));
    }

    @Test
    void theRateLimitCountsPerTokenPerMinute() {
        MutableClock clock = new MutableClock();
        clock.set(Instant.parse("2026-01-01T10:00:05Z"));
        EmbedRateLimiter limiter = new EmbedRateLimiter(clock, new EmbedProperties(null, null, 3, null, null));
        assertThat(limiter.tryAcquire(1)).isTrue();
        assertThat(limiter.tryAcquire(1)).isTrue();
        assertThat(limiter.tryAcquire(1)).isTrue();
        assertThat(limiter.tryAcquire(1)).isFalse();
        assertThat(limiter.tryAcquire(2)).as("another token has its own budget").isTrue();
        clock.advance(Duration.ofMinutes(1));
        assertThat(limiter.tryAcquire(1)).as("a new minute").isTrue();
    }

    @Test
    void publicResultsLoseTheSqlAndTheRowFilters() {
        AppliedSecurity security = new AppliedSecurity(List.of(new AppliedRowFilter("t", "region", "region",
                List.of("NORTH"), 1)), List.of("email"), false, "reason");
        QueryResult result = new QueryResult(5L, List.of(), List.of(List.of(1)), 1, false, List.of("w"), security,
                "select secret", 3, OffsetDateTime.now());
        QueryResult safe = PublicEmbedService.sanitize(result);
        assertThat(safe.sql()).isNull();
        assertThat(safe.appliedSecurity().rowFilters()).isEmpty();
        assertThat(safe.appliedSecurity().noRowsReason()).isNull();
        assertThat(safe.appliedSecurity().maskedFields()).containsExactly("email");
        assertThat(safe.rows()).isEqualTo(result.rows());
        assertThat(safe.warnings()).containsExactly("w");
        assertThat(PublicEmbedService.sanitize(null)).isNull();
        QueryResult noSecurity = new QueryResult(5L, List.of(), List.of(), 0, false, List.of(), null, null, 0,
                OffsetDateTime.now());
        assertThat(PublicEmbedService.sanitize(noSecurity).appliedSecurity().noRows()).isFalse();
    }
}
