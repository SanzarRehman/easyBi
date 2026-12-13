package com.easybi.connector;

import com.easybi.catalog.scan.SchemaFilter;
import com.easybi.catalog.scan.SourceSnapshot;
import com.easybi.connector.dialect.OracleDialect;
import com.easybi.query.QueryDefinition.TimeGrain;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Optional, against an Oracle database you already run (no image is pulled). Skipped unless
 * {@code -Dit.oracle=true}; then set {@code it.oracle.host}, {@code it.oracle.port}, {@code it.oracle.service},
 * {@code it.oracle.user}, {@code it.oracle.password} and {@code it.oracle.schema} (a schema with at least one table
 * that has a DATE column named in {@code it.oracle.table} / {@code it.oracle.dateColumn}).
 */
@EnabledIfSystemProperty(named = "it.oracle", matches = "true")
class OracleConnectorIT {

    private static String setting(String name) {
        return System.getProperty("it.oracle." + name);
    }

    @Test
    void scansTheCatalogAndRunsDialectSql() throws Exception {
        OracleConnector oracle = new OracleConnector();
        Map<String, Object> config = new HashMap<>(ConnectorFields.normalize(oracle.fields(), Map.of(
                "host", setting("host"), "port", Long.parseLong(setting("port")), "serviceName", setting("service"),
                "username", setting("user"))));
        JdbcSpec spec = oracle.jdbcSpec(config, Map.of("password", setting("password")));
        Properties properties = new Properties();
        properties.putAll(spec.properties());
        properties.put("user", spec.username());
        properties.put("password", spec.password());
        try (Connection c = DriverManager.getConnection(spec.url(), properties)) {
            JdbcClient jdbc = JdbcClient.create(new SingleConnectionDataSource(c, true));
            assertThat(jdbc.sql(oracle.versionQuery()).query(String.class).single()).contains("Oracle");

            SourceSnapshot snapshot = oracle.metadataAdapter(jdbc).readSnapshot(SchemaFilter.exactly(setting("schema")));
            assertThat(snapshot.tables()).isNotEmpty();
            assertThat(snapshot.tables()).allSatisfy(t -> assertThat(t.columns()).isNotEmpty());

            OracleDialect d = OracleDialect.INSTANCE;
            String column = d.quote(setting("dateColumn"));
            for (TimeGrain grain : TimeGrain.values()) {
                String sql = d.limitRows("select " + d.timeGrain(grain, column) + d.aliasAs("g") + " from "
                        + d.table(setting("schema"), setting("table")) + d.aliasAs("t"), 5);
                List<Object> rows = jdbc.sql(sql).query((rs, i) -> rs.getObject(1)).list();
                assertThat(rows).as(grain.name()).hasSizeLessThanOrEqualTo(5);
            }
            c.setAutoCommit(false);
            jdbc.sql(d.readOnlyTransaction()).update();
            c.rollback();
        }
    }
}
