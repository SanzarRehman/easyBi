package com.easybi;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The managed data store of the tests: the database {@code easybi_data} in the test container. */
public final class DatastoreFixture {

    public static final String DATABASE = "easybi_data";
    /** The store's separate, unprivileged query account, as production uses. LOCAL ONLY: test credentials. */
    public static final String READ_USERNAME = "easybi_reader";
    public static final String READ_PASSWORD = "reader-password-123";

    private final PostgreSQLContainer container;

    DatastoreFixture(PostgreSQLContainer container) {
        this.container = container;
        execute(container.getJdbcUrl(), "create database " + DATABASE);
        execute(container.getJdbcUrl(), "create role " + READ_USERNAME + " login password '" + READ_PASSWORD + "'");
        execute(container.getJdbcUrl(), "grant connect on database " + DATABASE + " to " + READ_USERNAME);
    }

    public String jdbcUrl() {
        return "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/" + DATABASE;
    }

    /** Runs SQL in the data store with full rights (tests only). */
    public void execute(String sql) {
        execute(jdbcUrl(), sql);
    }

    private void execute(String url, String sql) {
        try (Connection c = DriverManager.getConnection(url, container.getUsername(), container.getPassword());
             Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("Data store SQL failed: " + e.getMessage(), e);
        }
    }
}
