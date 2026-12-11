package com.easybi.catalog;

import com.easybi.ConnectionTestSupport;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Objects a scan cannot read (META-15), on a database where the scan account lacks privileges: a schema without
 * USAGE and a table without SELECT are recorded, and a retry rescans only them once access is granted.
 */
class FailedObjectsIT extends ConnectionTestSupport {

    static final String DATABASE = "restricted_fixture";
    static final String ROLE = "restricted_reader";
    static final String PASSWORD = "restricted-Pw-5521"; // LOCAL ONLY test role

    @Autowired
    PostgreSQLContainer postgres;

    private String url() {
        return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + DATABASE;
    }

    private void execute(String url, String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword());
             Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private List<JsonNode> failed(MockHttpSession session, long connectionId, String status) {
        List<JsonNode> out = new ArrayList<>();
        body(get(session, "/api/catalog/failed-objects?connectionId=" + connectionId + "&status=" + status), 200)
                .forEach(out::add);
        return out;
    }

    @Test
    void unreadableObjectsAreRecordedAndRetriedAlone() throws SQLException {
        execute(postgres.getJdbcUrl(), "create database " + DATABASE);
        execute(url(), """
                create schema open_area;
                create table open_area.visible (id int primary key);
                create table open_area.secret (id int primary key, note text);
                create schema locked_area;
                create table locked_area.inside (id int primary key);
                create role restricted_reader login password 'restricted-Pw-5521';
                grant usage on schema open_area to restricted_reader;
                grant select on open_area.visible to restricted_reader;
                """);
        JsonNode connection = createConnection("POSTGRESQL", unique("Restricted"), Map.of("host", postgres.getHost(),
                "port", postgres.getMappedPort(5432), "database", DATABASE, "username", ROLE, "sslMode", "disable",
                "includeSchemas", List.of("open_area", "locked_area")), Map.of("password", PASSWORD));
        long connectionId = connection.get("id").asLong();
        String key = connection.get("key").asString();
        try {
            scanNow(key);
            List<JsonNode> open = failed(admin, connectionId, "FAILED");
            assertThat(open).extracting(o -> o.get("stage").asString() + " " + o.get("schema").asString() + "."
                    + (o.path("name").isString() ? o.get("name").asString() : "*"))
                    .containsExactlyInAnyOrder("SCHEMA_ACCESS locked_area.*", "PRIVILEGES open_area.secret");
            assertThat(open).allSatisfy(o -> assertThat(o.get("reason").asString()).doesNotContain(PASSWORD));
            assertThat(open).allSatisfy(o -> {
                assertThat(o.get("connectionId").asLong()).as("retry needs no connections list").isEqualTo(connectionId);
                assertThat(o.get("connectionKey").asString()).isEqualTo(key);
            });

            scanNow(key);
            JsonNode secret = failed(admin, connectionId, "FAILED").stream()
                    .filter(o -> "PRIVILEGES".equals(o.get("stage").asString())).findFirst().orElseThrow();
            assertThat(secret.get("attempts").asInt()).as("a rescan counts the attempt, not a new row").isEqualTo(2);

            MockHttpSession analyst = member(null, "ANALYST");
            assertThat(failed(analyst, connectionId, "ALL")).hasSize(2);
            assertThat(post(analyst, "/api/catalog/failed-objects/retry", Map.of("connectionId", connectionId)))
                    .hasStatus(403);
            assertThat(get(admin, "/api/catalog/failed-objects?status=SOME")).hasStatus(400);
            assertThat(post(admin, "/api/catalog/failed-objects/retry", Map.of())).hasStatus(400);
            assertThat(post(admin, "/api/catalog/failed-objects/retry", Map.of("connectionId", connectionId,
                    "ids", List.of(99999999)))).hasStatus(404);

            execute(url(), """
                    grant usage on schema locked_area to restricted_reader;
                    grant select on all tables in schema locked_area to restricted_reader;
                    grant select on open_area.secret to restricted_reader;
                    """);
            JsonNode retry = body(post(admin, "/api/catalog/failed-objects/retry",
                    Map.of("connectionId", connectionId)), 202);
            assertThat(retry.get("objects").asInt()).isEqualTo(2);
            long job = retry.get("id").asLong();
            String status = null;
            for (int i = 0; i < 200 && (status == null || "RUNNING".equals(status)); i++) {
                status = platform.sql("select status from bi_scan_job where id = ?").param(job)
                        .query(String.class).single();
                if ("RUNNING".equals(status)) {
                    Thread.sleep(50);
                }
            }
            assertThat(status).isEqualTo("SUCCEEDED");
            assertThat(platform.sql("select scan_type from bi_scan_job where id = ?").param(job)
                    .query(String.class).single()).isEqualTo("RETRY");
            assertThat(failed(admin, connectionId, "FAILED")).isEmpty();
            assertThat(failed(admin, connectionId, "RESOLVED")).hasSize(2);
            assertThat(tableOf(key, "locked_area", "inside")).as("the schema is catalogued now").isPositive();
            assertThat(tableOf(key, "open_area", "visible")).as("untouched objects stay").isPositive();
            assertThat(post(admin, "/api/catalog/failed-objects/retry", Map.of("connectionId", connectionId)))
                    .as("nothing left to retry").hasStatus(400);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            assertThat(delete(admin, "/api/connections/" + connectionId + "?force=true")).hasStatus(204);
        }
    }
}
