package com.easybi.connector;

import com.easybi.catalog.scan.MetadataAdapter;
import com.easybi.catalog.scan.PostgresMetadataAdapter;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlDialect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * PostgreSQL (and compatible engines that speak its protocol and catalog). Every session is read-only at the JDBC
 * and the server level and has a server-side statement timeout.
 */
@Component
public class PostgresConnector implements LiveDatabaseConnector {

    public static final String ID = "POSTGRESQL";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "PostgreSQL";
    }

    @Override
    public String description() {
        return "Query a PostgreSQL database in place, read-only.";
    }

    @Override
    public ConnectorCategory category() {
        return ConnectorCategory.DATABASE;
    }

    @Override
    public Set<ConnectorCapability> capabilities() {
        return Set.of(ConnectorCapability.LIVE_QUERY);
    }

    @Override
    public List<FieldDescriptor> fields() {
        List<FieldDescriptor> fields = new ArrayList<>(List.of(
                FieldDescriptor.text("host", "Host", true, null, "Server name or IP address"),
                FieldDescriptor.number("port", "Port", false, 5432L, 1, 65535, null),
                FieldDescriptor.text("database", "Database", true, null, null),
                FieldDescriptor.text("username", "Username", true, null,
                        "Use an account that can only read (SELECT) the schemas you want to report on."),
                FieldDescriptor.password("password", "Password", false, null),
                FieldDescriptor.select("sslMode", "SSL mode", "prefer", FieldDescriptor.options(
                        "disable", "Disable", "allow", "Allow", "prefer", "Prefer", "require", "Require",
                        "verify-ca", "Verify CA", "verify-full", "Verify full"), null)));
        fields.addAll(LiveDatabaseConnector.commonFields());
        return List.copyOf(fields);
    }

    @Override
    public JdbcSpec jdbcSpec(Map<String, Object> config, Map<String, String> secrets) {
        String url = "jdbc:postgresql://" + JdbcSettings.host(config.get("host")) + ":"
                + JdbcSettings.port(config.get("port"), 5432) + "/" + JdbcSettings.database(config.get("database"));
        Map<String, String> properties = readOnlyProperties(statementTimeoutSeconds(config));
        properties.put("sslmode", ConnectorFields.string(config, "sslMode") == null ? "prefer"
                : ConnectorFields.string(config, "sslMode"));
        return new JdbcSpec(url, ConnectorFields.string(config, "username"), secrets.get("password"), properties);
    }

    /** Driver properties that make every session read-only with a statement timeout (also for the bootstrap source). */
    public static Map<String, String> readOnlyProperties(int statementTimeoutSeconds) {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("ApplicationName", "easybi");
        properties.put("readOnly", "true");
        properties.put("readOnlyMode", "always");
        // Bind text parameters untyped so Postgres reads them as the compared column's type (row-policy values
        // against integer or date columns, with index use).
        properties.put("stringtype", "unspecified");
        properties.put("connectTimeout", String.valueOf(CONNECT_TIMEOUT_SECONDS));
        properties.put("loginTimeout", String.valueOf(CONNECT_TIMEOUT_SECONDS));
        // Server-side guarantees that do not depend on the JDBC driver honouring setReadOnly.
        properties.put("options", "-c default_transaction_read_only=on -c statement_timeout="
                + statementTimeoutSeconds + "s");
        return properties;
    }

    @Override
    public SqlDialect dialect() {
        return PostgresDialect.INSTANCE;
    }

    @Override
    public MetadataAdapter metadataAdapter(JdbcClient jdbc) {
        return new PostgresMetadataAdapter(jdbc);
    }

    @Override
    public String versionQuery() {
        return "select version()";
    }
}
