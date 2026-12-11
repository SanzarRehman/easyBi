package com.easybi.metadataio;

import com.easybi.common.ApiException;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Stable keys of workspaces, datasets, reports and dashboards (added by V14) and of glossary domains and terms:
 * lookups by key, and setting the key an imported object must carry.
 */
@Component
public class ContentKeys {

    /** The tables that carry a {@code key} column, by kind. */
    public enum Kind {
        WORKSPACE("workspace"), DATASET("bi_dataset"), REPORT("bi_report"), DASHBOARD("bi_dashboard"),
        DOMAIN("glossary_domain"), TERM("glossary_term");

        private final String table;

        Kind(String table) {
            this.table = table;
        }
    }

    private static final java.util.regex.Pattern KEY = java.util.regex.Pattern.compile("[a-z][a-z0-9_.-]{0,79}");

    private final JdbcClient jdbc;

    public ContentKeys(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The key, checked: {@code [a-z][a-z0-9_.-]{0,79}}; 400 when it is missing or malformed. */
    public static String check(String key, String what) {
        if (key == null || !KEY.matcher(key).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, what + " needs a key of lower-case letters, digits, '_', "
                    + "'.' and '-' that starts with a letter (at most 80 characters)" + (key == null ? ""
                    : "; '" + (key.length() > 80 ? key.substring(0, 80) + "…" : key) + "' is not one"));
        }
        return key;
    }

    public Optional<Long> id(Kind kind, String key) {
        if (key == null) {
            return Optional.empty();
        }
        String archived = kind == Kind.WORKSPACE ? " and archived_at is null" : "";
        return jdbc.sql("select id from " + kind.table + " where key = ?" + archived).param(key).query(Long.class)
                .optional();
    }

    public long require(Kind kind, String key) {
        return id(kind, key).orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "No "
                + kind.name().toLowerCase() + " with the key '" + key + "'"));
    }

    public String key(Kind kind, long id) {
        return jdbc.sql("select key from " + kind.table + " where id = ?").param(id).query(String.class).single();
    }

    /**
     * Gives a just-created object the key it was imported with (the database derived one from its name). 409 when
     * another object already has that key.
     */
    public void assign(Kind kind, long id, String key) {
        if (key.equals(key(kind, id))) {
            return;
        }
        if (jdbc.sql("select exists (select 1 from " + kind.table + " where key = ? and id <> ?)").params(key, id)
                .query(Boolean.class).single()) {
            throw new ApiException(HttpStatus.CONFLICT, "Another " + kind.name().toLowerCase() + " already has the key '"
                    + key + "'");
        }
        jdbc.sql("update " + kind.table + " set key = ? where id = ?").params(key, id).update();
    }
}
