package com.easybi.mail;

/**
 * The SMTP settings saved in the app. Every field is an override: null means "use the environment value". Holds the
 * decrypted password in memory only; {@link #toString()} never prints it.
 *
 * @param passwordMode null: the environment password; STORED: {@code password}; NONE: no password at all
 */
public record MailOverride(String host, Integer port, String username, PasswordMode passwordMode, String password,
                           String from, Tls tls) {

    public enum PasswordMode { STORED, NONE }

    public MailOverride {
        if ((passwordMode == PasswordMode.STORED) != (password != null)) {
            throw new IllegalArgumentException("A stored password needs passwordMode STORED and the other way round");
        }
    }

    public static final MailOverride NONE = new MailOverride(null, null, null, null, null, null, null);

    /** The password to use given the environment's: stored, none, or the environment's. */
    public String passwordOver(String environmentPassword) {
        if (passwordMode == null) {
            return environmentPassword;
        }
        return passwordMode == PasswordMode.STORED ? password : null;
    }

    @Override
    public String toString() {
        return "MailOverride[host=" + host + ", port=" + port + ", tls=" + tls + ", passwordMode=" + passwordMode + "]";
    }
}
