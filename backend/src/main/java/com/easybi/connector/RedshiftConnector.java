package com.easybi.connector;

import com.easybi.catalog.scan.MetadataAdapter;
import com.easybi.catalog.scan.RedshiftMetadataAdapter;
import com.easybi.connector.dialect.RedshiftDialect;
import com.easybi.connector.dialect.SqlDialect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Amazon Redshift (provisioned clusters and Serverless workgroups), through Amazon's Redshift JDBC driver with a
 * database user and password (IAM sign-in is not offered: its AWS SDK dependencies are left out of the image).
 * Redshift has no read-only session setting, so connect with a user that has USAGE on the schemas and SELECT only.
 */
@Component
public class RedshiftConnector implements LiveDatabaseConnector {

    public static final String ID = "REDSHIFT";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Amazon Redshift";
    }

    @Override
    public String description() {
        return "Query a Redshift cluster or Serverless workgroup in place, read-only.";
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
                FieldDescriptor.text("host", "Endpoint", true, null,
                        "e.g. my-cluster.abc123.eu-west-1.redshift.amazonaws.com"),
                FieldDescriptor.number("port", "Port", false, 5439L, 1, 65535, null),
                FieldDescriptor.text("database", "Database", true, "dev", null),
                FieldDescriptor.text("username", "Username", true, null,
                        "A user with USAGE on the schemas and SELECT only."),
                FieldDescriptor.password("password", "Password", false, null),
                FieldDescriptor.select("sslMode", "SSL", "verify-ca", FieldDescriptor.options(
                        "verify-ca", "Verify CA", "verify-full", "Verify CA and host name", "disable", "Off"), null)));
        fields.addAll(LiveDatabaseConnector.commonFields());
        return List.copyOf(fields);
    }

    @Override
    public JdbcSpec jdbcSpec(Map<String, Object> config, Map<String, String> secrets) {
        String url = "jdbc:redshift://" + JdbcSettings.host(config.get("host")) + ":"
                + JdbcSettings.port(config.get("port"), 5439) + "/" + JdbcSettings.database(config.get("database"));
        Map<String, String> properties = new LinkedHashMap<>();
        String ssl = ConnectorFields.string(config, "sslMode") == null ? "verify-ca"
                : ConnectorFields.string(config, "sslMode");
        if ("disable".equals(ssl)) {
            properties.put("ssl", "false");
        } else {
            properties.put("ssl", "true");
            properties.put("sslmode", ssl);
        }
        properties.put("ApplicationName", "easybi");
        properties.put("loginTimeout", String.valueOf(CONNECT_TIMEOUT_SECONDS));
        properties.put("socketTimeout", String.valueOf(statementTimeoutSeconds(config) + 30));
        return new JdbcSpec(url, ConnectorFields.string(config, "username"), secrets.get("password"), properties);
    }

    @Override
    public SqlDialect dialect() {
        return RedshiftDialect.INSTANCE;
    }

    @Override
    public MetadataAdapter metadataAdapter(JdbcClient jdbc) {
        return new RedshiftMetadataAdapter(jdbc);
    }

    @Override
    public String versionQuery() {
        return "select version()";
    }
}
