package com.easybi.connector;

import com.easybi.catalog.scan.SchemaFilter;
import com.easybi.common.ApiException;
import com.easybi.connection.SecretCipher;
import com.easybi.connection.SourceRegistry;
import com.easybi.connector.dialect.MySqlDialect;
import com.easybi.connector.dialect.PostgresDialect;
import com.easybi.connector.dialect.SqlServerDialect;
import com.easybi.dataset.DatasetModel.DataKind;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Connector types, their settings, secrets encryption and the JDBC settings they build. */
class ConnectorUnitTest {

    private static final String KEY = "dGVzdC1vbmx5LWtleS1mb3ItZWFzeWJpLXRlc3RzLTE="; // LOCAL ONLY test key

    private final ConnectorRegistry registry = new ConnectorRegistry(List.of(new RestApiConnector(),
            new CsvConnector(), new SqlServerConnector(), new PostgresConnector(), new MySqlConnector(),
            new ExcelConnector()));

    @Test
    void registryListsTypesByCategoryAndRejectsUnknownOnes() {
        assertThat(registry.all()).extracting(ConnectorType::id)
                .containsExactly("MYSQL", "POSTGRESQL", "SQLSERVER", "CSV", "EXCEL", "REST_API");
        assertThat(registry.find("CSV")).containsInstanceOf(CsvConnector.class);
        assertThatThrownBy(() -> registry.require("ORACLE")).isInstanceOf(ApiException.class)
                .hasMessageContaining("POSTGRESQL");
        ConnectorType api = registry.require("REST_API");
        assertThat(api.category()).isEqualTo(ConnectorCategory.ONLINE);
        assertThat(api.capabilities()).contains(ConnectorCapability.IMPORT, ConnectorCapability.REFRESH_SCHEDULE);
        assertThat(api.secretNames()).containsExactlyInAnyOrder("token", "password", "apiKey");
        assertThat(((ImportConnector) api).schedulable()).isTrue();
        assertThat(((ImportConnector) registry.require("CSV")).schedulable()).isFalse();
        assertThat(registry.require("POSTGRESQL").capabilities()).contains(ConnectorCapability.LIVE_QUERY);
        for (ConnectorType t : registry.all()) {
            assertThat(t.displayName()).isNotBlank();
            assertThat(t.description()).isNotBlank();
            assertThat(t.fields()).allSatisfy(f -> assertThat(f.kind()).isIn("text", "number", "password",
                    "select", "boolean", "file", "textarea", "list", "keyvalue"));
        }
    }

    @Test
    void settingsAreNormalizedWithDefaultsAndValidated() {
        List<FieldDescriptor> fields = registry.require("POSTGRESQL").fields();
        Map<String, Object> config = ConnectorFields.normalize(fields, Map.of("host", "db.example",
                "database", "sales", "username", "bi", "port", "6432", "includeSchemas", List.of("public")));
        assertThat(config).containsEntry("port", 6432L).containsEntry("sslMode", "prefer")
                .containsEntry("maxConnections", 4L).containsEntry("includeSchemas", List.of("public"));
        assertThatThrownBy(() -> ConnectorFields.normalize(fields, Map.of("host", "h", "database", "d",
                "username", "u", "password", "x"))).hasMessageContaining("is a secret");
        assertThatThrownBy(() -> ConnectorFields.normalize(fields, Map.of("bogus", 1)))
                .hasMessageContaining("Unknown setting 'bogus'");
        assertThatThrownBy(() -> ConnectorFields.normalize(fields, Map.of("database", "d", "username", "u")))
                .hasMessageContaining("is required");
        assertThatThrownBy(() -> ConnectorFields.normalize(fields, Map.of("host", "h", "database", "d",
                "username", "u", "sslMode", "maybe"))).hasMessageContaining("Allowed: disable");
        assertThatThrownBy(() -> ConnectorFields.normalize(fields, Map.of("host", "h", "database", "d",
                "username", "u", "maxConnections", 99))).isInstanceOf(ApiException.class);
    }

    @Test
    void conditionalFieldsAndSecrets() {
        List<FieldDescriptor> fields = registry.require("REST_API").fields();
        Map<String, Object> bearer = ConnectorFields.normalize(fields, Map.of("baseUrl", "https://api.example",
                "authType", "BEARER"));
        assertThat(bearer).doesNotContainKey("apiKeyName");
        assertThatThrownBy(() -> ConnectorFields.secrets(fields, bearer, Map.of(), Set.of()))
                .hasMessageContaining("'Token' is required");
        assertThat(ConnectorFields.secrets(fields, bearer, Map.of(), Set.of("token"))).isEmpty();
        assertThat(ConnectorFields.secrets(fields, bearer, Map.of("token", "t"), Set.of()))
                .containsExactly(Map.entry("token", "t"));
        assertThatThrownBy(() -> ConnectorFields.secrets(fields, bearer, Map.of("nope", "x"), Set.of()))
                .hasMessageContaining("Unknown secret");
        assertThatThrownBy(() -> ConnectorFields.secrets(fields, bearer, Map.of("token", 5), Set.of()))
                .hasMessageContaining("must be text");
        Map<String, Object> apiKey = ConnectorFields.normalize(fields, Map.of("baseUrl", "https://api.example",
                "authType", "API_KEY", "headers", Map.of("X-Tenant", "a")));
        assertThat(apiKey).containsEntry("apiKeyName", "X-API-Key").containsEntry("apiKeyPlacement", "HEADER");
        assertThat(ConnectorFields.stringMap(apiKey, "headers")).containsEntry("X-Tenant", "a");
        assertThat(ConnectorFields.bool(Map.of(), "x", true)).isTrue();
        assertThat(ConnectorFields.number(Map.of("n", 3L), "n", 1)).isEqualTo(3);
        assertThat(ConnectorFields.shorten("y".repeat(200))).hasSizeLessThan(100);
    }

    @Test
    void jdbcSettingsCannotInjectUrlParameters() {
        assertThatThrownBy(() -> JdbcSettings.host("db.example/x?socketFactory=evil"))
                .hasMessageContaining("Host");
        assertThatThrownBy(() -> JdbcSettings.database("sales?allowLoadLocalInfile=true"))
                .hasMessageContaining("Database");
        assertThat(JdbcSettings.host("[::1]")).isEqualTo("[::1]");
        assertThat(JdbcSettings.port(null, 5432)).isEqualTo(5432);
    }

    @Test
    void eachDatabaseGetsAReadOnlyTimedOutJdbcSpec() {
        Map<String, Object> pg = new HashMap<>(Map.of("host", "pg.example", "port", 5432L, "database", "sales",
                "username", "bi", "statementTimeoutSeconds", 30L));
        JdbcSpec p = new PostgresConnector().jdbcSpec(pg, Map.of("password", "pw"));
        assertThat(p.url()).startsWith("jdbc:postgresql://pg.example:5432/sales");
        assertThat(p.properties()).containsEntry("readOnly", "true").containsEntry("stringtype", "unspecified");
        assertThat(p.properties().get("options")).contains("statement_timeout=30s")
                .contains("default_transaction_read_only=on");
        assertThat(p.toString()).doesNotContain("pw");

        MySqlConnector mysql = new MySqlConnector();
        Map<String, Object> my = new HashMap<>(Map.of("host", "my.example", "database", "shop", "username", "bi",
                "statementTimeoutSeconds", 20L));
        JdbcSpec m = mysql.jdbcSpec(my, Map.of("password", "pw"));
        assertThat(m.url()).isEqualTo("jdbc:mysql://my.example:3306/shop");
        assertThat(m.properties()).containsEntry("allowLoadLocalInfile", "false")
                .containsEntry("allowMultiQueries", "false").containsEntry("sessionVariables",
                        "max_execution_time=20000");
        my.put("serverFlavor", "MARIADB");
        assertThat(mysql.jdbcSpec(my, Map.of()).properties()).containsEntry("sessionVariables",
                "max_statement_time=20");
        SchemaFilter onlyShop = mysql.schemaFilter(my);
        assertThat(onlyShop.accepts("shop")).isTrue();
        assertThat(onlyShop.accepts("shop2")).isFalse();
        assertThat(onlyShop.accepts("mysql")).isFalse();
        assertThat(mysql.dialect()).isSameAs(MySqlDialect.INSTANCE);
        assertThat(mysql.versionQuery()).isNotBlank();

        SqlServerConnector mssql = new SqlServerConnector();
        JdbcSpec s = mssql.jdbcSpec(new HashMap<>(Map.of("host", "sql.example", "database", "dw", "username",
                "bi")), Map.of("password", "pw"));
        assertThat(s.url()).isEqualTo("jdbc:sqlserver://sql.example:1433");
        assertThat(s.properties()).containsEntry("databaseName", "dw").containsEntry("applicationIntent",
                "ReadOnly").containsEntry("encrypt", "true").containsEntry("queryTimeout", "120");
        assertThat(mssql.dialect()).isSameAs(SqlServerDialect.INSTANCE);
        assertThat(new PostgresConnector().dialect()).isSameAs(PostgresDialect.INSTANCE);
    }

    @Test
    void secretsAreEncryptedWithAuthenticatedData() {
        SecretCipher cipher = new SecretCipher(KEY);
        assertThat(cipher.configured()).isTrue();
        assertThat(cipher.keyId()).hasSize(16);
        String sealed = cipher.encrypt("s3cret", "easybi-connection:a");
        assertThat(sealed).doesNotContain("s3cret");
        assertThat(cipher.encrypt("s3cret", "easybi-connection:a")).as("random IV").isNotEqualTo(sealed);
        assertThat(cipher.decrypt(sealed, cipher.keyId(), "easybi-connection:a")).isEqualTo("s3cret");
        assertThatThrownBy(() -> cipher.decrypt(sealed, cipher.keyId(), "easybi-connection:b"))
                .as("moved to another connection").isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> cipher.decrypt(sealed, "0000000000000000", "easybi-connection:a"))
                .isInstanceOf(RuntimeException.class);
        assertThat(new SecretCipher("").configured()).isFalse();
        assertThatThrownBy(() -> new SecretCipher("").encrypt("x", "y")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> new SecretCipher("c2hvcnQ=")).hasMessageContaining("32 bytes");
        assertThatThrownBy(() -> new SecretCipher("not base64 !!")).isInstanceOf(RuntimeException.class);
    }

    @Test
    void errorMessagesNeverCarrySecrets() {
        Map<String, String> secrets = new LinkedHashMap<>(Map.of("password", "hunter22"));
        String message = SourceRegistry.safeMessage(new RuntimeException("wrapper",
                new SQLException("login failed for hunter22; password=abc\nline2")), secrets);
        assertThat(message).doesNotContain("hunter22").doesNotContain("abc").doesNotContain("\n")
                .contains("password=****");
        assertThat(SourceRegistry.safeMessage(new SQLException("x".repeat(900)), Map.of())).hasSize(501);
    }

    @Test
    void columnTypesOfEveryEngineMapToDataKinds() {
        for (String number : List.of("int", "tinyint", "mediumint", "decimal(10,2)", "double", "float", "money",
                "smallmoney", "year")) {
            assertThat(DataKind.of(number)).as(number).isEqualTo(DataKind.NUMBER);
        }
        for (String time : List.of("datetime", "datetime2", "smalldatetime", "datetimeoffset", "timestamp")) {
            assertThat(DataKind.of(time)).as(time).isEqualTo(DataKind.TIMESTAMP);
        }
        for (String bool : List.of("bit", "bool", "boolean", "tinyint(1)", "bit(1)")) {
            assertThat(DataKind.of(bool)).as(bool).isEqualTo(DataKind.BOOLEAN);
        }
        assertThat(DataKind.of("nvarchar(50)")).isEqualTo(DataKind.TEXT);
    }
}
