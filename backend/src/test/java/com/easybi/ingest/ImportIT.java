package com.easybi.ingest;

import com.easybi.ConnectionTestSupport;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/** CSV, Excel and REST API imports into the managed data store, end to end. */
class ImportIT extends ConnectionTestSupport {

    @Autowired
    RefreshScheduler scheduler;

    private HttpServer server;
    private final AtomicBoolean apiBroken = new AtomicBoolean();

    @BeforeEach
    void stubApi() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/api/orders", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            String query = exchange.getRequestURI().getQuery();
            int offset = query == null ? 0 : Integer.parseInt(query.replaceAll(".*offset=(\\d+).*", "$1"));
            int status = apiBroken.get() ? 500 : "Bearer tok-123".equals(auth) ? 200 : 401;
            String body = status != 200 ? "{}" : switch (offset) {
                case 0 -> """
                        {"data": [{"id": 1, "customer": {"name": "Ann"}, "amount": 10.5, "tags": ["a"]},
                                  {"id": 2, "customer": {"name": "Bob"}, "amount": 20}]}""";
                case 2 -> """
                        {"data": [{"id": 3, "customer": {"name": "Ann"}, "amount": 30},
                                  {"id": 4, "customer": {"name": "Cid"}, "amount": 40}]}""";
                case 4 -> "{\"data\": [{\"id\": 5, \"customer\": {\"name\": \"Bob\"}, \"amount\": 50}]}";
                default -> "{\"data\": []}";
            };
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopApi() {
        server.stop(0);
    }

    private MvcTestResult upload(MockHttpSession session, long connectionId, String name, byte[] content) {
        return mvc.post().uri("/api/connections/" + connectionId + "/files").multipart()
                .file(new MockMultipartFile("file", name, "application/octet-stream", content))
                .session(session).with(csrf()).exchange();
    }

    /** Waits for a run to finish and returns it. */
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

    private JsonNode importFile(long connectionId, String uploadId, Map<String, Object> request) {
        JsonNode run = body(post(admin, "/api/connections/" + connectionId + "/files/" + uploadId + "/import",
                request), 202);
        return finished(connectionId, run.get("id").asLong());
    }

    private static byte[] csv(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void csvFilesAreImportedReplacedAndQueried() {
        JsonNode connection = createConnection("CSV", unique("Files"), Map.of(), null);
        long id = connection.get("id").asLong();
        String key = connection.get("key").asString();
        String schema = "conn_" + key;

        JsonNode uploaded = body(upload(admin, id, "sales.csv", csv("""
                Order Date;Region;Amount;Paid
                15.01.2024;NORTH;1234,50;yes
                20.01.2024;SOUTH;70,00;no
                05.02.2024;NORTH;30;
                """)), 201);
        String uploadId = uploaded.get("uploadId").asString();
        assertThat(uploaded.get("fileName").asString()).isEqualTo("sales.csv");
        JsonNode preview = uploaded.get("preview");
        assertThat(preview.get("detected").get("delimiter").asString()).isEqualTo(";");
        assertThat(preview.get("rows")).hasSize(3);
        assertThat(preview.get("columns").get(0).get("name").asString()).isEqualTo("order_date");
        assertThat(preview.get("columns").get(0).get("type").asString()).isEqualTo("DATE");
        assertThat(preview.get("columns").get(2).get("type").asString()).as("comma decimals need the option")
                .isEqualTo("TEXT");
        JsonNode reparsed = body(post(admin, "/api/connections/" + id + "/files/" + uploadId + "/preview",
                Map.of("options", Map.of("decimalSeparator", ","))), 200);
        assertThat(reparsed.get("columns").get(2).get("type").asString()).isEqualTo("NUMBER");
        assertThat(reparsed.get("columns").get(3).get("type").asString()).isEqualTo("BOOLEAN");
        assertThat(reparsed.get("columns").get(3).get("nullable").asBoolean()).isTrue();

        MockHttpSession otherAdmin = member(null, "DATA_ADMIN");
        assertThat(post(otherAdmin, "/api/connections/" + id + "/files/" + uploadId + "/preview", Map.of()))
                .as("uploads belong to their user").hasStatus(404);

        JsonNode run = importFile(id, uploadId, Map.of("tableName", "sales", "options",
                Map.of("decimalSeparator", ","), "columns", List.of(Map.of("sourceName", "Region", "name",
                        "sales_region"))));
        assertThat(run.get("status").asString()).as(run.toString()).isEqualTo("SUCCEEDED");
        assertThat(run.get("rowsLoaded").asLong()).isEqualTo(3);
        assertThat(run.get("trigger").asString()).isEqualTo("UPLOAD");
        assertThat(post(admin, "/api/connections/" + id + "/files/" + uploadId + "/import",
                Map.of("tableName", "sales"))).as("the upload is gone once imported").hasStatus(404);

        JsonNode tables = body(get(admin, "/api/connections/" + id + "/tables"), 200);
        assertThat(tables).hasSize(1);
        assertThat(tables.get(0).get("rowCount").asLong()).isEqualTo(3);
        assertThat(tables.get(0).get("sourceName").asString()).isEqualTo("sales.csv");
        assertThat(tables.get(0).get("catalogTableId").asLong()).isEqualTo(tableOf(key, schema, "sales"));
        assertThat(tables.get(0).get("schedule").get("schedulable").asBoolean()).isFalse();

        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Imported"),
                "tables", List.of(Map.of("alias", "s", "tableId", tableOf(key, schema, "sales")))));
        Map<String, Object> byRegion = q(dataset, List.of(dim("sales_region")),
                List.of(Map.of("field", "amount", "aggregation", "SUM")), List.of());
        assertThat(plainRows(query(admin, byRegion))).containsExactly(List.of("NORTH", "1264.5"),
                List.of("SOUTH", "70"));
        assertThat(plainRows(query(admin, q(dataset, List.of(), List.of(ROW_COUNT), List.of(
                filter("paid", "EQ", true)))))).containsExactly(List.of("1"));

        // Uploading again replaces the table in one step.
        String second = body(upload(admin, id, "sales-2.csv", csv("Order Date;Region;Amount;Paid\n"
                + "01.03.2024;WEST;5,5;no\n")), 201).get("uploadId").asString();
        assertThat(importFile(id, second, Map.of("tableName", "sales", "options", Map.of("decimalSeparator", ","),
                "columns", List.of(Map.of("sourceName", "Region", "name", "sales_region")))).get("status")
                .asString()).isEqualTo("SUCCEEDED");
        assertThat(plainRows(query(admin, byRegion))).containsExactly(List.of("WEST", "5.5"));

        // A bad value fails the load and leaves the table as it was.
        String bad = body(upload(admin, id, "bad.csv", csv("Order Date;Region;Amount;Paid\n"
                + "01.03.2024;EAST;1;no\n02.03.2024;EAST;lots;no\n")), 201).get("uploadId").asString();
        JsonNode failed = importFile(id, bad, Map.of("tableName", "sales", "columns", List.of(
                Map.of("sourceName", "Region", "name", "sales_region"),
                Map.of("sourceName", "Amount", "type", "NUMBER"))));
        assertThat(failed.get("status").asString()).isEqualTo("FAILED");
        assertThat(failed.get("error").asString()).isEqualTo("Row 2, column amount: 'lots' is not a number");
        assertThat(plainRows(query(admin, byRegion))).containsExactly(List.of("WEST", "5.5"));
        assertThat(body(get(admin, "/api/connections/" + id + "/tables/sales"), 200).get("lastStatus").asString())
                .isEqualTo("FAILED");
        assertThat(body(get(admin, "/api/connections/" + id + "/runs"), 200)).hasSize(3);

        assertThat(put(admin, "/api/connections/" + id + "/tables/sales/schedule", Map.of("frequency", "DAILY",
                "time", "06:00"))).as("files are not refreshed").hasStatus(409);
        assertThat(post(admin, "/api/connections/" + id + "/tables/sales/refresh", Map.of())).hasStatus(409);
        assertThat(post(admin, "/api/connections/" + id + "/api-preview", Map.of())).hasStatus(400);
        assertThat(post(admin, "/api/connections/" + id + "/files/x/import", Map.of("tableName", "Bad Name")))
                .hasStatus(400);

        // Deleting the table: datasets block it unless forced.
        assertThat(delete(admin, "/api/connections/" + id + "/tables/sales")).hasStatus(409);
        assertThat(delete(admin, "/api/connections/" + id + "/tables/sales?force=true")).hasStatus(204);
        assertThat(body(get(admin, "/api/connections/" + id + "/tables"), 200)).isEmpty();
        assertThat(platform.sql("select status from bi_table where canonical_id = ?")
                .param(key + "/" + schema + "/sales").query(String.class).single()).isEqualTo("REMOVED");
        assertThat(countAudit("IMPORT_TABLE_DELETED", id)).isEqualTo(1);
        assertThat(delete(admin, "/api/connections/" + id + "?force=true")).hasStatus(204);
    }

    @Test
    void customSqlOnImportedDataRunsWithoutSuperuserRights() {
        JsonNode connection = createConnection("CSV", unique("Files"), Map.of(), null);
        long id = connection.get("id").asLong();
        String schema = "conn_" + connection.get("key").asString();
        String uploadId = body(upload(admin, id, "regions.csv", csv("""
                region,amount
                NORTH,10
                SOUTH,20
                """)), 201).get("uploadId").asString();
        assertThat(importFile(id, uploadId, Map.of("tableName", "regions")).get("status").asString())
                .isEqualTo("SUCCEEDED");

        // Queries of imported data run as the store's separate read account: imported tables are readable...
        Map<String, Object> request = new java.util.LinkedHashMap<>();
        request.put("connectionId", id);
        request.put("name", unique("big_regions"));
        request.put("sql", "select region, amount from " + schema + ".regions where amount > 15");
        assertThat(post(admin, "/api/virtual-tables", request)).hasStatus(201);

        // ...but nothing only a superuser may read (password hashes, server files).
        request.put("name", unique("roles"));
        request.put("sql", "select rolname, rolpassword from pg_authid");
        assertThat(post(admin, "/api/virtual-tables", request).getResponse().getStatus()).isBetween(400, 499);
        request.put("name", unique("passwd"));
        request.put("sql", "select pg_read_file('/etc/passwd') as f");
        assertThat(post(admin, "/api/virtual-tables", request).getResponse().getStatus()).isBetween(400, 499);
    }

    private static byte[] workbook() throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.createSheet("Cover").createRow(0).createCell(0).setCellValue("Quarterly figures");
            Sheet data = wb.createSheet("Data");
            Row h = data.createRow(0);
            h.createCell(0).setCellValue("Product");
            h.createCell(1).setCellValue("Units");
            for (int i = 1; i <= 3; i++) {
                Row r = data.createRow(i);
                r.createCell(0).setCellValue("P" + i);
                r.createCell(1).setCellValue(i * 10);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    @Test
    void excelSheetsAreImported() throws IOException {
        JsonNode connection = createConnection("EXCEL", unique("Sheets"), Map.of(), null);
        long id = connection.get("id").asLong();
        JsonNode uploaded = body(upload(admin, id, "figures.xlsx", workbook()), 201);
        assertThat(uploaded.get("sheets").toString()).isEqualTo("[\"Cover\",\"Data\"]");
        String uploadId = uploaded.get("uploadId").asString();
        JsonNode preview = body(post(admin, "/api/connections/" + id + "/files/" + uploadId + "/preview",
                Map.of("options", Map.of("sheet", "Data", "range", "A1:B3"))), 200);
        assertThat(preview.get("rows")).hasSize(2);
        assertThat(preview.get("columns").get(1).get("type").asString()).isEqualTo("INTEGER");
        JsonNode run = importFile(id, uploadId, Map.of("tableName", "units", "options", Map.of("sheet", "Data")));
        assertThat(run.get("status").asString()).as(run.toString()).isEqualTo("SUCCEEDED");
        assertThat(run.get("rowsLoaded").asLong()).isEqualTo(3);

        byte[] xls = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 0, 0, 0, 0};
        assertThat(detail(upload(admin, id, "old.xls", xls), 400)).contains(".xlsx");
        assertThat(detail(upload(admin, createConnection("CSV", unique("C"), Map.of(), null).get("id").asLong(),
                "empty.csv", new byte[0]), 400)).contains("empty");
        MockHttpSession analyst = member(null, "ANALYST");
        assertThat(upload(analyst, id, "figures.xlsx", workbook())).hasStatus(403);
    }

    @Test
    void apiConnectionTestsCheckTheCredentials() {
        String base = "http://localhost:" + server.getAddress().getPort() + "/api/orders";
        JsonNode connection = createConnection("REST_API", unique("Shop API"), Map.of("baseUrl", base,
                "authType", "BEARER"), Map.of("token", "tok-123"));
        long id = connection.get("id").asLong();
        assertThat(connection.toString()).doesNotContain("tok-123");
        assertThat(connection.get("secretsSet").get("token").asBoolean()).isTrue();
        JsonNode ok = body(post(admin, "/api/connections/" + id + "/test", Map.of()), 200);
        assertThat(ok.get("ok").asBoolean()).as(ok.toString()).isTrue();
        assertThat(put(admin, "/api/connections/" + id, Map.of("secrets", Map.of("token", "wrong-token"))))
                .hasStatus(200);
        JsonNode denied = body(post(admin, "/api/connections/" + id + "/test", Map.of()), 200);
        assertThat(denied.get("ok").asBoolean()).isFalse();
        assertThat(denied.get("message").asString()).contains("HTTP 401");
        assertThat(denied.toString()).doesNotContain("wrong-token");
    }

    @Test
    void apiImportsPaginateAndRefresh() {
        String base = "http://localhost:" + server.getAddress().getPort() + "/api";
        JsonNode connection = createConnection("REST_API", unique("Orders API"), Map.of("baseUrl", base,
                "authType", "BEARER"), Map.of("token", "tok-123"));
        long id = connection.get("id").asLong();
        String key = connection.get("key").asString();
        Map<String, Object> request = Map.of("path", "orders", "recordsPath", "$.data", "pagination",
                "OFFSET_LIMIT", "pageSize", 2);

        JsonNode preview = body(post(admin, "/api/connections/" + id + "/api-preview", Map.of("request", request)),
                200);
        assertThat(preview.get("columns").toString()).contains("\"name\":\"customer_name\"")
                .contains("\"sourceName\":\"customer.name\"");
        assertThat(preview.get("rows")).hasSize(2);

        JsonNode started = body(post(admin, "/api/connections/" + id + "/api-import", Map.of("tableName", "orders",
                "request", request, "schedule", Map.of("frequency", "DAILY", "time", "06:00"))), 202);
        JsonNode run = finished(id, started.get("id").asLong());
        assertThat(run.get("status").asString()).as(run.toString()).isEqualTo("SUCCEEDED");
        assertThat(run.get("rowsLoaded").asLong()).isEqualTo(5);

        long dataset = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Api"),
                "tables", List.of(Map.of("alias", "o", "tableId", tableOf(key, "conn_" + key, "orders")))));
        assertThat(plainRows(query(admin, q(dataset, List.of(dim("customer_name")),
                List.of(Map.of("field", "amount", "aggregation", "SUM")), List.of())))).containsExactly(
                List.of("Ann", "40.5"), List.of("Bob", "70"), List.of("Cid", "40"));

        JsonNode schedule = body(get(admin, "/api/connections/" + id + "/tables/orders/schedule"), 200);
        assertThat(schedule.get("frequency").asString()).isEqualTo("DAILY");
        assertThat(schedule.get("schedulable").asBoolean()).isTrue();
        Instant next = Instant.parse(schedule.get("nextRunAt").asString().replace("+00:00", "Z"));

        JsonNode manual = body(post(admin, "/api/connections/" + id + "/tables/orders/refresh", Map.of()), 202);
        assertThat(finished(id, manual.get("id").asLong()).get("status").asString()).isEqualTo("SUCCEEDED");

        // A scheduled refresh that fails tells the owner in the feed, without the token.
        apiBroken.set(true);
        testClock.set(next.plusSeconds(60));
        assertThat(scheduler.runDue()).isEqualTo(1);
        JsonNode runs = body(get(admin, "/api/connections/" + id + "/runs?table=orders"), 200);
        assertThat(runs.get(0).get("trigger").asString()).isEqualTo("SCHEDULED");
        assertThat(runs.get(0).get("status").asString()).isEqualTo("FAILED");
        assertThat(runs.get(0).get("error").asString()).isEqualTo("The API answered HTTP 500");
        assertThat(platform.sql("select count(*) from feed_item where type = 'DATA_REFRESH_FAILED' "
                + "and user_id = ? and body like ?").params(userId(admin), "%HTTP 500%").query(Long.class).single())
                .isEqualTo(1);
        assertThat(scheduler.runDue()).as("the next run moved to tomorrow").isZero();
        assertThat(plainRows(query(admin, q(dataset, List.of(), List.of(ROW_COUNT), List.of()))))
                .as("the old data stays").containsExactly(List.of("5"));
        apiBroken.set(false);

        assertThat(body(put(admin, "/api/connections/" + id + "/tables/orders/schedule",
                Map.of("frequency", "MANUAL")), 200).get("nextRunAt").isNull()).isTrue();
        String all = body(get(admin, "/api/connections/" + id + "/tables"), 200).toString()
                + body(get(admin, "/api/connections/" + id), 200) + runs;
        assertThat(all).doesNotContain("tok-123");
        assertThat(countAudit("IMPORT_SCHEDULE_CHANGED", id)).isEqualTo(1);
    }

    @Test
    void apiHostsOnPrivateNetworksAreRefused() {
        JsonNode connection = createConnection("REST_API", unique("Metadata"), Map.of("baseUrl",
                "http://169.254.169.254/latest"), null);
        long id = connection.get("id").asLong();
        JsonNode test = body(post(admin, "/api/connections/" + id + "/test", Map.of()), 200);
        assertThat(test.get("ok").asBoolean()).isFalse();
        assertThat(test.get("message").asString()).contains("private or local network");
        assertThat(detail(post(admin, "/api/connections/" + id + "/api-preview", Map.of("request", Map.of())), 400))
                .contains("private or local network");
        assertThat(post(admin, "/api/connections", Map.of("type", "REST_API", "name", unique("Ftp"), "config",
                Map.of("baseUrl", "ftp://example.com")))).hasStatus(400);
    }
}
