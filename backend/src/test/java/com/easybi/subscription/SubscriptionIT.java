package com.easybi.subscription;

import com.easybi.export.XlsxTestSupport;
import com.easybi.mail.MailTestSupport;
import jakarta.mail.internet.MimeMessage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Subscriptions: each recipient's own data, skips and failures told to the owner, permissions, the scheduler. */
class SubscriptionIT extends MailTestSupport {

    @Autowired
    SubscriptionRunner runner;

    @AfterEach
    void removeSubscriptions() {
        platform.sql("delete from subscription").update();
    }

    private long regionReport() {
        long ds = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Accounts"), "tables",
                List.of(Map.of("alias", "account", "tableId", tableId("sales", "account")))));
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Balances"));
        body.put("datasetId", ds);
        body.put("visual", Map.of("type", "TABLE", "options", Map.of()));
        body.put("query", Map.of("dimensions", List.of(Map.of("field", "region")),
                "measures", List.of(Map.of("field", "balance", "aggregation", "SUM")),
                "sort", List.of(Map.of("field", "region", "direction", "ASC"))));
        return publishedReport(body);
    }

    private static Map<String, Object> request(long report, List<Long> recipients, Map<String, Object> schedule) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", "Balances by region");
        body.put("itemType", "REPORT");
        body.put("itemId", report);
        body.put("schedule", schedule);
        body.put("recipientIds", recipients);
        body.put("attachExcel", true);
        return body;
    }

    private static Map<String, Object> daily() {
        return Map.of("frequency", "DAILY", "time", "07:00", "timezone", "UTC");
    }

    private long feedItems(long userId, long report, String titlePart) {
        return platform.sql("select count(*) from feed_item where user_id = ? and report_id = ? "
                + "and type = 'DELIVERY_FAILED' and title like ?").params(userId, report, "%" + titlePart + "%")
                .query(Long.class).single();
    }

    private static List<String> dataRows(byte[] xlsx) throws Exception {
        DataFormatter formatter = new DataFormatter();
        List<String> rows = new ArrayList<>();
        try (XSSFWorkbook book = XlsxTestSupport.read(xlsx)) {
            book.getSheetAt(1).forEach(row -> rows.add(formatter.formatCellValue(row.getCell(0))));
        }
        return rows;
    }

    @Test
    void everyRecipientGetsTheirOwnData() throws Exception {
        useTestSmtp();
        long report = regionReport();
        long region = attribute(unique("region"));
        rowPolicy("sales", "account", "region", region);
        MockHttpSession north = member("VIEWER", "ANALYST");
        MockHttpSession south = member("VIEWER", "ANALYST");
        long northId = withEmail(north, "north@easybi.test");
        long southId = withEmail(south, "south@easybi.test");
        long adminId = withEmail(admin, "admin@easybi.test");
        setValues(northId, region, List.of("NORTH"));
        setValues(southId, region, List.of("SOUTH"));
        long outsiderId = userId(member(null, "ANALYST"));

        assertThat(detail(post(admin, "/api/subscriptions", request(report, List.of(adminId, outsiderId), daily())),
                400)).contains("cannot receive it").contains("cannot open this report");
        assertThat(detail(post(admin, "/api/subscriptions", request(report, List.of(adminId),
                Map.of("frequency", "MONTHLY", "time", "07:00"))), 400)).contains("dayOfMonth");

        JsonNode created = body(post(admin, "/api/subscriptions",
                request(report, List.of(adminId, northId, southId), daily())), 201);
        long id = created.get("id").asLong();
        assertThat(created.get("recipients")).hasSize(3);
        assertThat(created.get("recipients").get(0).get("hasEmail").asBoolean()).isTrue();
        assertThat(created.get("nextRunAt").isNull()).isFalse();
        assertThat(created.toString()).doesNotContain("@easybi.test");

        JsonNode run = body(post(admin, "/api/subscriptions/" + id + "/send", Map.of()), 200);
        assertThat(run.get("status").asString()).isEqualTo("SUCCESS");
        assertThat(run.get("sent").asInt()).isEqualTo(3);
        assertThat(run.get("trigger").asString()).isEqualTo("MANUAL");

        MimeMessage toNorth = to("north@easybi.test").getFirst();
        assertThat(toNorth.getSubject()).isEqualTo("Balances by region");
        assertThat(body(toNorth)).contains("NORTH").doesNotContain("SOUTH");
        assertThat(attachments(toNorth)).hasSize(1);
        assertThat(dataRows(attachments(toNorth).getFirst())).containsExactly("Region", "NORTH");
        assertThat(body(to("south@easybi.test").getFirst())).contains("SOUTH").doesNotContain("NORTH");
        assertThat(dataRows(attachments(to("admin@easybi.test").getFirst()).getFirst()))
                .containsExactly("Region", "NORTH", "SOUTH");

        // Recipients see the subscription and can leave it, but cannot change or send it.
        JsonNode listed = body(get(north, "/api/subscriptions"), 200);
        assertThat(listed).anySatisfy(s -> {
            assertThat(s.get("id").asLong()).isEqualTo(id);
            assertThat(s.get("owned").asBoolean()).isFalse();
        });
        assertThat(post(north, "/api/subscriptions/" + id + "/send", Map.of())).hasStatus(404);
        assertThat(put(north, "/api/subscriptions/" + id, request(report, List.of(northId), daily()))).hasStatus(404);
        assertThat(delete(north, "/api/subscriptions/" + id + "/recipients/me")).hasStatus(204);
        assertThat(get(north, "/api/subscriptions/" + id)).hasStatus(404);
        assertThat(body(get(admin, "/api/subscriptions/" + id), 200).get("recipients")).hasSize(2);

        assertThat(body(get(admin, "/api/subscriptions/" + id + "/runs"), 200)).hasSize(1);
        assertThat(countAudit("SUBSCRIPTION_SENT", id)).isEqualTo(1);
        assertThat(countAudit("REPORT_EXPORTED", report)).as("one attachment per recipient").isEqualTo(3);
    }

    @Test
    void recipientsWhoCannotReceiveItAreSkippedAndTheOwnerIsTold() {
        useTestSmtp();
        long report = regionReport();
        long adminId = withEmail(admin, "admin@easybi.test");
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        long viewerId = userId(viewer);
        MockHttpSession leaving = member("VIEWER", "VIEWER");
        long leavingId = withEmail(leaving, "leaving@easybi.test");
        long id = id(post(admin, "/api/subscriptions", request(report, List.of(adminId, viewerId, leavingId),
                daily())), 201);
        assertThat(delete(admin, "/api/workspaces/" + workspace + "/members/" + leavingId)).hasStatus(204);

        JsonNode run = body(post(admin, "/api/subscriptions/" + id + "/send", Map.of()), 200);
        assertThat(run.get("status").asString()).isEqualTo("PARTIAL");
        assertThat(run.get("sent").asInt()).isEqualTo(1);
        Map<Long, JsonNode> deliveries = new HashMap<>();
        run.get("deliveries").forEach(d -> deliveries.put(d.get("userId").asLong(), d));
        assertThat(deliveries.get(viewerId).get("reason").asString()).isEqualTo("No email address is known");
        assertThat(deliveries.get(leavingId).get("status").asString()).isEqualTo("SKIPPED");
        assertThat(deliveries.get(leavingId).get("reason").asString()).isEqualTo("Cannot open the report any more");
        assertThat(to("leaving@easybi.test")).isEmpty();
        assertThat(to("admin@easybi.test")).hasSize(1);
        assertThat(feedItems(adminId, report, "did not reach everyone")).isEqualTo(1);

        // Email off: nobody gets it, the run fails and the owner is told.
        platform.sql("delete from mail_setting").update();
        JsonNode off = body(post(admin, "/api/subscriptions/" + id + "/send", Map.of()), 200);
        assertThat(off.get("status").asString()).isEqualTo("FAILED");
        assertThat(off.get("error").asString()).startsWith("Email is off");
        assertThat(feedItems(adminId, report, "failed")).isEqualTo(1);

        // A viewer can subscribe only themselves; only the owner pauses, resumes and deletes.
        assertThat(detail(post(viewer, "/api/subscriptions", request(report, List.of(viewerId, adminId), daily())),
                403)).contains("subscribe yourself");
        long own = id(post(viewer, "/api/subscriptions", request(report, null, daily())), 201);
        assertThat(body(get(viewer, "/api/subscriptions/" + own), 200).get("recipients").get(0).get("userId")
                .asLong()).isEqualTo(viewerId);
        assertThat(post(admin, "/api/subscriptions/" + own + "/pause", Map.of())).hasStatus(404);
        JsonNode paused = body(post(viewer, "/api/subscriptions/" + own + "/pause", Map.of()), 200);
        assertThat(paused.get("enabled").asBoolean()).isFalse();
        assertThat(paused.get("nextRunAt").isNull()).isTrue();
        JsonNode resumed = body(post(viewer, "/api/subscriptions/" + own + "/resume", Map.of()), 200);
        assertThat(resumed.get("enabled").asBoolean()).isTrue();
        assertThat(resumed.get("nextRunAt").isNull()).isFalse();
        assertThat(detail(put(viewer, "/api/subscriptions/" + own, Map.of("itemType", "DASHBOARD", "itemId", 1,
                "schedule", daily())), 400)).contains("cannot move");
        assertThat(delete(admin, "/api/subscriptions/" + own)).hasStatus(404);
        assertThat(delete(viewer, "/api/subscriptions/" + own)).hasStatus(204);
        assertThat(get(viewer, "/api/subscriptions/" + own)).hasStatus(404);
        assertThat(countAudit("SUBSCRIPTION_DELETED", own)).isEqualTo(1);
    }

    @Test
    void theSchedulerSendsWhenDueAndPausesAfterRepeatedFailures() {
        useTestSmtp();
        long report = regionReport();
        long adminId = withEmail(admin, "admin@easybi.test");
        at("2026-03-02T06:00:00Z");
        JsonNode created = body(post(admin, "/api/subscriptions", request(report, List.of(adminId), daily())), 201);
        long id = created.get("id").asLong();
        assertThat(created.get("nextRunAt").asString()).startsWith("2026-03-02T07:00");

        runner.runDue();
        assertThat(to("admin@easybi.test")).as("not due yet").isEmpty();
        at("2026-03-02T07:00:30Z");
        runner.runDue();
        assertThat(to("admin@easybi.test")).hasSize(1);
        JsonNode runs = body(get(admin, "/api/subscriptions/" + id + "/runs"), 200);
        assertThat(runs).hasSize(1);
        assertThat(runs.get(0).get("trigger").asString()).isEqualTo("SCHEDULED");
        assertThat(body(get(admin, "/api/subscriptions/" + id), 200).get("nextRunAt").asString())
                .startsWith("2026-03-03T07:00");

        platform.sql("delete from mail_setting").update();
        for (int day = 3; day <= 7; day++) {
            at("2026-03-0" + day + "T07:00:30Z");
            runner.runDue();
        }
        JsonNode after = body(get(admin, "/api/subscriptions/" + id), 200);
        assertThat(after.get("enabled").asBoolean()).isFalse();
        assertThat(after.get("consecutiveFailures").asInt()).isEqualTo(5);
        assertThat(after.get("lastStatus").asString()).isEqualTo("FAILED");
        assertThat(feedItems(adminId, report, "was paused")).isEqualTo(1);
        at("2026-03-09T07:00:30Z");
        runner.runDue();
        assertThat(body(get(admin, "/api/subscriptions/" + id + "/runs?limit=100"), 200)).hasSize(6);
        assertThat(get(admin, "/api/subscriptions/" + id + "/runs?limit=0")).hasStatus(400);
    }

    @Test
    void aUserHasAtMostTheConfiguredNumberOfSubscriptions() {
        long report = regionReport();
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        for (int i = 0; i < 20; i++) {
            assertThat(post(viewer, "/api/subscriptions", request(report, null, daily()))).hasStatus(201);
        }
        assertThat(detail(post(viewer, "/api/subscriptions", request(report, null, daily())), 409))
                .contains("at most 20");
        MockHttpSession outsider = member(null, "VIEWER");
        assertThat(post(outsider, "/api/subscriptions", request(report, null, daily()))).hasStatus(404);
    }
}
