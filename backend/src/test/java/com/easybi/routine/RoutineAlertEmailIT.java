package com.easybi.routine;

import com.easybi.mail.MailTestSupport;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Alert emails: each recipient's condition on their own data, skips told to the owner, validation. */
class RoutineAlertEmailIT extends MailTestSupport {

    @AfterEach
    void removeRoutines() {
        platform.sql("delete from routine").update();
    }

    private long balanceKpi() {
        long ds = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Accounts"), "tables",
                List.of(Map.of("alias", "account", "tableId", tableId("sales", "account")))));
        Map<String, Object> body = new HashMap<>();
        body.put("workspaceId", workspace);
        body.put("name", unique("Total balance"));
        body.put("datasetId", ds);
        body.put("visual", Map.of("type", "KPI", "options", Map.of()));
        body.put("query", Map.of("measures", List.of(Map.of("field", "balance", "aggregation", "SUM"))));
        return publishedReport(body);
    }

    private static Map<String, Object> alert(long report, List<Long> recipients, Boolean email) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", "Balance watch");
        body.put("reportId", report);
        body.put("schedule", Map.of("frequency", "DAILY", "time", "07:00", "timezone", "UTC"));
        body.put("condition", Map.of("measure", "balance__sum", "operator", "GT", "threshold", 700));
        body.put("email", email);
        body.put("recipientIds", recipients);
        return body;
    }

    @Test
    void eachRecipientIsAlertedOnTheirOwnData() throws Exception {
        useTestSmtp();
        long report = balanceKpi();
        long region = attribute(unique("region"));
        rowPolicy("sales", "account", "region", region);
        MockHttpSession north = member("VIEWER", "ANALYST");
        MockHttpSession south = member("VIEWER", "ANALYST");
        MockHttpSession leaving = member("VIEWER", "ANALYST");
        long northId = withEmail(north, "north@easybi.test");
        long southId = withEmail(south, "south@easybi.test");
        long leavingId = withEmail(leaving, "leaving@easybi.test");
        long adminId = withEmail(admin, "admin@easybi.test");
        setValues(northId, region, List.of("NORTH"));
        setValues(southId, region, List.of("SOUTH"));
        setValues(leavingId, region, List.of("SOUTH"));

        JsonNode created = body(post(admin, "/api/routines",
                alert(report, List.of(adminId, northId, southId, leavingId), true)), 201);
        long id = created.get("id").asLong();
        assertThat(created.get("email").asBoolean()).isTrue();
        assertThat(created.get("recipients")).hasSize(4);
        assertThat(created.toString()).doesNotContain("@easybi.test");
        assertThat(delete(admin, "/api/workspaces/" + workspace + "/members/" + leavingId)).hasStatus(204);

        JsonNode run = body(post(admin, "/api/routines/" + id + "/run", Map.of()), 200);
        assertThat(run.get("conditionMet").asBoolean()).isTrue();
        assertThat(run.get("emailsSent").asInt()).isEqualTo(2);
        assertThat(run.get("emailNote").asString()).startsWith("2 emailed, 1 not alerted")
                .contains("1 skipped").contains("cannot read the report");
        assertThat(to("north@easybi.test")).as("600 is not above 700 on north's data").isEmpty();
        assertThat(to("leaving@easybi.test")).isEmpty();
        assertThat(to("south@easybi.test")).hasSize(1);
        assertThat(to("south@easybi.test").getFirst().getSubject()).isEqualTo("Balance watch: Balance is 900");
        assertThat(body(to("south@easybi.test").getFirst())).contains("900").doesNotContain("1,500")
                .doesNotContain("1500");
        assertThat(to("admin@easybi.test").getFirst().getSubject()).contains("1,500");
        assertThat(platform.sql("select count(*) from feed_item where user_id = ? and routine_id = ? "
                + "and type = 'DELIVERY_FAILED'").params(adminId, id).query(Long.class).single()).isEqualTo(1);
        assertThat(platform.sql("select last_value from routine_recipient where routine_id = ? and user_id = ?")
                .params(id, northId).query(Double.class).single()).isEqualTo(600d);

        JsonNode runs = body(get(admin, "/api/routines/" + id + "/runs"), 200);
        assertThat(runs.get(0).get("emailsSent").asInt()).isEqualTo(2);

        // Email off: the run still posts to the feed, and notes that nobody was emailed.
        platform.sql("delete from mail_setting").update();
        JsonNode off = body(post(admin, "/api/routines/" + id + "/run", Map.of()), 200);
        assertThat(off.get("status").asString()).isEqualTo("SUCCESS");
        assertThat(off.get("emailsSent").asInt()).isZero();
        assertThat(off.get("emailNote").asString()).startsWith("Email is off");
    }

    @Test
    void alertEmailsAreValidated() {
        long report = balanceKpi();
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        long viewerId = userId(viewer);
        long adminId = userId(admin);
        Map<String, Object> noCondition = alert(report, null, true);
        noCondition.remove("condition");
        assertThat(detail(post(viewer, "/api/routines", noCondition), 400)).contains("need a condition");
        assertThat(detail(post(viewer, "/api/routines", alert(report, List.of(viewerId, adminId), true)), 403))
                .contains("subscribe yourself");
        long outsiderId = userId(member(null, "VIEWER"));
        assertThat(detail(post(admin, "/api/routines", alert(report, List.of(outsiderId), true)), 400))
                .contains("cannot receive it");

        JsonNode own = body(post(viewer, "/api/routines", alert(report, null, true)), 201);
        assertThat(own.get("recipients")).hasSize(1);
        assertThat(own.get("recipients").get(0).get("userId").asLong()).isEqualTo(viewerId);
        assertThat(own.get("recipients").get(0).get("hasEmail").asBoolean()).isFalse();
        JsonNode plain = body(post(viewer, "/api/routines", alert(report, null, null)), 201);
        assertThat(plain.get("email").asBoolean()).isFalse();
    }
}
