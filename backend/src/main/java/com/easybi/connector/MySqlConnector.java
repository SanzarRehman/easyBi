package com.easybi.connector;

import com.easybi.catalog.scan.MetadataAdapter;
import com.easybi.catalog.scan.MySqlMetadataAdapter;
import com.easybi.catalog.scan.SchemaFilter;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.SqlDialect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * MySQL 8+ and MariaDB 10.6+, both through MySQL Connector/J. Sessions are read-only (the pool marks every
 * connection read-only, which Connector/J sends to the server as {@code SET SESSION TRANSACTION READ ONLY}) and have
 * a server-side execution limit ({@code max_execution_time} on MySQL, {@code max_statement_time} on MariaDB).
 */
@Component
public class MySqlConnector implements LiveDatabaseConnector {

    public static final String ID = "MYSQL";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "MySQL / MariaDB";
    }

    @Override
    public String description() {
        return "Query a MySQL or MariaDB database in place, read-only.";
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
                FieldDescriptor.select("serverFlavor", "Server", "MYSQL",
                        FieldDescriptor.options("MYSQL", "MySQL", "MARIADB", "MariaDB"), null),
                FieldDescriptor.text("host", "Host", true, null, "Server name or IP address"),
                FieldDescriptor.number("port", "Port", false, 3306L, 1, 65535, null),
                FieldDescriptor.text("database", "Database", false, null,
                        "Default database. Unless schemas are listed below, only this database is scanned."),
                FieldDescriptor.text("username", "Username", true, null,
                        "Use an account with SELECT privileges only."),
                FieldDescriptor.password("password", "Password", false, null),
                FieldDescriptor.select("sslMode", "SSL mode", "PREFERRED", FieldDescriptor.options(
                        "DISABLED", "Disabled", "PREFERRED", "Preferred", "REQUIRED", "Required",
                        "VERIFY_CA", "Verify CA", "VERIFY_IDENTITY", "Verify identity"), null),
                FieldDescriptor.bool("allowPublicKeyRetrieval", "Allow public key retrieval", false,
                        "Needed for MySQL 8 password logins when SSL is disabled. Only on trusted networks.")
                        .inAdvanced()));
        fields.addAll(LiveDatabaseConnector.commonFields());
        return List.copyOf(fields);
    }

    @Override
    public JdbcSpec jdbcSpec(Map<String, Object> config, Map<String, String> secrets) {
        String database = config.get("database") == null ? "" : JdbcSettings.database(config.get("database"));
        String url = "jdbc:mysql://" + JdbcSettings.host(config.get("host")) + ":"
                + JdbcSettings.port(config.get("port"), 3306) + "/" + database;
        int timeout = statementTimeoutSeconds(config);
        boolean mariaDb = "MARIADB".equals(ConnectorFields.string(config, "serverFlavor"));
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("connectTimeout", String.valueOf(CONNECT_TIMEOUT_SECONDS * 1000));
        properties.put("sslMode", ConnectorFields.string(config, "sslMode") == null ? "PREFERRED"
                : ConnectorFields.string(config, "sslMode"));
        properties.put("allowPublicKeyRetrieval",
                String.valueOf(ConnectorFields.bool(config, "allowPublicKeyRetrieval", false)));
        properties.put("zeroDateTimeBehavior", "CONVERT_TO_NULL");
        properties.put("connectionAttributes", "program_name:easybi");
        properties.put("sessionVariables", mariaDb ? "max_statement_time=" + timeout
                : "max_execution_time=" + timeout * 1000L);
        // No LOAD DATA LOCAL, no multi-statements: EasyBi only ever sends single SELECTs.
        properties.put("allowLoadLocalInfile", "false");
        properties.put("allowMultiQueries", "false");
        return new JdbcSpec(url, ConnectorFields.string(config, "username"), secrets.get("password"), properties);
    }

    @Override
    public SchemaFilter schemaFilter(Map<String, Object> config) {
        List<String> include = ConnectorFields.stringList(config, "includeSchemas");
        String database = ConnectorFields.string(config, "database");
        if (include.isEmpty() && database != null) {
            return SchemaFilter.exactly(database);
        }
        return LiveDatabaseConnector.super.schemaFilter(config);
    }

    @Override
    public SqlDialect dialect() {
        return MySqlDialect.INSTANCE;
    }

    @Override
    public MetadataAdapter metadataAdapter(JdbcClient jdbc) {
        return new MySqlMetadataAdapter(jdbc);
    }

    @Override
    public String versionQuery() {
        return "select version()";
    }
}
