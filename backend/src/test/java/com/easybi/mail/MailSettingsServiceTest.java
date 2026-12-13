package com.easybi.mail;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.connection.SecretCipher;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import com.easybi.mail.MailOverride.PasswordMode;
import com.easybi.mail.MailSettingsApi.SettingsView;
import com.easybi.mail.MailSettingsApi.UpdateRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MailSettingsServiceTest {

    private final MailSettingsStore store = mock(MailSettingsStore.class);
    private final SecretCipher cipher = mock(SecretCipher.class);
    private final AuditService audit = mock(AuditService.class);
    private final AppUser admin = new AppUser(1, "admin", "Admin", "", true, Set.of(Role.PLATFORM_ADMIN));
    private static final MailProperties ENV = new MailProperties("smtp.env.example", "2525", "env-user",
            "env-secret", " ", "none");

    private MailSettingsService service(MailProperties env, MailOverride saved) {
        when(store.load()).thenReturn(saved == null ? Optional.empty()
                : Optional.of(new MailSettingsStore.Saved(saved, "admin", Instant.parse("2024-01-01T00:00:00Z"))));
        return new MailSettingsService(store, env, cipher, audit);
    }

    @Test
    void theEnvironmentAppliesUntilSomethingIsSaved() {
        MailSettingsService service = service(ENV, null);
        MailConfig c = service.current();
        assertThat(c.enabled()).isTrue();
        assertThat(c.host()).isEqualTo("smtp.env.example");
        assertThat(c.port()).isEqualTo(2525);
        assertThat(c.tls()).isEqualTo(Tls.NONE);
        assertThat(c.from()).as("no address: the fallback").isEqualTo("noreply@easybi.local");
        assertThat(c.toString()).doesNotContain("env-secret");
        SettingsView view = service.view();
        assertThat(view.savedInUi()).isFalse();
        assertThat(view.password().passwordSet()).isTrue();
        assertThat(view.password().source()).isEqualTo("ENVIRONMENT");
        assertThat(view.fields().get("host").source()).isEqualTo("ENVIRONMENT");
        assertThat(view.fields().get("tls").environment()).isEqualTo("NONE");
        assertThat(view.tlsModes()).containsExactly("NONE", "STARTTLS", "SSL");
        assertThat(view.toString()).doesNotContain("env-secret");
        assertThat(service(MailProperties.unset(), null).enabled()).as("no host: email is off").isFalse();
    }

    @Test
    void defaultsFollowTheTlsMode() {
        assertThat(MailConfig.of(new MailProperties("h", null, null, null, null, "SSL"), null).port()).isEqualTo(465);
        assertThat(MailConfig.of(new MailProperties("h", "x", null, null, null, "bogus"), null).port()).isEqualTo(587);
        assertThat(MailConfig.of(new MailProperties("h", "99999", "me@example.com", null, null, null), null))
                .satisfies(c -> {
                    assertThat(c.port()).isEqualTo(587);
                    assertThat(c.tls()).isEqualTo(Tls.STARTTLS);
                    assertThat(c.from()).isEqualTo("me@example.com");
                });
        MailOverride none = new MailOverride(null, null, null, PasswordMode.NONE, null, null, null);
        assertThat(MailConfig.of(ENV, none).password()).isNull();
        assertThatThrownBy(() -> new MailOverride(null, null, null, PasswordMode.STORED, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new MailOverride("h", 1, "u", PasswordMode.STORED, "pw", "f@x.io", Tls.SSL).toString())
                .doesNotContain("pw\"").doesNotContain("=pw");
        assertThat(ENV.toString()).doesNotContain("env-secret");
    }

    @Test
    void savesValidSettingsKeepingThePasswordWhenBlank() {
        MailOverride saved = new MailOverride("smtp.example.com", 587, "bot", PasswordMode.STORED, "s3cret",
                "bi@example.com", Tls.STARTTLS);
        MailSettingsService service = service(ENV, saved);
        service.update(admin, new UpdateRequest("smtp.example.com", 587, "bot2", "", null, "bi@example.com",
                "starttls"));
        ArgumentCaptor<MailOverride> stored = ArgumentCaptor.forClass(MailOverride.class);
        verify(store).save(stored.capture(), eq("admin"));
        assertThat(stored.getValue().password()).isEqualTo("s3cret");
        assertThat(stored.getValue().username()).isEqualTo("bot2");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> details = ArgumentCaptor.forClass(Map.class);
        verify(audit).record(eq("admin"), eq("MAIL_SETTINGS_UPDATE"), eq("MAIL_SETTINGS"), eq("smtp"),
                details.capture());
        assertThat(details.getValue().get("changes")).isEqualTo(List.of("username"));
        assertThat(details.getValue().toString()).doesNotContain("s3cret");
    }

    @Test
    void aSavedPasswordOnlyGoesToItsOwnServer() {
        MailOverride saved = new MailOverride("smtp.example.com", 587, "bot", PasswordMode.STORED, "s3cret", null,
                null);
        MailSettingsService service = service(ENV, saved);
        assertThatThrownBy(() -> service.update(admin, new UpdateRequest("evil.example.net", 587, "bot", null, null,
                null, null))).isInstanceOf(ApiException.class).hasMessageContaining("password again");
        assertThatThrownBy(() -> service.update(admin, new UpdateRequest("smtp.example.com", 25, "bot", null, null,
                null, null))).hasMessageContaining("password again");
        verify(store, never()).save(any(), any());
        service.update(admin, new UpdateRequest("evil.example.net", 587, "bot", "typed-again", null, null, null));
        verify(store).save(any(), eq("admin"));
    }

    @Test
    void theEnvironmentPasswordMayGoToTheEnvironmentServer() {
        MailOverride saved = new MailOverride("other.example.com", null, null, null, null, null, null);
        MailSettingsService service = service(ENV, saved);
        service.update(admin, new UpdateRequest(null, null, null, null, null, null, null));
        verify(store).save(any(), eq("admin"));
    }

    @Test
    void clearingOrForgettingThePassword() {
        MailOverride saved = new MailOverride(null, null, null, PasswordMode.STORED, "pw", null, null);
        assertThat(MailSettingsService.validate(new UpdateRequest(null, null, null, null, "clear", null, null), saved)
                .passwordMode()).isEqualTo(PasswordMode.NONE);
        MailOverride env = MailSettingsService.validate(new UpdateRequest(null, null, null, null, "ENVIRONMENT", null,
                null), saved);
        assertThat(env.passwordMode()).isNull();
        assertThat(env.password()).isNull();
        assertThat(MailSettingsService.changes(saved, env, false)).containsExactly("password");
        assertThat(MailSettingsService.changes(MailOverride.NONE, new MailOverride("h", 1, "u", null, null, "f@x.io",
                Tls.SSL), false)).containsExactly("host", "port", "username", "from", "tls");
    }

    @Test
    void rejectsInvalidValuesTogether() {
        assertThatThrownBy(() -> MailSettingsService.validate(new UpdateRequest("https://smtp.example.com:25", 0,
                "u".repeat(400), " ", "SOMETIMES", "not an address", "TLS1.3"), MailOverride.NONE))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("host must be")
                .hasMessageContaining("port must be")
                .hasMessageContaining("username is too long")
                .hasMessageContaining("from must be")
                .hasMessageContaining("tls must be")
                .hasMessageContaining("password must be")
                .hasMessageContaining("passwordAction must be");
        assertThat(MailSettingsService.validate(new UpdateRequest("[::1]", 25, null, null, null, null, null),
                MailOverride.NONE).host()).isEqualTo("[::1]");
        assertThatThrownBy(() -> service(ENV, null).update(admin, null)).isInstanceOf(ApiException.class);
    }

    @Test
    void resetForgetsTheSavedSettings() {
        MailSettingsService service = service(ENV, new MailOverride("h", null, null, null, null, null, null));
        service.reset(admin);
        verify(store).delete();
        verify(audit).record(eq("admin"), eq("MAIL_SETTINGS_RESET"), eq("MAIL_SETTINGS"), eq("smtp"), any(Map.class));
    }
}
