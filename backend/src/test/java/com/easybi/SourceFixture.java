package com.easybi;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The test stand-in for the enterprise source database: a separate database in the test container, loaded from
 * {@code fixture/source.sql}. Tests change it through {@link #execute(String)}, with admin rights the
 * application's read-only connection does not have.
 */
public final class SourceFixture {

    public static final String DATABASE = "source_fixture";

    private final PostgreSQLContainer container;

    SourceFixture(PostgreSQLContainer container) {
        this.container = container;
        executeOn(container.getJdbcUrl(), "create database " + DATABASE);
        execute(readResource("/fixture/source.sql"));
    }

    public String jdbcUrl() {
        return "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/" + DATABASE;
    }

    public String username() {
        return container.getUsername();
    }

    public String password() {
        return container.getPassword();
    }

    public void execute(String sql) {
        executeOn(jdbcUrl(), sql);
    }

    private void executeOn(String url, String sql) {
        try (Connection connection = DriverManager.getConnection(url, username(), password());
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("Fixture SQL failed: " + e.getMessage(), e);
        }
    }

    private static String readResource(String path) {
        try (InputStream in = SourceFixture.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing test resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
