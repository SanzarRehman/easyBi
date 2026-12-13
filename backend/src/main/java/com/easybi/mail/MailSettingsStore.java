package com.easybi.mail;

import com.easybi.common.ApiException;
import com.easybi.connection.SecretCipher;
import com.easybi.mail.MailOverride.PasswordMode;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The SMTP settings saved in the app ({@code mail_setting}, one row). The password is encrypted with
 * {@link SecretCipher} and decrypted only into memory. A password that cannot be decrypted (the secret key changed)
 * is treated as not saved: the environment password applies, and a warning is logged.
 */
@Component
public class MailSettingsStore {

    private static final Logger log = LoggerFactory.getLogger(MailSettingsStore.class);
    private static final String AAD = "easybi-mail:smtp";

    /** The saved overrides, and who saved them when. */
    public record Saved(MailOverride settings, String updatedBy, Instant updatedAt) {
    }

    private final JdbcClient jdbc;
    private final SecretCipher cipher;

    public MailSettingsStore(JdbcClient jdbc, SecretCipher cipher) {
        this.jdbc = jdbc;
        this.cipher = cipher;
    }

    public Optional<Saved> load() {
        return jdbc.sql("select * from mail_setting where id = 1").query((rs, n) -> {
            PasswordMode mode = rs.getString("password_mode") == null ? null
                    : PasswordMode.valueOf(rs.getString("password_mode"));
            String password = null;
            if (mode == PasswordMode.STORED) {
                try {
                    password = cipher.decrypt(rs.getString("password_secret"), rs.getString("password_key_id"), AAD);
                } catch (IllegalStateException e) {
                    log.warn("The SMTP password saved in the app cannot be decrypted ({}); the environment password "
                            + "applies until it is saved again", e.getMessage());
                    mode = null;
                }
            }
            int port = rs.getInt("port");
            Integer p = rs.wasNull() ? null : port;
            String tls = rs.getString("tls");
            MailOverride o = new MailOverride(rs.getString("host"), p, rs.getString("username"), mode, password,
                    rs.getString("from_address"), tls == null ? null : Tls.valueOf(tls));
            return new Saved(o, rs.getString("updated_by"), rs.getTimestamp("updated_at").toInstant());
        }).optional();
    }

    /** Inserts or replaces the saved settings. 409 when a password is given but no secret key is configured. */
    public void save(MailOverride o, String actor) {
        String secret = null;
        String keyId = null;
        if (o.passwordMode() == PasswordMode.STORED) {
            if (!cipher.configured()) {
                throw new ApiException(HttpStatus.CONFLICT, "EasyBI cannot store an SMTP password: the server has no "
                        + "secret key. Set EASYBI_SECRET_KEY (base64 of 32 random bytes) and restart, or put the "
                        + "password in the environment (EASYBI_MAIL_PASSWORD) instead.");
            }
            secret = cipher.encrypt(o.password(), AAD);
            keyId = cipher.keyId();
        }
        jdbc.sql("""
                        insert into mail_setting (id, host, port, username, password_mode, password_secret,
                            password_key_id, from_address, tls, updated_by, updated_at)
                        values (1, :host, :port, :username, :mode, :secret, :keyId, :from, :tls, :actor, now())
                        on conflict (id) do update set host = excluded.host, port = excluded.port,
                            username = excluded.username, password_mode = excluded.password_mode,
                            password_secret = excluded.password_secret, password_key_id = excluded.password_key_id,
                            from_address = excluded.from_address, tls = excluded.tls,
                            updated_by = excluded.updated_by, updated_at = now()""")
                .param("host", o.host()).param("port", o.port()).param("username", o.username())
                .param("mode", o.passwordMode() == null ? null : o.passwordMode().name())
                .param("secret", secret).param("keyId", keyId).param("from", o.from())
                .param("tls", o.tls() == null ? null : o.tls().name()).param("actor", actor)
                .update();
    }

    /** Removes the saved settings (back to the environment); true when there were some. */
    public boolean delete() {
        return jdbc.sql("delete from mail_setting").update() > 0;
    }
}
