package com.easybi.mail;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * SMTP defaults from the environment ({@code easybi.mail.*}, EASYBI_MAIL_*). A platform administrator can override
 * each of them in the app (Admin, Email settings). Email is off while no host is set. The password is never logged
 * or returned.
 *
 * @param port blank: 465 with SSL, else 587
 * @param tls  NONE, STARTTLS (default) or SSL
 * @param from the sender address; blank: the username when it is an address, else noreply@easybi.local
 */
@ConfigurationProperties("easybi.mail")
public record MailProperties(String host, String port, String username, String password, String from, String tls) {

    public MailProperties {
        host = blankToNull(host);
        port = blankToNull(port);
        username = blankToNull(username);
        password = blankToNull(password);
        from = blankToNull(from);
        tls = blankToNull(tls);
    }

    public static MailProperties unset() {
        return new MailProperties(null, null, null, null, null, null);
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public String toString() {
        return "MailProperties[host=" + host + ", port=" + port + ", tls=" + tls + "]";
    }
}
