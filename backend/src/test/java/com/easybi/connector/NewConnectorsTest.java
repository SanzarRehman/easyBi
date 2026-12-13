package com.easybi.connector;

import com.easybi.catalog.scan.OracleMetadataAdapter;
import com.easybi.catalog.scan.RedshiftMetadataAdapter;
import com.easybi.catalog.scan.SchemaFilter;
import com.easybi.catalog.scan.SnowflakeMetadataAdapter;
import com.easybi.common.ApiException;
import com.easybi.connector.ImportConnector.SourceKind;
import com.easybi.connector.dialect.OracleDialect;
import com.easybi.connector.dialect.RedshiftDialect;
import com.easybi.connector.dialect.SnowflakeDialect;
import com.easybi.dataset.DatasetModel.DataKind;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** The Oracle, Redshift, Snowflake, BigQuery, Athena and Google Sheets connector types and their settings. */
class NewConnectorsTest {

    /** A made-up key body (not a real key): only its shape matters here. */
    private static final String FAKE_KEY_BODY = "A".repeat(100);

    private final ConnectorRegistry registry = new ConnectorRegistry(List.of(new OracleConnector(),
            new RedshiftConnector(), new SnowflakeConnector(), new BigQueryConnector(), new AthenaConnector(),
            new GoogleSheetsConnector()));

    @Test
    void liveEnginesAndImportedSourcesAreRegistered() {
        for (String live : List.of("ORACLE", "REDSHIFT", "SNOWFLAKE")) {
            ConnectorType t = registry.require(live);
            assertThat(t).isInstanceOf(LiveDatabaseConnector.class);
            assertThat(t.category()).isEqualTo(ConnectorCategory.DATABASE);
            assertThat(t.capabilities()).contains(ConnectorCapability.LIVE_QUERY);
            assertThat(t.secretNames()).contains("password");
        }
        assertThat(registry.require("SNOWFLAKE").secretNames())
                .containsExactlyInAnyOrder("password", "privateKey", "privateKeyPassphrase");
        Map<String, SourceKind> kinds = Map.of("BIGQUERY", SourceKind.BIGQUERY, "ATHENA", SourceKind.ATHENA,
                "GOOGLE_SHEETS", SourceKind.GOOGLE_SHEETS);
        kinds.forEach((id, kind) -> {
            ImportConnector t = (ImportConnector) registry.require(id);
            assertThat(t.sourceKind()).isEqualTo(kind);
            assertThat(t.schedulable()).as(id).isTrue();
            assertThat(t.capabilities()).doesNotContain(ConnectorCapability.LIVE_QUERY);
        });
        assertThat(registry.require("BIGQUERY").secretNames()).containsExactly("serviceAccountKey");
        assertThat(registry.require("ATHENA").secretNames()).containsExactly("secretAccessKey");
        assertThat(registry.require("GOOGLE_SHEETS").secretNames()).containsExactly("serviceAccountKey");
        assertThat(registry.require("GOOGLE_SHEETS").category()).isEqualTo(ConnectorCategory.ONLINE);
        for (ConnectorType t : registry.all()) {
            assertThat(t.displayName()).isNotBlank();
            assertThat(t.description()).isNotBlank();
            assertThat(t.fields()).allSatisfy(f -> assertThat(f.kind()).isIn("text", "number", "password",
                    "select", "boolean", "textarea", "list", "keyvalue"));
        }
    }

    @Test
    void oracleConnectsByServiceNameOrSidOverTcpOrTcps() {
        OracleConnector oracle = new OracleConnector();
        Map<String, Object> config = ConnectorFields.normalize(oracle.fields(), Map.of("host", "ora.example",
                "serviceName", "FREEPDB1", "username", "bi_reader", "statementTimeoutSeconds", 60L));
        assertThat(config).containsEntry("port", 1521L).containsEntry("connectBy", "SERVICE_NAME")
                .containsEntry("protocol", "TCP").doesNotContainKey("sid");
        JdbcSpec spec = oracle.jdbcSpec(config, Map.of("password", "pw"));
        assertThat(spec.url()).isEqualTo("jdbc:oracle:thin:@//ora.example:1521/FREEPDB1");
        assertThat(spec.username()).isEqualTo("bi_reader");
        assertThat(spec.properties()).containsEntry("oracle.net.CONNECT_TIMEOUT", "10000")
                .containsEntry("oracle.jdbc.ReadTimeout", "90000").containsEntry("v$session.program", "easybi");
        assertThat(spec.toString()).doesNotContain("pw");

        config.put("protocol", "TCPS");
        assertThat(oracle.jdbcSpec(config, Map.of()).url()).isEqualTo("jdbc:oracle:thin:@tcps://ora.example:1521/FREEPDB1");

        Map<String, Object> sid = ConnectorFields.normalize(oracle.fields(), Map.of("host", "ora.example",
                "port", 1522L, "connectBy", "SID", "sid", "ORCL", "username", "bi"));
        assertThat(oracle.jdbcSpec(sid, Map.of()).url()).isEqualTo("jdbc:oracle:thin:@ora.example:1522:ORCL");
        sid.put("protocol", "TCPS");
        assertThat(oracle.jdbcSpec(sid, Map.of()).url()).isEqualTo("jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS="
                + "(PROTOCOL=TCPS)(HOST=ora.example)(PORT=1522))(CONNECT_DATA=(SID=ORCL)))");

        Map<String, Object> injected = new HashMap<>(config);
        injected.put("serviceName", "X)(HOST=evil");
        assertThatThrownBy(() -> oracle.jdbcSpec(injected, Map.of())).isInstanceOf(ApiException.class)
                .hasMessageContaining("Service name");
        assertThatThrownBy(() -> ConnectorFields.normalize(oracle.fields(), Map.of("host", "h", "username", "u")))
                .hasMessageContaining("is required");
        assertThat(oracle.dialect()).isSameAs(OracleDialect.INSTANCE);
        assertThat(oracle.metadataAdapter(mock(org.springframework.jdbc.core.simple.JdbcClient.class)))
                .isInstanceOf(OracleMetadataAdapter.class);
        assertThat(oracle.versionQuery()).contains("v$version");
    }

    @Test
    void redshiftVerifiesTheCertificateByDefault() {
        RedshiftConnector redshift = new RedshiftConnector();
        Map<String, Object> config = ConnectorFields.normalize(redshift.fields(), Map.of("host",
                "dw.abc123.eu-west-1.redshift.amazonaws.com", "username", "bi"));
        assertThat(config).containsEntry("database", "dev").containsEntry("port", 5439L);
        JdbcSpec spec = redshift.jdbcSpec(config, Map.of("password", "pw"));
        assertThat(spec.url()).isEqualTo("jdbc:redshift://dw.abc123.eu-west-1.redshift.amazonaws.com:5439/dev");
        assertThat(spec.properties()).containsEntry("ssl", "true").containsEntry("sslmode", "verify-ca")
                .containsEntry("ApplicationName", "easybi").containsEntry("socketTimeout", "150");
        config.put("sslMode", "disable");
        assertThat(redshift.jdbcSpec(config, Map.of()).properties()).containsEntry("ssl", "false")
                .doesNotContainKey("sslmode");
        config.put("database", "dev?ssl=false");
        assertThatThrownBy(() -> redshift.jdbcSpec(config, Map.of())).hasMessageContaining("Database");
        assertThat(redshift.dialect()).isSameAs(RedshiftDialect.INSTANCE);
        assertThat(redshift.metadataAdapter(mock(org.springframework.jdbc.core.simple.JdbcClient.class)))
                .isInstanceOf(RedshiftMetadataAdapter.class);
    }

    @Test
    void snowflakeSignsInWithPasswordOrKeyPair() {
        SnowflakeConnector snowflake = new SnowflakeConnector();
        Map<String, Object> config = ConnectorFields.normalize(snowflake.fields(), Map.of("account",
                "MyOrg-Acct.snowflakecomputing.com", "warehouse", "BI_WH", "database", "SALES", "schema", "public",
                "role", "BI_READER", "username", "bi"));
        JdbcSpec spec = snowflake.jdbcSpec(config, Map.of("password", "pw"));
        assertThat(spec.url()).isEqualTo("jdbc:snowflake://myorg-acct.snowflakecomputing.com/");
        assertThat(spec.password()).isEqualTo("pw");
        assertThat(spec.properties()).containsEntry("db", "SALES").containsEntry("warehouse", "BI_WH")
                .containsEntry("schema", "public").containsEntry("role", "BI_READER")
                .containsEntry("STATEMENT_TIMEOUT_IN_SECONDS", "120").containsEntry("JDBC_QUERY_RESULT_FORMAT", "JSON")
                .doesNotContainKey("authenticator");
        SchemaFilter only = snowflake.schemaFilter(config);
        assertThat(only.accepts("PUBLIC")).isTrue();
        assertThat(only.accepts("public")).isFalse();
        assertThat(only.accepts("OTHER")).isFalse();
        config.put("includeSchemas", List.of("SALES%"));
        assertThat(snowflake.schemaFilter(config).accepts("SALES_EU")).isTrue();

        config.put("authType", "KEY_PAIR");
        String oneLine = "-----BEGIN PRIVATE KEY----- " + FAKE_KEY_BODY + " -----END PRIVATE KEY-----";
        JdbcSpec keyPair = snowflake.jdbcSpec(config, Map.of("privateKey", oneLine, "privateKeyPassphrase", "pp"));
        assertThat(keyPair.password()).isNull();
        assertThat(keyPair.properties()).containsEntry("authenticator", "SNOWFLAKE_JWT")
                .containsEntry("private_key_pwd", "pp");
        String decoded = new String(Base64.getDecoder().decode(keyPair.properties().get("private_key_base64")),
                StandardCharsets.US_ASCII);
        assertThat(decoded).isEqualTo("-----BEGIN PRIVATE KEY-----\n" + "A".repeat(64) + "\n" + "A".repeat(36)
                + "\n-----END PRIVATE KEY-----\n");
        assertThat(SnowflakeConnector.pem("-----BEGIN ENCRYPTED PRIVATE KEY-----\nQUJD\n-----END ENCRYPTED "
                + "PRIVATE KEY-----")).startsWith("-----BEGIN ENCRYPTED PRIVATE KEY-----\nQUJD\n");
        assertThatThrownBy(() -> SnowflakeConnector.pem("-----BEGIN RSA PRIVATE KEY-----\nQUJD\n-----END RSA "
                + "PRIVATE KEY-----")).hasMessageContaining("PKCS#8").hasMessageNotContaining("QUJD");
        assertThatThrownBy(() -> SnowflakeConnector.pem(null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> SnowflakeConnector.account("evil.example/x?y")).hasMessageContaining("Account");
        assertThat(snowflake.dialect()).isSameAs(SnowflakeDialect.INSTANCE);
        assertThat(snowflake.metadataAdapter(mock(org.springframework.jdbc.core.simple.JdbcClient.class)))
                .isInstanceOf(SnowflakeMetadataAdapter.class);
    }

    @Test
    void importedSourcesValidateTheirSettings() {
        ConnectorType sheets = registry.require("GOOGLE_SHEETS");
        Map<String, Object> link = ConnectorFields.normalize(sheets.fields(), Map.of("spreadsheetUrl",
                "https://docs.google.com/spreadsheets/d/abc/edit"));
        assertThat(link).containsEntry("access", "LINK");
        assertThat(ConnectorFields.secrets(sheets.fields(), link, Map.of(), Set.of())).isEmpty();
        Map<String, Object> sa = ConnectorFields.normalize(sheets.fields(), Map.of("spreadsheetUrl", "x",
                "access", "SERVICE_ACCOUNT"));
        assertThatThrownBy(() -> ConnectorFields.secrets(sheets.fields(), sa, Map.of(), Set.of()))
                .hasMessageContaining("is required");
        assertThat(((ImportConnector) sheets).tableFields()).extracting(FieldDescriptor::name)
                .contains("sheet", "gid");

        ConnectorType athena = registry.require("ATHENA");
        Map<String, Object> athenaConfig = ConnectorFields.normalize(athena.fields(), Map.of("region", "eu-west-1",
                "accessKeyId", "AKIAFAKEFAKEFAKE"));
        assertThat(athenaConfig).containsEntry("workgroup", "primary").containsEntry("catalog", "AwsDataCatalog")
                .containsEntry("credentials", "ACCESS_KEY");
        assertThat(((ImportConnector) athena).tableFields()).extracting(FieldDescriptor::name)
                .containsExactly("database", "table", "maxRows");

        ConnectorType bigQuery = registry.require("BIGQUERY");
        assertThat(ConnectorFields.normalize(bigQuery.fields(), Map.of("projectId", "my-project")))
                .containsEntry("maxGbBilled", 10L);
        assertThat(((ImportConnector) bigQuery).tableFields()).extracting(FieldDescriptor::name)
                .containsExactly("dataset", "table", "project", "maxRows");
    }

    @Test
    void newEngineColumnTypesMapToDataKinds() {
        for (String number : List.of("number(12,2)", "number", "binary_double", "int64", "float64", "bignumeric",
                "byteint", "int8", "float8")) {
            assertThat(DataKind.of(number)).as(number).isEqualTo(DataKind.NUMBER);
        }
        for (String time : List.of("timestamp_ntz", "timestamp_ltz", "timestamp_tz", "timestamp(6)")) {
            assertThat(DataKind.of(time)).as(time).isEqualTo(DataKind.TIMESTAMP);
        }
        assertThat(DataKind.of("varchar2(40)")).isEqualTo(DataKind.TEXT);
        assertThat(DataKind.of("date")).isEqualTo(DataKind.DATE);
    }
}
