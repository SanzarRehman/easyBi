package com.easybi.connector;

import com.easybi.catalog.scan.MetadataAdapter;
import com.easybi.catalog.scan.SqlServerMetadataAdapter;
import com.easybi.connector.dialect.SqlDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Microsoft SQL Server 2016+ and Azure SQL Database. SQL Server has no read-only session setting, so connect with a
 * login that only has {@code db_datareader} (EasyBi itself only sends SELECT statements). Connections ask for
 * read-only routing ({@code ApplicationIntent=ReadOnly}), which availability groups send to a readable secondary.
 */
@Component
public class SqlServerConnector implements LiveDatabaseConnector {

    public static final String ID = "SQLSERVER";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Microsoft SQL Server";
    }

    @Override
    public String description() {
        return "Query a SQL Server or Azure SQL database in place, read-only.";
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
                FieldDescriptor.number("port", "Port", false, 1433L, 1, 65535, null),
                FieldDescriptor.text("database", "Database", true, null, null),
                FieldDescriptor.text("username", "Username", true, null,
                        "SQL login with db_datareader only. SQL Server cannot make a session read-only."),
                FieldDescriptor.password("password", "Password", false, null),
                FieldDescriptor.select("encrypt", "Encrypt", "true", FieldDescriptor.options(
                        "true", "Yes", "false", "No", "strict", "Strict (TDS 8)"), null),
                FieldDescriptor.bool("trustServerCertificate", "Trust server certificate", false,
                        "Accept a self-signed server certificate. Only on trusted networks.").inAdvanced()));
        fields.addAll(LiveDatabaseConnector.commonFields());
        return List.copyOf(fields);
    }

    @Override
    public JdbcSpec jdbcSpec(Map<String, Object> config, Map<String, String> secrets) {
        String url = "jdbc:sqlserver://" + JdbcSettings.host(config.get("host")) + ":"
                + JdbcSettings.port(config.get("port"), 1433);
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("databaseName", JdbcSettings.database(config.get("database")));
        properties.put("encrypt", ConnectorFields.string(config, "encrypt") == null ? "true"
                : ConnectorFields.string(config, "encrypt"));
        properties.put("trustServerCertificate",
                String.valueOf(ConnectorFields.bool(config, "trustServerCertificate", false)));
        properties.put("applicationName", "easybi");
        properties.put("applicationIntent", "ReadOnly");
        properties.put("loginTimeout", String.valueOf(CONNECT_TIMEOUT_SECONDS));
        properties.put("queryTimeout", String.valueOf(statementTimeoutSeconds(config)));
        return new JdbcSpec(url, ConnectorFields.string(config, "username"), secrets.get("password"), properties);
    }

    @Override
    public SqlDialect dialect() {
        return SqlServerDialect.INSTANCE;
    }

    @Override
    public MetadataAdapter metadataAdapter(JdbcClient jdbc) {
        return new SqlServerMetadataAdapter(jdbc);
    }

    @Override
    public String versionQuery() {
        return "select @@version";
    }
}
