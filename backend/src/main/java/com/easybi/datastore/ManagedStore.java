package com.easybi.datastore;

import com.easybi.common.ApiException;
import com.easybi.connector.PostgresConnector;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Connection pools to the managed data store: a small writer pool for loads, and a read-only pool (read-only
 * sessions, statement timeout) that every query of imported data goes through. Both are created on first use.
 */
@Component
public class ManagedStore implements DisposableBean {

    public static final String SCHEMA_PREFIX = "conn_";

    private final DatastoreProperties properties;
    private volatile HikariDataSource writer;
    private volatile HikariDataSource reader;
    private volatile JdbcClient readerClient;
    private volatile Boolean readerPrivileged;

    public ManagedStore(DatastoreProperties properties) {
        if (properties.configured() && !properties.url().startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException("easybi.datastore.url must be a PostgreSQL JDBC URL");
        }
        this.properties = properties;
    }

    public boolean available() {
        return properties.configured();
    }

    public int maxPoolSize() {
        return properties.maxPoolSize();
    }

    /** The schema holding a connection's tables: {@code conn_<key>}, dashes turned into underscores. */
    public static String schemaFor(String connectionKey) {
        return SCHEMA_PREFIX + connectionKey.toLowerCase(Locale.ROOT).replace('-', '_');
    }

    public DataSource writer() {
        requireAvailable();
        HikariDataSource ds = writer;
        if (ds == null) {
            synchronized (this) {
                if (writer == null) {
                    HikariConfig config = base("easybi-datastore-write", properties.username(),
                            properties.password(), 2);
                    config.setAutoCommit(true);
                    writer = new HikariDataSource(config);
                }
                ds = writer;
            }
        }
        return ds;
    }

    public JdbcClient writerJdbc() {
        return JdbcClient.create(writer());
    }

    /** Read-only queries over imported data, with the statement timeout. */
    public JdbcClient reader() {
        requireAvailable();
        JdbcClient client = readerClient;
        if (client == null) {
            synchronized (this) {
                if (readerClient == null) {
                    boolean separate = properties.readUsername() != null && !properties.readUsername().isBlank();
                    HikariConfig config = base("easybi-datastore-read",
                            separate ? properties.readUsername() : properties.username(),
                            separate ? properties.readPassword() : properties.password(), properties.maxPoolSize());
                    config.setReadOnly(true);
                    PostgresConnector.readOnlyProperties(properties.statementTimeoutSeconds())
                            .forEach(config::addDataSourceProperty);
                    reader = new HikariDataSource(config);
                    JdbcTemplate template = new JdbcTemplate(reader);
                    template.setQueryTimeout(properties.statementTimeoutSeconds());
                    readerClient = JdbcClient.create(template);
                }
                client = readerClient;
            }
        }
        return client;
    }

    /** The read-only pool itself, for work that needs a raw connection (a read-only transaction, metadata). */
    public DataSource readerDataSource() {
        reader();
        return reader;
    }

    /** The account queries run as (for grants after a load), or null when it is the writer's own. */
    public String readUsername() {
        return properties.readUsername() == null || properties.readUsername().isBlank() ? null
                : properties.readUsername();
    }

    /**
     * Whether queries of imported data run as an account that can read outside its granted tables: a superuser
     * (the default when no separate read account is configured, since the writer usually owns the cluster) or a
     * member of the roles that read all data or server files, or run programs. Custom SQL is refused on imported
     * data then.
     */
    public boolean readerIsPrivileged() {
        Boolean privileged = readerPrivileged;
        if (privileged == null) {
            privileged = reader().sql("""
                            select r.rolsuper or r.rolbypassrls
                                   or pg_has_role(current_user, 'pg_read_server_files', 'member')
                                   or pg_has_role(current_user, 'pg_execute_server_program', 'member')
                                   or pg_has_role(current_user, 'pg_read_all_data', 'member')
                            from pg_roles r where r.rolname = current_user""")
                    .query(Boolean.class).single();
            readerPrivileged = privileged;
        }
        return privileged;
    }

    /**
     * Grants the separate read account (if any) access to every table already imported, as each load does for its
     * own table, so tables imported before the account was configured become readable to it. Returns the number of
     * schemas.
     */
    public int grantReaderOnImportedSchemas() {
        String readUser = readUsername();
        if (!available() || readUser == null) {
            return 0;
        }
        JdbcClient jdbc = writerJdbc();
        List<String> schemas = jdbc.sql("select nspname from pg_namespace where starts_with(nspname, ?)")
                .param(SCHEMA_PREFIX).query(String.class).list();
        String role = quote(readUser);
        for (String schema : schemas) {
            jdbc.sql("grant usage on schema " + quote(schema) + " to " + role).update();
            jdbc.sql("grant select on all tables in schema " + quote(schema) + " to " + role).update();
        }
        return schemas.size();
    }

    private static String quote(String identifier) {
        return '"' + identifier.replace("\"", "\"\"") + '"';
    }

    private HikariConfig base(String name, String username, String password, int size) {
        HikariConfig config = new HikariConfig();
        config.setPoolName(name);
        config.setJdbcUrl(properties.url());
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(size);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(Duration.ofSeconds(10).toMillis());
        config.setInitializationFailTimeout(-1);
        config.addDataSourceProperty("ApplicationName", "easybi");
        return config;
    }

    private void requireAvailable() {
        if (!available()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Imported data is not available: the managed "
                    + "data store is not configured (easybi.datastore.url)");
        }
    }

    @Override
    public void destroy() {
        if (writer != null) {
            writer.close();
        }
        if (reader != null) {
            reader.close();
        }
    }
}
