package com.easybi.ingest;

import com.easybi.ConnectionTestSupport;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/** Import mode: tables of the live PostgreSQL source copied into the managed store, secured like their source. */
class CopyIT extends ConnectionTestSupport {

    @Autowired
    RefreshScheduler scheduler;

    private long live() {
        return platform.sql("select id from data_connection where key = 'test'").query(Long.class).single();
    }

    private JsonNode finished(long connectionId, long runId) {
        long deadline = System.currentTimeMillis() + 60_000;
        while (true) {
            JsonNode run = body(get(admin, "/api/connections/" + connectionId + "/runs/" + runId), 200);
            if (!run.get("status").asString().equals("RUNNING") || System.currentTimeMillis() > deadline) {
                return run;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return run;
            }
        }
    }

    private JsonNode copy(Map<String, Object> request) {
        JsonNode run = body(post(admin, "/api/connections/" + live() + "/copy/tables", request), 202);
        return finished(run.get("connectionId").asLong(), run.get("id").asLong());
    }

    @Test
    void liveTablesAreCopiedRefreshedAndKeepTheirSourcePolicies() {
        long live = live();
        long account = tableId("sales", "account");
        JsonNode first = copy(Map.of("sourceTableId", account, "rowLimit", 2));
        assertThat(first.get("status").asString()).as(first.toString()).isEqualTo("SUCCEEDED");
        assertThat(first.get("rowsLoaded").asLong()).isEqualTo(2);
        long copyId = first.get("connectionId").asLong();
        JsonNode view = body(get(admin, "/api/connections/" + live + "/copy"), 200);
        assertThat(view.get("copyConnectionId").asLong()).isEqualTo(copyId);
        String copyKey = view.get("copyConnectionKey").asString();
        JsonNode copied = view.get("tables").get(0);
        assertThat(copied.get("tableName").asString()).isEqualTo("account");
        assertThat(copied.get("sourceSchema").asString()).isEqualTo("sales");
        assertThat(copied.get("truncated").asBoolean()).isTrue();
        assertThat(copied.get("rowLimit").asLong()).isEqualTo(2);
        assertThat(copied.get("sizeBytes").asLong()).isPositive();
        assertThat(view.get("limits").get("maxTotalMb").asLong()).isEqualTo(1024);
        JsonNode connection = body(get(admin, "/api/connections/" + copyId), 200);
        assertThat(connection.get("type").asString()).isEqualTo("DATABASE_COPY");

        JsonNode again = copy(Map.of("sourceTableId", account, "schedule", Map.of("frequency", "DAILY",
                "time", "03:00")));
        assertThat(again.get("rowsLoaded").asLong()).as("the default row limit covers the table").isEqualTo(5);
        JsonNode table = body(get(admin, "/api/connections/" + copyId + "/tables/account"), 200);
        assertThat(table.get("sourceKind").asString()).isEqualTo("DATABASE");
        assertThat(table.get("schedule").get("frequency").asString()).isEqualTo("DAILY");
        assertThat(table.get("columns")).extracting(c -> c.get("name").asString() + ":" + c.get("type").asString())
                .containsExactly("id:INTEGER", "region:TEXT", "branch_id:INTEGER", "account_number:TEXT",
                        "balance:NUMBER");
        long copyTable = tableOf(copyKey, "conn_" + copyKey, "account");
        assertThat(table.get("catalogTableId").asLong()).isEqualTo(copyTable);
        assertThat(body(get(admin, "/api/connections/" + live + "/copy"), 200).get("tables").get(0)
                .get("truncated").asBoolean()).isFalse();

        // The source table's policies hold on the copy, and a policy on the copy itself adds to them.
        long region = attribute(unique("region"));
        rowPolicy("sales", "account", "region", region);
        columnPolicy("sales", "account", "account_number", "MASK_LAST4");
        id(post(admin, "/api/access/column-policies", Map.of("tableId", copyTable, "column", "balance",
                "action", "MASK_FULL")), 201);
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        setValues(userId(analyst), region, List.of("NORTH"));
        JsonNode preview = body(get(analyst, "/api/catalog/tables/" + copyTable + "/preview"), 200);
        assertThat(preview.get("rows")).hasSize(3);
        assertThat(preview.get("rowFilters").get(0).get("column").asString()).isEqualTo("region");
        assertThat(preview.toString()).doesNotContain("1111222233334444").doesNotContain("SOUTH")
                .doesNotContain("100.00");
        assertThat(body(get(admin, "/api/catalog/tables/" + copyTable + "/preview"), 200).get("rows"))
                .as("administrators are exempt from the source's row policy").hasSize(5);
        MockHttpSession nobody = member("VIEWER", "ANALYST");
        assertThat(body(get(nobody, "/api/catalog/tables/" + copyTable + "/preview"), 200).get("noRows")
                .asBoolean()).isTrue();

        // Copies join imported files: one dataset over the copy and a CSV table.
        JsonNode files = createConnection("CSV", unique("Regions"), Map.of(), null);
        long filesId = files.get("id").asLong();
        JsonNode uploaded = body(mvc.post().uri("/api/connections/" + filesId + "/files").multipart()
                .file(new MockMultipartFile("file", "regions.csv", "text/csv",
                        "region,label\nNORTH,North region\nSOUTH,South region\n".getBytes(StandardCharsets.UTF_8)))
                .session(admin).with(csrf()).exchange(), 201);
        JsonNode loaded = body(post(admin, "/api/connections/" + filesId + "/files/"
                + uploaded.get("uploadId").asString() + "/import", Map.of("tableName", "regions")), 202);
        assertThat(finished(filesId, loaded.get("id").asLong()).get("status").asString()).isEqualTo("SUCCEEDED");
        String filesKey = files.get("key").asString();
        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Mixed"), "tables",
                List.of(Map.of("alias", "account", "tableId", copyTable),
                        Map.of("alias", "regions", "tableId", tableOf(filesKey, "conn_" + filesKey, "regions"),
                                "parentAlias", "account", "joinType", "LEFT", "cardinality", "MANY_TO_ONE",
                                "joinColumns", List.of(Map.of("parentColumn", "region",
                                        "childColumn", "region"))))));
        assertThat(post(admin, "/api/datasets/" + dataset + "/publish",
                Map.of("acknowledgeUnverifiedJoins", true))).hasStatus(204);
        Map<String, Object> byLabel = q(dataset, List.of(dim("label")), List.of(ROW_COUNT), List.of());
        byLabel.put("sort", List.of(Map.of("field", "label", "direction", "ASC")));
        assertThat(plainRows(query(admin, byLabel))).containsExactly(List.of("North region", "3"),
                List.of("South region", "2"));
        assertThat(plainRows(query(analyst, byLabel))).containsExactly(List.of("North region", "3"));
        assertThat(post(admin, "/api/datasets", Map.of("workspaceId", workspace, "name", unique("Bad"), "tables",
                List.of(Map.of("alias", "a", "tableId", account), Map.of("alias", "r", "tableId",
                        tableOf(filesKey, "conn_" + filesKey, "regions"), "parentAlias", "a", "joinType", "LEFT",
                        "cardinality", "MANY_TO_ONE", "joinColumns", List.of(Map.of("parentColumn", "region",
                                "childColumn", "region")))))))
                .as("live tables still do not mix with imports").hasStatus(400);

        // A scheduled refresh runs; a failing one tells the owner.
        platform.sql("update data_import_table set next_run_at = now() - interval '1 minute' where connection_id = ?")
                .param(copyId).update();
        testClock.set(java.time.Instant.now());
        scheduler.runDue();
        JsonNode runs = body(get(admin, "/api/connections/" + copyId + "/runs?table=account"), 200);
        assertThat(runs.get(0).get("trigger").asString()).isEqualTo("SCHEDULED");
        assertThat(runs.get(0).get("status").asString()).isEqualTo("SUCCEEDED");
        sourceFixture.execute("alter table sales.account rename to account_moved");
        try {
            JsonNode failed = body(post(admin, "/api/connections/" + copyId + "/tables/account/refresh", Map.of()),
                    202);
            JsonNode run = finished(copyId, failed.get("id").asLong());
            assertThat(run.get("status").asString()).isEqualTo("FAILED");
            assertThat(run.get("error").asString()).contains("could not be read");
        } finally {
            sourceFixture.execute("alter table sales.account_moved rename to account");
        }
        assertThat(platform.sql("select count(*) from feed_item where type = 'DATA_REFRESH_FAILED' and user_id = ? and title like '%account%'")
                .param(userId(admin)).query(Long.class).single()).isPositive();
        assertThat(plainRows(query(admin, q(dataset, List.of(), List.of(ROW_COUNT), List.of()))))
                .as("the last good copy stays").containsExactly(List.of("5"));

        assertThat(delete(admin, "/api/connections/" + copyId + "/tables/account")).as("a dataset uses it")
                .hasStatus(409);
        assertThat(delete(admin, "/api/connections/" + copyId + "/tables/account?force=true")).hasStatus(204);
        assertThat(body(get(admin, "/api/connections/" + live + "/copy"), 200).get("tables")).isEmpty();
        assertThat(platform.sql("select count(*) from data_copy_table").query(Long.class).single()).isZero();
    }

    @Test
    void copiesOutliveTheirSourceConnectionWithItsPolicies() {
        String database = "copy_fixture";
        String server = "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/";
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(postgres.getJdbcUrl(),
                postgres.getUsername(), postgres.getPassword()); java.sql.Statement s = c.createStatement()) {
            s.execute("drop database if exists " + database);
            s.execute("create database " + database);
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(server + database,
                postgres.getUsername(), postgres.getPassword()); java.sql.Statement s = c.createStatement()) {
            s.execute("""
                    create schema copy_src;
                    create table copy_src.account (id int primary key, region text);
                    insert into copy_src.account values (1, 'NORTH'), (2, 'SOUTH'), (3, 'SOUTH');""");
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        JsonNode created = createConnection("POSTGRESQL", unique("Second"), Map.of("host", postgres.getHost(),
                "port", postgres.getMappedPort(5432), "database", database,
                "username", postgres.getUsername(), "sslMode", "disable", "includeSchemas", List.of("copy_src")),
                Map.of("password", postgres.getPassword()));
        long liveId = created.get("id").asLong();
        String key = created.get("key").asString();
        scanNow(key);
        long source = tableOf(key, "copy_src", "account");
        JsonNode started = body(post(admin, "/api/connections/" + liveId + "/copy/tables",
                Map.of("sourceTableId", source)), 202);
        long copyId = started.get("connectionId").asLong();
        assertThat(finished(copyId, started.get("id").asLong()).get("status").asString()).isEqualTo("SUCCEEDED");
        String copyKey = body(get(admin, "/api/connections/" + copyId), 200).get("key").asString();
        long copied = tableOf(copyKey, "conn_" + copyKey, "account");
        long region = attribute(unique("region"));
        id(post(admin, "/api/access/row-policies", Map.of("tableId", source, "column", "region",
                "attributeId", region)), 201);
        MockHttpSession analyst = member("VIEWER", "ANALYST");
        setValues(userId(analyst), region, List.of("SOUTH"));

        assertThat(delete(admin, "/api/connections/" + liveId + "?force=true")).hasStatus(204);
        assertThat(body(get(analyst, "/api/catalog/tables/" + copied + "/preview"), 200).get("rows"))
                .as("the deleted source's row policy still holds on the copy").hasSize(2);
        JsonNode refresh = body(post(admin, "/api/connections/" + copyId + "/tables/account/refresh", Map.of()),
                202);
        assertThat(finished(copyId, refresh.get("id").asLong()).get("error").asString())
                .contains("source connection of this copy was deleted");
        assertThat(delete(admin, "/api/connections/" + copyId + "?force=true")).hasStatus(204);
    }

    @Autowired
    org.testcontainers.postgresql.PostgreSQLContainer postgres;

    @Test
    void onlyAdministratorsCopyCatalogedTablesOfLiveConnections() {
        long live = live();
        long customer = tableId("sales", "customer");
        assertThat(post(member(null, "BI_DEVELOPER"), "/api/connections/" + live + "/copy/tables",
                Map.of("sourceTableId", customer))).hasStatus(403);
        assertThat(get(member(null, "ANALYST"), "/api/connections/" + live + "/copy")).hasStatus(403);
        assertThat(post(admin, "/api/connections/" + live + "/copy/tables", Map.of())).hasStatus(400);
        assertThat(post(admin, "/api/connections/" + live + "/copy/tables", Map.of("sourceTableId", customer,
                "rowLimit", 0))).hasStatus(400);
        assertThat(post(admin, "/api/connections/" + live + "/copy/tables", Map.of("sourceTableId", customer,
                "rowLimit", 2_000_000))).hasStatus(400);
        assertThat(post(admin, "/api/connections/" + live + "/copy/tables", Map.of("sourceTableId", 999_999)))
                .hasStatus(404);
        assertThat(post(admin, "/api/connections/" + live + "/copy/tables", Map.of("sourceTableId", customer,
                "tableName", "Bad Name"))).hasStatus(400);
        JsonNode files = createConnection("CSV", unique("NotLive"), Map.of(), null);
        assertThat(detail(post(admin, "/api/connections/" + files.get("id").asLong() + "/copy/tables",
                Map.of("sourceTableId", customer)), 400)).contains("live database");
        assertThat(detail(post(admin, "/api/connections", Map.of("type", "DATABASE_COPY", "name", unique("x"),
                "config", Map.of())), 400)).contains("created by EasyBI");
        assertThat(body(get(admin, "/api/connections/types"), 200)).extracting(t -> t.get("type").asString())
                .doesNotContain("DATABASE_COPY").contains("POSTGRESQL");

        JsonNode run = copy(Map.of("sourceTableId", customer, "tableName", "people"));
        long copyId = run.get("connectionId").asLong();
        assertThat(run.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(detail(post(admin, "/api/connections/" + live + "/copy/tables", Map.of("sourceTableId",
                tableId("sales", "sales_order"), "tableName", "people")), 409)).contains("another table");
        assertThat(delete(admin, "/api/connections/" + copyId + "/tables/people")).hasStatus(204);
    }
}
