package com.easybi.connection;

import com.easybi.catalog.scan.PostgresMetadataAdapter;
import com.easybi.catalog.scan.SchemaFilter;
import com.easybi.common.ApiException;
import com.easybi.connection.DataConnection.Origin;
import com.easybi.connection.DataConnection.Status;
import com.easybi.connector.ConnectorRegistry;
import com.easybi.connector.ConnectorType;
import com.easybi.connector.ImportConnector;
import com.easybi.connector.JdbcSpec;
import com.easybi.connector.LiveDatabaseConnector;
import com.easybi.connector.PostgresConnector;
import com.easybi.connector.TestResult;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.dataset.DatasetModel.Dataset;
import com.easybi.datastore.ManagedStore;
import com.easybi.source.SourceProperties;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Routes every data query to its connection: a lazily created, read-only Hikari pool per live database, or the
 * managed data store's read pool for imported connections.
 *
 * <p>Pools are never exposed as {@code DataSource} beans, so nothing can mistake one for the platform database. A
 * pool is rebuilt when its connection row changes (checked on every lookup, so an edit or a disable on another
 * instance takes effect too) and closed when the connection is updated, disabled or deleted.
 */
@Component
public class SourceRegistry implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(SourceRegistry.class);

    private record Pool(OffsetDateTime stamp, HikariDataSource dataSource, SourceHandle handle) {
    }

    private final ConnectionRepository connections;
    private final ConnectorRegistry types;
    private final ConnectionSecrets secrets;
    private final ManagedStore store;
    private final SourceProperties bootstrap;
    private final JdbcClient platform;
    private final Map<Long, Pool> pools = new ConcurrentHashMap<>();

    public SourceRegistry(ConnectionRepository connections, ConnectorRegistry types, ConnectionSecrets secrets,
                          ManagedStore store, SourceProperties bootstrap, JdbcClient platform) {
        this.connections = connections;
        this.types = types;
        this.secrets = secrets;
        this.store = store;
        this.bootstrap = bootstrap;
        this.platform = platform;
    }

    /** Key of the property-configured source, when one is configured. */
    public Optional<String> bootstrapKey() {
        return bootstrap.configured() ? Optional.of(bootstrap.id()) : Optional.empty();
    }

    public SourceProperties bootstrapProperties() {
        return bootstrap;
    }

    /** The handle of the connection with this key; 409 when it is gone or disabled. */
    public SourceHandle forKey(String key) {
        DataConnection connection = connections.findByKey(key).orElseThrow(() -> new ApiException(
                HttpStatus.CONFLICT, "The data source '" + key + "' no longer exists. Update the dataset."));
        return forConnection(connection);
    }

    public SourceHandle forConnection(DataConnection connection) {
        if (connection.status() == Status.DISABLED) {
            throw new ApiException(HttpStatus.CONFLICT, "The data source '" + connection.name()
                    + "' is disabled. An administrator can enable it again.");
        }
        ConnectorType type = types.require(connection.type());
        if (type instanceof ImportConnector) {
            String schema = ManagedStore.schemaFor(connection.key());
            return new SourceHandle(connection.id(), connection.key(), type.id(), PostgresDialect.INSTANCE,
                    store.reader(), store.maxPoolSize(), new PostgresMetadataAdapter(store.reader()),
                    SchemaFilter.exactly(schema));
        }
        LiveDatabaseConnector live = (LiveDatabaseConnector) type;
        Pool pool = pools.compute(connection.id(), (id, current) -> {
            if (current != null && current.stamp().equals(connection.updatedAt())) {
                return current;
            }
            if (current != null) {
                current.dataSource().close();
            }
            return open(connection, live);
        });
        return pool.handle();
    }

    /** Work on one JDBC connection of a source, inside a read-only transaction. */
    @FunctionalInterface
    public interface ReadOnlyWork<T> {
        T run(Connection connection, SqlDialect dialect) throws SQLException;
    }

    /**
     * Runs {@code work} on one pooled connection of the source inside an explicit read-only transaction (on
     * PostgreSQL and MySQL; SQL Server has none, so it relies on its read-only login) that is always rolled back,
     * whatever the work did. The pool's own guarantees (read-only sessions, statement timeout) apply as well.
     */
    public <T> T inReadOnlyTransaction(DataConnection connection, ReadOnlyWork<T> work) throws SQLException {
        SourceHandle handle = forConnection(connection);
        DataSource dataSource = types.require(connection.type()) instanceof ImportConnector
                ? store.readerDataSource() : pools.get(connection.id()).dataSource();
        try (Connection c = dataSource.getConnection()) {
            boolean autoCommit = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                if (!(handle.dialect() instanceof SqlServerDialect)) {
                    try (Statement s = c.createStatement()) {
                        s.execute("set transaction read only");
                    }
                }
                return work.run(c, handle.dialect());
            } finally {
                try {
                    c.rollback();
                } finally {
                    c.setAutoCommit(autoCommit);
                }
            }
        }
    }

    /**
     * Custom SQL runs as written, so on imported data it must not run as an account that can read beyond the
     * imported tables (password hashes, other databases' catalogs, server files): refused (409) while the managed
     * store's read account is privileged. Live connections use their own read-only accounts.
     */
    public void requireCustomSqlAllowed(DataConnection connection) {
        if (types.require(connection.type()) instanceof ImportConnector && store.readerIsPrivileged()) {
            throw new ApiException(HttpStatus.CONFLICT, "Custom SQL on imported data is turned off: the data "
                    + "store's query account has superuser rights. An administrator must set "
                    + "easybi.datastore.read-username to a separate account without them.");
        }
    }

    /** {@link #requireCustomSqlAllowed(DataConnection)} for the connection with this key, if it still exists. */
    public void requireCustomSqlAllowed(String connectionKey) {
        connections.findByKey(connectionKey).ifPresent(this::requireCustomSqlAllowed);
    }

    /** Whether the connection is a live database (as opposed to imported data). */
    public boolean isLive(DataConnection connection) {
        return types.find(connection.type()).map(t -> t instanceof LiveDatabaseConnector).orElse(false);
    }

    /** The handle of the connection a catalog table belongs to. */
    public SourceHandle forTable(long tableId) {
        return forKey(keyOfTable(tableId));
    }

    /** The handle of the connection a dataset's tables belong to (all of them share one). */
    public SourceHandle forDataset(Dataset dataset) {
        return forTable(dataset.base().tableId());
    }

    public String keyOfTable(long tableId) {
        return platform.sql("""
                        select s.source_id from bi_table t join bi_schema s on s.id = t.schema_id where t.id = ?""")
                .param(tableId).query(String.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Table not found"));
    }

    /** Key of the connection a dataset reads from (its base table's). */
    public String keyOfDataset(long datasetId) {
        return platform.sql("""
                        select s.source_id from bi_dataset d join bi_table t on t.id = d.base_table_id
                        join bi_schema s on s.id = t.schema_id where d.id = ?""")
                .param(datasetId).query(String.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Dataset not found"));
    }

    /** Closes the connection's pool, if open (after an update, disable or delete). */
    public void evict(long connectionId) {
        Pool pool = pools.remove(connectionId);
        if (pool != null) {
            pool.dataSource().close();
        }
    }

    private Pool open(DataConnection connection, LiveDatabaseConnector type) {
        JdbcSpec spec;
        int maxPool;
        int timeout;
        SchemaFilter filter;
        if (connection.origin() == Origin.PROPERTIES) {
            if (!bootstrap.configured() || !bootstrap.id().equals(connection.key())) {
                throw new ApiException(HttpStatus.CONFLICT, "The data source '" + connection.name()
                        + "' is no longer configured on the server (easybi.source.url)");
            }
            timeout = bootstrap.statementTimeoutSeconds();
            spec = new JdbcSpec(bootstrap.url(), bootstrap.username(), bootstrap.password(),
                    PostgresConnector.readOnlyProperties(timeout));
            maxPool = bootstrap.maxPoolSize();
            filter = new SchemaFilter(bootstrap.includeSchemas(), bootstrap.excludeSchemas());
        } else {
            spec = type.jdbcSpec(connection.config(), secrets.open(connection));
            maxPool = type.maxConnections(connection.config());
            timeout = type.statementTimeoutSeconds(connection.config());
            filter = type.schemaFilter(connection.config());
        }
        HikariDataSource dataSource = new HikariDataSource(hikari(connection.key(), spec, maxPool));
        JdbcTemplate template = new JdbcTemplate(dataSource);
        template.setQueryTimeout(timeout);
        JdbcClient jdbc = JdbcClient.create(template);
        log.info("Opened pool for data source '{}' ({}), {} connections", connection.key(), type.id(), maxPool);
        return new Pool(connection.updatedAt(), dataSource, new SourceHandle(connection.id(), connection.key(),
                type.id(), type.dialect(), jdbc, maxPool, type.metadataAdapter(jdbc), filter));
    }

    static HikariConfig hikari(String key, JdbcSpec spec, int maxPool) {
        HikariConfig config = new HikariConfig();
        config.setPoolName("easybi-source-" + key);
        config.setJdbcUrl(spec.url());
        config.setUsername(spec.username());
        config.setPassword(spec.password());
        config.setMaximumPoolSize(maxPool);
        config.setMinimumIdle(0);
        config.setReadOnly(true);
        config.setAutoCommit(true);
        config.setConnectionTimeout(Duration.ofSeconds(10).toMillis());
        // Fail lazily: the platform must start (and show the problem) even when a source is down.
        config.setInitializationFailTimeout(-1);
        spec.properties().forEach(config::addDataSourceProperty);
        return config;
    }

    /** Health of a stored connection (never throws). */
    public TestResult test(DataConnection connection) {
        ConnectorType type = types.require(connection.type());
        if (type instanceof ImportConnector) {
            return testStore();
        }
        if (connection.origin() == Origin.PROPERTIES) {
            if (!bootstrap.configured()) {
                return new TestResult(false, 0, null, "No longer configured on the server (easybi.source.url)");
            }
            return testJdbc(new JdbcSpec(bootstrap.url(), bootstrap.username(), bootstrap.password(),
                    PostgresConnector.readOnlyProperties(bootstrap.statementTimeoutSeconds())), "select version()");
        }
        LiveDatabaseConnector live = (LiveDatabaseConnector) type;
        try {
            return testJdbc(live.jdbcSpec(connection.config(), secrets.open(connection)), live.versionQuery());
        } catch (RuntimeException e) {
            return new TestResult(false, 0, null, safeMessage(e, Map.of()));
        }
    }

    /** Opens one connection with unsaved settings and reads the server version (never throws). */
    public TestResult testJdbc(JdbcSpec spec, String versionQuery) {
        Instant start = Instant.now();
        try {
            Driver driver = DriverManager.getDriver(spec.url());
            Properties properties = new Properties();
            properties.putAll(spec.properties());
            if (spec.username() != null) {
                properties.setProperty("user", spec.username());
            }
            if (spec.password() != null) {
                properties.setProperty("password", spec.password());
            }
            try (Connection connection = driver.connect(spec.url(), properties)) {
                if (connection == null) {
                    return new TestResult(false, millis(start), null, "No driver accepts this connection");
                }
                connection.setReadOnly(true);
                try (Statement statement = connection.createStatement()) {
                    statement.setQueryTimeout(LiveDatabaseConnector.CONNECT_TIMEOUT_SECONDS);
                    try (ResultSet rs = statement.executeQuery(versionQuery)) {
                        String version = rs.next() ? rs.getString(1) : null;
                        return new TestResult(true, millis(start), firstLine(version), "Connected");
                    }
                }
            }
        } catch (SQLException | RuntimeException e) {
            return new TestResult(false, millis(start), null,
                    safeMessage(e, spec.password() == null ? Map.of() : Map.of("password", spec.password())));
        }
    }

    public TestResult testStore() {
        Instant start = Instant.now();
        try {
            String version = store.reader().sql("select version()").query(String.class).single();
            return new TestResult(true, millis(start), firstLine(version), "The managed data store is reachable");
        } catch (RuntimeException e) {
            return new TestResult(false, millis(start), null, e instanceof ApiException api ? api.getMessage()
                    : "The managed data store is not reachable");
        }
    }

    /** The innermost error message, without secret values, one line, at most 500 characters. */
    public static String safeMessage(Throwable e, Map<String, String> secretValues) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
        for (String secret : secretValues.values()) {
            if (secret != null && secret.length() >= 3) {
                message = message.replace(secret, "****");
            }
        }
        message = message.replaceAll("(?i)(password|pwd)=[^;&\\s]*", "$1=****").replaceAll("[\\r\\n]+", " ");
        return message.length() <= 500 ? message : message.substring(0, 500) + "…";
    }

    private static String firstLine(String version) {
        if (version == null) {
            return null;
        }
        String line = version.strip().split("\\R", 2)[0];
        return line.length() <= 200 ? line : line.substring(0, 200);
    }

    private static long millis(Instant start) {
        return Duration.between(start, Instant.now()).toMillis();
    }

    @Override
    public void destroy() {
        pools.values().forEach(p -> p.dataSource().close());
        pools.clear();
    }
}
