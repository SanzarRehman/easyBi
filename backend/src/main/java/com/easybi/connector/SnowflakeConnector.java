package com.easybi.connector;

import com.easybi.catalog.scan.MetadataAdapter;
import com.easybi.catalog.scan.SchemaFilter;
import com.easybi.catalog.scan.SnowflakeMetadataAdapter;
import com.easybi.connector.dialect.SnowflakeDialect;
import com.easybi.connector.dialect.SqlDialect;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Snowflake, through the Snowflake JDBC driver: one database per connection, queried on the given warehouse with the
 * given role. Sign in with a password or a key pair (an unencrypted or encrypted PKCS#8 private key in PEM form,
 * stored encrypted like every secret). Snowflake has no read-only session: use a role with USAGE on the warehouse,
 * database and schemas and SELECT only. Results come as JSON rather than Arrow, so the JVM needs no extra flags.
 */
@Component
public class SnowflakeConnector implements LiveDatabaseConnector {

    public static final String ID = "SNOWFLAKE";
    private static final String HOST_SUFFIX = ".snowflakecomputing.com";
    private static final Pattern PEM = Pattern.compile(
            "-----BEGIN ((?:ENCRYPTED )?PRIVATE KEY)-----([A-Za-z0-9+/=\\s]+)-----END \\1-----");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Snowflake";
    }

    @Override
    public String description() {
        return "Query a Snowflake database in place on one of your warehouses, read-only.";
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
                FieldDescriptor.text("account", "Account", true, null,
                        "Account identifier, e.g. myorg-myaccount (the part before .snowflakecomputing.com)"),
                FieldDescriptor.text("warehouse", "Warehouse", true, null, "Runs the queries (and is billed)."),
                FieldDescriptor.text("database", "Database", true, null, null),
                FieldDescriptor.text("schema", "Schema", false, null,
                        "Default schema. Unless schemas are listed below, only this schema is scanned."),
                FieldDescriptor.text("role", "Role", false, null, "A role with SELECT only. Empty: the user's "
                        + "default role."),
                FieldDescriptor.text("username", "Username", true, null, null),
                FieldDescriptor.select("authType", "Sign in with", "PASSWORD", FieldDescriptor.options(
                        "PASSWORD", "Password", "KEY_PAIR", "Key pair"), null),
                FieldDescriptor.password("password", "Password", true, null).when("authType", "PASSWORD"),
                FieldDescriptor.password("privateKey", "Private key (PEM)", true,
                        "The PKCS#8 key: -----BEGIN PRIVATE KEY----- ... -----END PRIVATE KEY-----")
                        .when("authType", "KEY_PAIR"),
                FieldDescriptor.password("privateKeyPassphrase", "Key passphrase", false,
                        "Only for an encrypted key.").when("authType", "KEY_PAIR")));
        fields.addAll(LiveDatabaseConnector.commonFields());
        return List.copyOf(fields);
    }

    @Override
    public JdbcSpec jdbcSpec(Map<String, Object> config, Map<String, String> secrets) {
        String url = "jdbc:snowflake://" + account(config.get("account")) + HOST_SUFFIX + "/";
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("db", JdbcSettings.name(config.get("database"), "Database"));
        properties.put("warehouse", JdbcSettings.name(config.get("warehouse"), "Warehouse"));
        if (config.get("schema") != null) {
            properties.put("schema", JdbcSettings.name(config.get("schema"), "Schema"));
        }
        if (config.get("role") != null) {
            properties.put("role", JdbcSettings.name(config.get("role"), "Role"));
        }
        properties.put("loginTimeout", String.valueOf(CONNECT_TIMEOUT_SECONDS));
        properties.put("STATEMENT_TIMEOUT_IN_SECONDS", String.valueOf(statementTimeoutSeconds(config)));
        properties.put("JDBC_QUERY_RESULT_FORMAT", "JSON");
        properties.put("QUERY_TAG", "easybi");
        String password = null;
        if ("KEY_PAIR".equals(ConnectorFields.string(config, "authType"))) {
            properties.put("authenticator", "SNOWFLAKE_JWT");
            properties.put("private_key_base64", Base64.getEncoder().encodeToString(
                    pem(secrets.get("privateKey")).getBytes(StandardCharsets.US_ASCII)));
            String passphrase = secrets.get("privateKeyPassphrase");
            if (passphrase != null && !passphrase.isEmpty()) {
                properties.put("private_key_pwd", passphrase);
            }
        } else {
            password = secrets.get("password");
        }
        return new JdbcSpec(url, ConnectorFields.string(config, "username"), password, properties);
    }

    /** The account identifier, also when the whole host name was pasted. */
    static String account(Object value) {
        String account = value == null ? "" : String.valueOf(value).trim().toLowerCase(Locale.ROOT);
        if (account.endsWith(HOST_SUFFIX)) {
            account = account.substring(0, account.length() - HOST_SUFFIX.length());
        }
        return JdbcSettings.name(account, "Account");
    }

    /**
     * The key as a well-formed PEM block, also when a single-line field dropped its line breaks. Refuses anything
     * that is not one PKCS#8 private key (the message never contains the key).
     */
    static String pem(String key) {
        Matcher m = key == null ? null : PEM.matcher(key.trim());
        if (m == null || !m.matches()) {
            throw ConnectorFields.bad("'Private key (PEM)' must be one PKCS#8 key from -----BEGIN PRIVATE KEY----- "
                    + "(or ENCRYPTED PRIVATE KEY) to its END line");
        }
        String body = m.group(2).replaceAll("\\s+", "");
        StringBuilder pem = new StringBuilder("-----BEGIN ").append(m.group(1)).append("-----\n");
        for (int i = 0; i < body.length(); i += 64) {
            pem.append(body, i, Math.min(body.length(), i + 64)).append('\n');
        }
        return pem.append("-----END ").append(m.group(1)).append("-----\n").toString();
    }

    @Override
    public SchemaFilter schemaFilter(Map<String, Object> config) {
        String schema = ConnectorFields.string(config, "schema");
        if (ConnectorFields.stringList(config, "includeSchemas").isEmpty() && schema != null) {
            // Unquoted names resolve to upper case in Snowflake, as the driver resolves the "schema" setting.
            return SchemaFilter.exactly(schema.matches("[A-Za-z_][A-Za-z0-9_$]*")
                    ? schema.toUpperCase(Locale.ROOT) : schema);
        }
        return LiveDatabaseConnector.super.schemaFilter(config);
    }

    @Override
    public SqlDialect dialect() {
        return SnowflakeDialect.INSTANCE;
    }

    @Override
    public MetadataAdapter metadataAdapter(JdbcClient jdbc) {
        return new SnowflakeMetadataAdapter(jdbc);
    }

    @Override
    public String versionQuery() {
        return "select 'Snowflake ' || current_version()";
    }
}
