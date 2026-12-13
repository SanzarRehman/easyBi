package com.easybi.mail;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import com.easybi.connection.SecretCipher;
import com.easybi.identity.AppUser;
import com.easybi.mail.MailOverride.PasswordMode;
import com.easybi.mail.MailSettingsApi.Effective;
import com.easybi.mail.MailSettingsApi.Field;
import com.easybi.mail.MailSettingsApi.PasswordView;
import com.easybi.mail.MailSettingsApi.SettingsView;
import com.easybi.mail.MailSettingsApi.UpdateRequest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The SMTP settings: the environment's ({@code easybi.mail.*}) with a platform administrator's overrides saved in
 * the app. Saves are checked, stored and apply to the next email (each send reads them). Every change is audited
 * with the fields changed, never the password. A password not typed in a save only goes to the host and port it
 * already went to (or, for the environment's password, the environment's own), so an administrator cannot send a
 * password they cannot read to a server of their choosing.
 */
@Service
public class MailSettingsService {

    static final Pattern HOST = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9.-]{0,253}[A-Za-z0-9])?|\\[[0-9A-Fa-f:.]+]");
    static final Pattern ADDRESS = Pattern.compile("[^@\\s<>\",;]{1,64}@[^@\\s<>\",;]{1,255}");

    private final MailSettingsStore store;
    private final MailProperties environment;
    private final SecretCipher cipher;
    private final AuditService audit;

    public MailSettingsService(MailSettingsStore store, MailProperties environment, SecretCipher cipher,
                               AuditService audit) {
        this.store = store;
        this.environment = environment == null ? MailProperties.unset() : environment;
        this.cipher = cipher;
        this.audit = audit;
    }

    /** The settings in effect now. */
    public MailConfig current() {
        return MailConfig.of(environment, store.load().map(MailSettingsStore.Saved::settings).orElse(null));
    }

    public boolean enabled() {
        return current().enabled();
    }

    public SettingsView view() {
        Optional<MailSettingsStore.Saved> saved = store.load();
        MailOverride o = saved.map(MailSettingsStore.Saved::settings).orElse(MailOverride.NONE);
        MailProperties e = environment;
        Map<String, Field> fields = new LinkedHashMap<>();
        put(fields, "host", o.host(), e.host());
        put(fields, "port", o.port(), MailConfig.parsePort(e.port()));
        put(fields, "username", o.username(), e.username());
        put(fields, "from", o.from(), e.from());
        put(fields, "tls", o.tls() == null ? null : o.tls().name(), MailConfig.parseTls(e.tls()).name());
        String password = o.passwordOver(e.password());
        String source = o.passwordMode() == null ? "ENVIRONMENT" : o.passwordMode() == PasswordMode.STORED ? "UI"
                : "NONE";
        MailConfig c = MailConfig.of(e, o);
        return new SettingsView(fields, new PasswordView(password != null, source, e.password() != null),
                new Effective(c.enabled(), c.host(), c.port(), c.username(), c.from(), c.tls().name()),
                saved.isPresent(), saved.map(MailSettingsStore.Saved::updatedBy).orElse(null),
                saved.map(MailSettingsStore.Saved::updatedAt).orElse(null),
                Arrays.stream(Tls.values()).map(Enum::name).toList(), cipher.configured());
    }

    public synchronized SettingsView update(AppUser user, UpdateRequest body) {
        if (body == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "The settings are missing");
        }
        MailOverride before = store.load().map(MailSettingsStore.Saved::settings).orElse(MailOverride.NONE);
        MailOverride after = validate(body, before);
        String typed = blank(body.password());
        MailConfig was = MailConfig.of(environment, before);
        MailConfig next = MailConfig.of(environment, after);
        requirePasswordStaysWithItsHost(was, next, typed);
        store.save(after, user.username());
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("changes", changes(before, after, typed != null));
        details.put("enabled", next.enabled());
        audit.record(user.username(), "MAIL_SETTINGS_UPDATE", "MAIL_SETTINGS", "smtp", details);
        return view();
    }

    /** Forgets what was saved in the app: the environment applies again. */
    public synchronized SettingsView reset(AppUser user) {
        MailOverride before = store.load().map(MailSettingsStore.Saved::settings).orElse(MailOverride.NONE);
        store.delete();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("changes", changes(before, MailOverride.NONE, false));
        details.put("enabled", MailConfig.of(environment, null).enabled());
        audit.record(user.username(), "MAIL_SETTINGS_RESET", "MAIL_SETTINGS", "smtp", details);
        return view();
    }

    void requirePasswordStaysWithItsHost(MailConfig before, MailConfig after, String typed) {
        String password = after.password();
        if (password == null || password.equals(typed)) {
            return;
        }
        boolean sameAsBefore = password.equals(before.password()) && after.destination().equals(before.destination());
        MailConfig env = MailConfig.of(environment, null);
        boolean environments = password.equals(env.password()) && after.destination().equals(env.destination());
        if (!sameAsBefore && !environments) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Enter the SMTP password again: the host or port changed, "
                    + "and a saved password is only sent to the server it was entered for");
        }
    }

    static MailOverride validate(UpdateRequest r, MailOverride before) {
        List<String> problems = new ArrayList<>();
        String host = blank(r.host());
        if (host != null && (host.length() > 255 || !HOST.matcher(host).matches())) {
            problems.add("host must be a host name or IP address, without scheme or port");
        }
        Integer port = r.port();
        if (port != null && (port < 1 || port > 65535)) {
            problems.add("port must be between 1 and 65535");
        }
        String username = blank(r.username());
        if (username != null && username.length() > 320) {
            problems.add("username is too long");
        }
        String from = blank(r.from());
        if (from != null && (from.length() > 320 || !ADDRESS.matcher(from).matches())) {
            problems.add("from must be one email address, such as reports@example.com");
        }
        Tls tls = null;
        String t = blank(r.tls());
        if (t != null) {
            try {
                tls = Tls.valueOf(t.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                problems.add("tls must be NONE, STARTTLS or SSL");
            }
        }
        String password = r.password() == null || r.password().isEmpty() ? null : r.password();
        if (password != null && (password.length() > 500 || password.isBlank())) {
            problems.add("password must be 1 to 500 characters");
        }
        String action = blank(r.passwordAction());
        if (action != null && !action.equalsIgnoreCase("CLEAR") && !action.equalsIgnoreCase("ENVIRONMENT")) {
            problems.add("passwordAction must be CLEAR or ENVIRONMENT");
        }
        if (!problems.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, String.join("; ", problems));
        }
        PasswordMode mode;
        String stored;
        if (password != null) {
            mode = PasswordMode.STORED;
            stored = password;
        } else if ("CLEAR".equalsIgnoreCase(action)) {
            mode = PasswordMode.NONE;
            stored = null;
        } else if ("ENVIRONMENT".equalsIgnoreCase(action)) {
            mode = null;
            stored = null;
        } else {
            mode = before.passwordMode();
            stored = before.password();
        }
        return new MailOverride(host, port, username, mode, stored, from, tls);
    }

    /** The names of the fields that changed; the password only as "password" (set, cleared or environment). */
    static List<String> changes(MailOverride before, MailOverride after, boolean typed) {
        List<String> changed = new ArrayList<>();
        if (!Objects.equals(before.host(), after.host())) {
            changed.add("host");
        }
        if (!Objects.equals(before.port(), after.port())) {
            changed.add("port");
        }
        if (!Objects.equals(before.username(), after.username())) {
            changed.add("username");
        }
        if (!Objects.equals(before.from(), after.from())) {
            changed.add("from");
        }
        if (!Objects.equals(before.tls(), after.tls())) {
            changed.add("tls");
        }
        if (typed || before.passwordMode() != after.passwordMode()) {
            changed.add("password");
        }
        return changed;
    }

    private static void put(Map<String, Field> fields, String name, Object value, Object environment) {
        fields.put(name, new Field(value, environment, value != null ? "UI" : "ENVIRONMENT"));
    }

    static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
