package com.easybi.connection;

import com.easybi.ConnectionTestSupport;
import com.easybi.TestcontainersConfiguration;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The connections API against a second PostgreSQL database ({@code second_fixture}, schema {@code warehouse}):
 * registry, secrets that never come back, tests, scans, catalog filters, deletes and cross-source datasets.
 */
class ConnectionsIT extends ConnectionTestSupport {

    static final String DATABASE = "second_fixture";
    static final String READER = "wh_reader";
    static final String PASSWORD = "wh-Secret-7731"; // LOCAL ONLY test role
    private static boolean created;

    @Autowired
    PostgreSQLContainer postgres;

    @BeforeEach
    void secondDatabase() throws SQLException {
        synchronized (ConnectionsIT.class) {
            if (!created) {
                execute(postgres.getJdbcUrl(), "create database " + DATABASE);
                execute(url(), """
                        create schema warehouse;
                        create table warehouse.customer (cust_id int primary key, cust_name varchar(50),
                            region varchar(10), email varchar(100), vip boolean);
                        create table warehouse.orders (order_id int primary key,
                            customer_ref int references warehouse.customer (cust_id), order_date date,
                            amount numeric(10, 2), note varchar(50));
                        insert into warehouse.customer values (1, 'Ann', 'NORTH', 'ann@example.com', true),
                            (2, 'Bob', 'SOUTH', 'bob@example.org', false), (3, 'Cid', 'NORTH', null, false);
                        insert into warehouse.orders values (1, 1, '2024-01-15', 100.00, 'rush'),
                            (2, 1, '2024-02-10', 50.00, null), (3, 2, '2024-01-20', 70.00, '50% off'),
                            (4, 3, '2024-02-05', 30.00, 'gift_wrap');
                        create role wh_reader login password 'wh-Secret-7731';
                        grant usage on schema warehouse to wh_reader;
                        grant select on all tables in schema warehouse to wh_reader;
                        """);
                created = true;
            }
        }
    }

    private String url() {
        return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + DATABASE;
    }

    private void execute(String url, String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword());
             Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private Map<String, Object> config(Object... extra) {
        Map<String, Object> config = new HashMap<>(Map.of("host", postgres.getHost(), "port",
                postgres.getMappedPort(5432), "database", DATABASE, "username", READER,
                "sslMode", "disable", "includeSchemas", List.of("warehouse")));
        for (int i = 0; i < extra.length; i += 2) {
            config.put((String) extra[i], extra[i + 1]);
        }
        return config;
    }

    private JsonNode warehouse(String name) {
        return createConnection("POSTGRESQL", name, config(), Map.of("password", PASSWORD));
    }

    @Test
    void theBootstrapSourceIsAConnection() {
        JsonNode list = body(get(admin, "/api/connections"), 200);
        JsonNode bootstrap = null;
        for (JsonNode c : list) {
            if (c.get("key").asString().equals("test")) {
                bootstrap = c;
            }
        }
        assertThat(bootstrap).isNotNull();
        assertThat(bootstrap.get("origin").asString()).isEqualTo("PROPERTIES");
        assertThat(bootstrap.get("type").asString()).isEqualTo("POSTGRESQL");
        assertThat(bootstrap.get("editable").asBoolean()).isFalse();
        assertThat(bootstrap.get("tableCount").asLong()).isPositive();
        assertThat(bootstrap.get("config").get("database").asString()).isEqualTo("source_fixture");
        assertThat(list.toString()).doesNotContain("jdbc:").doesNotContain(PASSWORD)
                .doesNotContain("\"password\":\"");
        long id = bootstrap.get("id").asLong();
        assertThat(body(post(admin, "/api/connections/" + id + "/test", Map.of()), 200).get("ok").asBoolean())
                .isTrue();
        assertThat(detail(put(admin, "/api/connections/" + id, Map.of("config", Map.of("host", "x"))), 409))
                .contains("configured on the server");
        assertThat(delete(admin, "/api/connections/" + id)).hasStatus(409);
        assertThat(body(get(admin, "/api/source"), 200).get("health").get("readOnly").asBoolean()).isTrue();
    }

    @Test
    void typesDescribeTheirFields() {
        JsonNode types = body(get(admin, "/api/connections/types"), 200);
        assertThat(types).hasSize(12);
        JsonNode pg = null;
        for (JsonNode t : types) {
            if (t.get("type").asString().equals("POSTGRESQL")) {
                pg = t;
            }
            assertThat(t.get("available").asBoolean()).as(t.get("type").asString()).isTrue();
        }
        assertThat(pg.get("category").asString()).isEqualTo("DATABASE");
        assertThat(pg.get("capabilities").toString()).contains("LIVE_QUERY");
        JsonNode password = null;
        for (JsonNode f : pg.get("fields")) {
            if (f.get("name").asString().equals("password")) {
                password = f;
            }
        }
        assertThat(password.get("kind").asString()).isEqualTo("password");
        assertThat(password.get("secret").asBoolean()).isTrue();
    }

    @Test
    void secretsGoInAndNeverComeOut() {
        String name = unique("Warehouse");
        JsonNode created = warehouse(name);
        long id = created.get("id").asLong();
        String key = created.get("key").asString();
        assertThat(created.get("secretsSet").get("password").asBoolean()).isTrue();
        assertThat(created.toString()).doesNotContain(PASSWORD);
        assertThat(body(get(admin, "/api/connections/" + id), 200).toString()).doesNotContain(PASSWORD);
        assertThat(platform.sql("select secrets from data_connection where id = ?").param(id).query(String.class)
                .single()).isNotBlank().doesNotContain(PASSWORD);
        assertThat(platform.sql("select count(*) from audit_event where action like 'CONNECTION_%' "
                + "and details::text like ?").param("%" + PASSWORD + "%").query(Long.class).single())
                .isZero();
        assertThat(countAudit("CONNECTION_CREATED", id)).isEqualTo(1);

        JsonNode test = body(post(admin, "/api/connections/" + id + "/test", Map.of()), 200);
        assertThat(test.get("ok").asBoolean()).isTrue();
        assertThat(test.get("serverVersion").asString()).contains("PostgreSQL");

        // Renaming keeps the stored password.
        JsonNode renamed = body(put(admin, "/api/connections/" + id, Map.of("name", name + " 2", "config", config())),
                200);
        assertThat(renamed.get("secretsSet").get("password").asBoolean()).isTrue();
        assertThat(body(post(admin, "/api/connections/" + id + "/test", Map.of()), 200).get("ok").asBoolean())
                .isTrue();

        // A wrong password fails without echoing it.
        assertThat(put(admin, "/api/connections/" + id, Map.of("secrets", Map.of("password", "wrong-pass-123"))))
                .hasStatus(200);
        JsonNode failed = body(post(admin, "/api/connections/" + id + "/test", Map.of()), 200);
        assertThat(failed.get("ok").asBoolean()).isFalse();
        assertThat(failed.toString()).doesNotContain("wrong-pass-123");
        assertThat(body(get(admin, "/api/connections/" + id), 200).get("status").asString()).isEqualTo("ERROR");

        // Unsaved tests may reuse the stored secrets of a saved connection.
        Map<String, Object> unsaved = new HashMap<>(Map.of("type", "POSTGRESQL", "config", config(),
                "secrets", Map.of("password", PASSWORD)));
        assertThat(body(post(admin, "/api/connections/test", unsaved), 200).get("ok").asBoolean()).isTrue();
        unsaved.put("config", config("port", 1));
        JsonNode refused = body(post(admin, "/api/connections/test", unsaved), 200);
        assertThat(refused.get("ok").asBoolean()).isFalse();
        assertThat(refused.get("message").asString()).isNotBlank();
        assertThat(key).matches("[a-z][a-z0-9_]*");
    }

    @Test
    void invalidRequestsAreRejected() {
        assertThat(post(admin, "/api/connections", Map.of("type", "ORACLE", "name", unique("x"), "config", Map.of())))
                .hasStatus(400);
        assertThat(detail(post(admin, "/api/connections", Map.of("type", "POSTGRESQL", "name", unique("x"),
                "config", config("password", "x"))), 400)).contains("secret");
        assertThat(post(admin, "/api/connections", Map.of("type", "POSTGRESQL", "name", unique("x"),
                "config", config("host", "db.example/x?socketFactory=evil")))).hasStatus(400);
        assertThat(post(admin, "/api/connections", Map.of("type", "POSTGRESQL", "name", unique("x"),
                "key", "Bad Key!", "config", config()))).hasStatus(400);
        String name = unique("Dup");
        warehouse(name);
        assertThat(post(admin, "/api/connections", Map.of("type", "POSTGRESQL", "name", name, "config", config(),
                "secrets", Map.of("password", "p")))).hasStatus(409);
        assertThat(get(admin, "/api/connections/999999")).hasStatus(404);

        MockHttpSession analyst = member(null, "ANALYST");
        assertThat(get(analyst, "/api/connections")).hasStatus(403);
        assertThat(post(analyst, "/api/connections/test", Map.of("type", "POSTGRESQL", "config", config())))
                .hasStatus(403);
    }

    @Test
    void scansFillTheCatalogPerConnectionAndSecuredQueriesWork() {
        JsonNode c = warehouse(unique("Wh"));
        long id = c.get("id").asLong();
        String key = c.get("key").asString();
        assertThat(body(post(admin, "/api/connections/" + id + "/scan", Map.of("type", "FULL")), 202).get("id")
                .asLong()).isPositive();
        securedQueriesWorkOn(key, "warehouse");

        JsonNode schemas = body(get(admin, "/api/catalog/schemas?connectionId=" + id), 200);
        assertThat(schemas.toString()).contains("warehouse").doesNotContain("\"sales\"");
        assertThat(schemas.get(0).get("connectionId").asLong()).isEqualTo(id);
        assertThat(schemas.get(0).get("connectionType").asString()).isEqualTo("POSTGRESQL");
        JsonNode hits = body(get(admin, "/api/catalog/search?q=customer&connectionId=" + id), 200);
        assertThat(hits.toString()).contains("warehouse").doesNotContain("\"sales\"");
        assertThat(body(get(admin, "/api/connections/" + id), 200).get("tableCount").asLong()).isEqualTo(2);
        assertThat(body(get(admin, "/api/catalog/scans?connectionId=" + id), 200).toString()).contains(key);

        // One dataset cannot mix sources.
        assertThat(detail(post(admin, "/api/datasets", Map.of("workspaceId", workspace, "name", unique("Mixed"),
                "tables", List.of(Map.of("alias", "a", "tableId", tableOf(key, "warehouse", "orders")),
                        Map.of("alias", "b", "tableId", tableId("sales", "customer"), "parentAlias", "a")))), 400))
                .contains("same data source");

        // Datasets block a delete unless forced; the catalog keeps the tables as removed.
        assertThat(detail(delete(admin, "/api/connections/" + id), 409)).contains("dataset");
        assertThat(delete(admin, "/api/connections/" + id + "?force=true")).hasStatus(204);
        assertThat(get(admin, "/api/connections/" + id)).hasStatus(404);
        assertThat(platform.sql("select count(*) from bi_table t join bi_schema s on s.id = t.schema_id "
                + "where s.source_id = ? and t.status = 'ACTIVE'").param(key).query(Long.class).single()).isZero();
        assertThat(countAudit("CONNECTION_DELETED", id)).isEqualTo(1);
    }

    @Test
    void disabledConnectionsAreNotQueried() {
        JsonNode c = warehouse(unique("Off"));
        long id = c.get("id").asLong();
        scans.runScanNow(c.get("key").asString(), com.easybi.catalog.scan.ScanService.ScanType.INCREMENTAL, "t");
        long table = tableOf(c.get("key").asString(), "warehouse", "customer");
        assertThat(body(put(admin, "/api/connections/" + id, Map.of("status", "DISABLED")), 200).get("status")
                .asString()).isEqualTo("DISABLED");
        assertThat(get(admin, "/api/catalog/tables/" + table + "/preview")).hasStatus(409);
        assertThat(put(admin, "/api/connections/" + id, Map.of("status", "ACTIVE"))).hasStatus(200);
        assertThat(get(admin, "/api/catalog/tables/" + table + "/preview")).hasStatus(200);
        assertThat(TestcontainersConfiguration.ADMIN_USERNAME).isNotBlank();
    }
}
