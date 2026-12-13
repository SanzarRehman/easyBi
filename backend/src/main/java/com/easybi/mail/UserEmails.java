package com.easybi.mail;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Users' email addresses: the one an administrator set ({@code app_user.email}), else the {@code email} claim of
 * their last sign-in through the identity provider. Addresses are only used to send them email; no API lists them.
 */
@Repository
public class UserEmails {

    private static final String ADDRESS = "coalesce(nullif(email, ''), idp_claims ->> 'email')";

    private final JdbcClient jdbc;

    public UserEmails(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<String> of(long userId) {
        return jdbc.sql("select " + ADDRESS + " from app_user where id = ?").param(userId)
                .query((rs, i) -> Optional.ofNullable(rs.getString(1))).optional().flatMap(o -> o)
                .filter(a -> MailSettingsService.ADDRESS.matcher(a).matches());
    }

    /** Whether each of the users has an address (users not found are absent). */
    public Map<Long, Boolean> have(Collection<Long> userIds) {
        Map<Long, Boolean> result = new HashMap<>();
        if (userIds.isEmpty()) {
            return result;
        }
        jdbc.sql("select id, " + ADDRESS + " as address from app_user where id in (:ids)")
                .param("ids", List.copyOf(userIds))
                .query((rs, i) -> {
                    String a = rs.getString("address");
                    result.put(rs.getLong("id"), a != null && MailSettingsService.ADDRESS.matcher(a).matches());
                    return null;
                }).list();
        return result;
    }

    /** Sets (or with null clears) the address an administrator chose; true when the user exists. */
    public boolean set(long userId, String address) {
        return jdbc.sql("update app_user set email = ?, updated_at = now() where id = ?").params(address, userId)
                .update() > 0;
    }
}
