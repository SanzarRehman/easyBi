package com.easybi.connector;

import java.util.Map;

/**
 * How to open JDBC connections to a live source. {@code properties} are passed to the driver (never logged);
 * {@code password} is the decrypted secret, kept only in memory.
 */
public record JdbcSpec(String url, String username, String password, Map<String, String> properties) {

    public JdbcSpec {
        properties = Map.copyOf(properties);
    }

    @Override
    public String toString() {
        return "JdbcSpec[url=" + url + "]";
    }
}
