package com.easybi.connector;

import java.util.regex.Pattern;

/** Validation of the parts of a JDBC URL taken from settings, so a value can never inject URL parameters. */
public final class JdbcSettings {

    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9._-]{1,253}|\\[[0-9A-Fa-f:.]{2,45}]");
    private static final Pattern DATABASE = Pattern.compile("[A-Za-z0-9_$.-]{1,128}");

    private JdbcSettings() {
    }

    public static String host(Object value) {
        String host = value == null ? "" : String.valueOf(value);
        if (!HOST.matcher(host).matches()) {
            throw ConnectorFields.bad("'Host' must be a host name or IP address");
        }
        return host;
    }

    public static String database(Object value) {
        String database = value == null ? "" : String.valueOf(value);
        if (!DATABASE.matcher(database).matches()) {
            throw ConnectorFields.bad("'Database' may only contain letters, digits, _, $, . and -");
        }
        return database;
    }

    /** A name sent in the URL or as a driver property (service name, SID, warehouse, role, account). */
    public static String name(Object value, String label) {
        String name = value == null ? "" : String.valueOf(value);
        if (!DATABASE.matcher(name).matches()) {
            throw ConnectorFields.bad("'" + label + "' may only contain letters, digits, _, $, . and -");
        }
        return name;
    }

    public static int port(Object value, int fallback) {
        return value instanceof Number n ? n.intValue() : fallback;
    }
}
