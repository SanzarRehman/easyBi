package com.easybi.mail;

/**
 * The SMTP settings in effect (saved in the app over the environment). Email is on when {@code host} is set.
 * {@link #toString()} never prints the password.
 */
public record MailConfig(String host, int port, String username, String password, String from, Tls tls) {

    public boolean enabled() {
        return host != null;
    }

    /** Where the password goes: host and port. */
    String destination() {
        return (host == null ? "" : host.toLowerCase(java.util.Locale.ROOT)) + ":" + port;
    }

    static MailConfig of(MailProperties env, MailOverride saved) {
        MailOverride o = saved == null ? MailOverride.NONE : saved;
        String host = o.host() != null ? o.host() : env.host();
        Tls tls = o.tls() != null ? o.tls() : parseTls(env.tls());
        Integer port = o.port() != null ? o.port() : parsePort(env.port());
        int p = port != null ? port : tls == Tls.SSL ? 465 : 587;
        String username = o.username() != null ? o.username() : env.username();
        String password = o.passwordOver(env.password());
        String from = o.from() != null ? o.from() : env.from();
        if (from == null) {
            from = username != null && username.contains("@") ? username : "noreply@easybi.local";
        }
        return new MailConfig(host, p, username, password, from, tls);
    }

    static Tls parseTls(String value) {
        if (value == null) {
            return Tls.STARTTLS;
        }
        try {
            return Tls.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Tls.STARTTLS;
        }
    }

    static Integer parsePort(String value) {
        if (value == null) {
            return null;
        }
        try {
            int port = Integer.parseInt(value.trim());
            return port >= 1 && port <= 65535 ? port : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return "MailConfig[host=" + host + ", port=" + port + ", tls=" + tls + ", from=" + from + "]";
    }
}
