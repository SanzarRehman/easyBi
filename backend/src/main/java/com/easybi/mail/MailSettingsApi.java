package com.easybi.mail;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** The email settings API (PLATFORM_ADMIN only). No response ever carries the SMTP password. */
public final class MailSettingsApi {

    private MailSettingsApi() {
    }

    /**
     * The settings to save, replacing what was saved before. A null or blank field means "use the environment
     * value". {@code password}: a new password; blank or absent keeps the saved one, unless {@code passwordAction}
     * is CLEAR (use no password) or ENVIRONMENT (forget the saved password and use the environment's).
     *
     * @param tls NONE, STARTTLS or SSL
     */
    public record UpdateRequest(String host, Integer port, String username, String password, String passwordAction,
                                String from, String tls) {
    }

    /** One setting: the value saved in the app (null: none), the environment's value, and which applies. */
    public record Field(Object value, Object environment, String source) {
    }

    /** Whether a password applies and where it comes from (UI, ENVIRONMENT, or NONE: cleared in the app). */
    public record PasswordView(boolean passwordSet, String source, boolean environmentPasswordSet) {
    }

    /** What EasyBI sends with now. Email is on when a host is set. */
    public record Effective(boolean enabled, String host, int port, String username, String from, String tls) {
    }

    public record SettingsView(Map<String, Field> fields, PasswordView password, Effective effective,
                               boolean savedInUi, String updatedBy, Instant updatedAt, List<String> tlsModes,
                               boolean secretKeyConfigured) {
    }

    /** {@code to}: the address the test went to; {@code message}: what went wrong (no secrets) or a confirmation. */
    public record TestResult(boolean ok, String to, long millis, String message) {
    }

    /** For everyone: whether email can be sent at all (subscriptions and alert emails need it). */
    public record MailStatus(boolean enabled) {
    }
}
