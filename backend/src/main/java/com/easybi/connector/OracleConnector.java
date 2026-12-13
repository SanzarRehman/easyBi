package com.easybi.connector;

import com.easybi.catalog.scan.MetadataAdapter;
import com.easybi.catalog.scan.OracleMetadataAdapter;
import com.easybi.connector.dialect.OracleDialect;
import com.easybi.connector.dialect.SqlDialect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Oracle Database 12.2 and later (19c, 21c, 23ai, Autonomous Database over TCPS), through the thin driver. Connect by
 * service name ({@code host:port/service}) or SID ({@code host:port:SID}). Oracle has no read-only session setting
 * a driver can force, so connect with an account that has CREATE SESSION and SELECT only; EasyBI sends SELECT
 * statements only and runs its explicit reads in {@code SET TRANSACTION READ ONLY}.
 */
@Component
public class OracleConnector implements LiveDatabaseConnector {

    public static final String ID = "ORACLE";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Oracle Database";
    }

    @Override
    public String description() {
        return "Query an Oracle database (12.2 or later) in place, read-only.";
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
                FieldDescriptor.number("port", "Port", false, 1521L, 1, 65535, null),
                FieldDescriptor.select("connectBy", "Connect by", "SERVICE_NAME", FieldDescriptor.options(
                        "SERVICE_NAME", "Service name", "SID", "SID"), null),
                FieldDescriptor.text("serviceName", "Service name", true, null, "e.g. ORCLPDB1 or FREEPDB1")
                        .when("connectBy", "SERVICE_NAME"),
                FieldDescriptor.text("sid", "SID", true, null, null).when("connectBy", "SID"),
                FieldDescriptor.text("username", "Username", true, null,
                        "An account with CREATE SESSION and SELECT only. Oracle cannot make a session read-only."),
                FieldDescriptor.password("password", "Password", false, null),
                FieldDescriptor.select("protocol", "Network", "TCP", FieldDescriptor.options(
                        "TCP", "TCP", "TCPS", "TCPS (TLS)"), "TCPS needs a server certificate the JVM trusts.")
                        .inAdvanced()));
        fields.addAll(LiveDatabaseConnector.commonFields());
        return List.copyOf(fields);
    }

    @Override
    public JdbcSpec jdbcSpec(Map<String, Object> config, Map<String, String> secrets) {
        String host = JdbcSettings.host(config.get("host"));
        int port = JdbcSettings.port(config.get("port"), 1521);
        boolean tcps = "TCPS".equals(ConnectorFields.string(config, "protocol"));
        String url;
        if ("SID".equals(ConnectorFields.string(config, "connectBy"))) {
            String sid = JdbcSettings.name(config.get("sid"), "SID");
            url = tcps ? "jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCPS)(HOST=" + host + ")(PORT=" + port
                    + "))(CONNECT_DATA=(SID=" + sid + ")))" : "jdbc:oracle:thin:@" + host + ":" + port + ":" + sid;
        } else {
            String service = JdbcSettings.name(config.get("serviceName"), "Service name");
            url = "jdbc:oracle:thin:@" + (tcps ? "tcps://" : "//") + host + ":" + port + "/" + service;
        }
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("oracle.net.CONNECT_TIMEOUT", String.valueOf(CONNECT_TIMEOUT_SECONDS * 1000));
        // A query cancelled by its timeout must not leave the socket blocked for ever.
        properties.put("oracle.jdbc.ReadTimeout", String.valueOf((statementTimeoutSeconds(config) + 30) * 1000L));
        properties.put("v$session.program", "easybi");
        properties.put("oracle.jdbc.defaultRowPrefetch", "500");
        return new JdbcSpec(url, ConnectorFields.string(config, "username"), secrets.get("password"), properties);
    }

    @Override
    public SqlDialect dialect() {
        return OracleDialect.INSTANCE;
    }

    @Override
    public MetadataAdapter metadataAdapter(JdbcClient jdbc) {
        return new OracleMetadataAdapter(jdbc);
    }

    @Override
    public String versionQuery() {
        return "select banner from v$version where rownum = 1";
    }
}
