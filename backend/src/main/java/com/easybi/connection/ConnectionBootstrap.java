package com.easybi.connection;

import com.easybi.connection.DataConnection.Origin;
import com.easybi.connection.DataConnection.Status;
import com.easybi.connector.PostgresConnector;
import com.easybi.source.SourceProperties;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Runs once at startup, before anything queries a source:
 * <ol>
 *   <li>Refuses to start when connections hold encrypted secrets and EASYBI_SECRET_KEY is missing or is a
 *       different key, with a message that says what to do.</li>
 *   <li>Registers the source configured by {@code easybi.source.*} as the connection with the same key (origin
 *       PROPERTIES), so every existing canonical id, dataset, policy and report keeps working and nothing is
 *       rescanned. Its display settings follow the properties; its credentials are only ever read from them.</li>
 *   <li>Disables a PROPERTIES connection whose properties were removed.</li>
 * </ol>
 */
@Component
public class ConnectionBootstrap implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(ConnectionBootstrap.class);
    static final String ACTOR = "system";
    static final String NOT_CONFIGURED = "No longer configured on the server (easybi.source.url is empty)";
    private static final Pattern PG_URL = Pattern.compile("jdbc:postgresql://([^/:?]+)(?::(\\d+))?/([^?]*).*");

    private final ConnectionRepository connections;
    private final SecretCipher cipher;
    private final SourceProperties source;
    private final JdbcClient jdbc;

    public ConnectionBootstrap(ConnectionRepository connections, SecretCipher cipher, SourceProperties source,
                               JdbcClient jdbc) {
        this.connections = connections;
        this.cipher = cipher;
        this.source = source;
        this.jdbc = jdbc;
    }

    @Override
    public void afterSingletonsInstantiated() {
        checkSecretKey();
        registerBootstrapSource();
    }

    void checkSecretKey() {
        long withSecrets = jdbc.sql("select count(*) from data_connection where secrets is not null")
                .query(Long.class).single();
        if (withSecrets == 0) {
            return;
        }
        if (!cipher.configured()) {
            throw new IllegalStateException(withSecrets + " data connection(s) have stored passwords or tokens, but "
                    + "EASYBI_SECRET_KEY is not set. Set it to the key they were saved with and restart.");
        }
        long otherKey = jdbc.sql("""
                        select count(*) from data_connection where secrets is not null and secret_key_id <> ?""")
                .param(cipher.keyId()).query(Long.class).single();
        if (otherKey > 0) {
            throw new IllegalStateException(otherKey + " data connection(s) were saved with a different "
                    + "EASYBI_SECRET_KEY (key id differs from " + cipher.keyId() + "). Set the original key.");
        }
    }

    void registerBootstrapSource() {
        if (!source.configured()) {
            for (DataConnection c : connections.list()) {
                if (c.origin() == Origin.PROPERTIES && c.status() != Status.DISABLED) {
                    connections.update(c.id(), c.name(), c.config(), c.secrets(), c.secretKeyId(), Status.DISABLED,
                            ACTOR);
                    connections.recordHealth(c.id(), false, NOT_CONFIGURED);
                    log.warn("Data source '{}' was configured by properties that are now gone; disabled it", c.key());
                }
            }
            return;
        }
        Map<String, Object> config = displayConfig(source);
        Optional<DataConnection> existing = connections.findByKey(source.id());
        if (existing.isEmpty()) {
            String name = connections.nameTaken(defaultName(source.id()), null) ? "Source " + source.id()
                    : defaultName(source.id());
            connections.insert(source.id(), name, PostgresConnector.ID, Origin.PROPERTIES, config, null, null, ACTOR);
            log.info("Registered the configured source database as data connection '{}'", source.id());
            return;
        }
        DataConnection c = existing.get();
        if (c.origin() != Origin.PROPERTIES) {
            log.warn("easybi.source.id '{}' is the key of a connection created through the API; the easybi.source "
                    + "properties are ignored", source.id());
            return;
        }
        boolean reenable = c.status() == Status.DISABLED && NOT_CONFIGURED.equals(c.lastError());
        if (!c.config().equals(config) || reenable) {
            connections.update(c.id(), c.name(), config, null, null, reenable ? Status.ACTIVE : c.status(), ACTOR);
        }
    }

    static String defaultName(String key) {
        return "primary".equals(key) ? "Main database" : "Main database (" + key + ")";
    }

    /** What administrators see of the bootstrap source: host, port, database and schema filters, never the URL. */
    static Map<String, Object> displayConfig(SourceProperties p) {
        Map<String, Object> config = new LinkedHashMap<>();
        Matcher m = PG_URL.matcher(p.url());
        if (m.matches()) {
            config.put("host", m.group(1));
            config.put("port", m.group(2) == null ? 5432L : Long.parseLong(m.group(2)));
            config.put("database", m.group(3));
        }
        if (!p.includeSchemas().isEmpty()) {
            config.put("includeSchemas", p.includeSchemas());
        }
        if (!p.excludeSchemas().isEmpty()) {
            config.put("excludeSchemas", p.excludeSchemas());
        }
        config.put("maxConnections", (long) p.maxPoolSize());
        config.put("statementTimeoutSeconds", (long) p.statementTimeoutSeconds());
        return config;
    }
}
