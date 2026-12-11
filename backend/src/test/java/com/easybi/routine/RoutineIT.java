package com.easybi.routine;

import com.easybi.SemanticTestSupport;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Routines: CRUD and validation, owner-only access, runs, alerts and digests, the scheduler and auto-disable. */
class RoutineIT extends SemanticTestSupport {

    @Autowired
    RoutineRunner runner;

    @Autowired
    TransactionTemplate tx;

    @AfterEach
    void noRoutinesLeftForOtherTests() {
        platform.sql("delete from routine").update();
    }

    private static Map<String, Object> routine(long reportId, Map<String, Object> schedule,
                                               Map<String, Object> condition) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", "Revenue watch");
        body.put("reportId", reportId);
        body.put("schedule", schedule);
        if (condition != null) {
            body.put("condition", condition);
        }
        return body;
    }

    private static Map<String, Object> daily(String time) {
        return Map.of("frequency", "DAILY", "time", time, "timezone", "UTC");
    }

    private List<JsonNode> feed(MockHttpSession session) {
        List<JsonNode> items = new java.util.ArrayList<>();
        body(get(session, "/api/feed?limit=100"), 200).get("items").forEach(items::add);
        return items;
    }

    @Test
    void ownersCreateValidateAndManageTheirRoutines() {
        at("2024-03-10T06:00:00Z");
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long kpi = publishedReport(revenueKpi(ds, unique("Revenue")));
        long draft = id(post(admin, "/api/reports", revenueKpi(ds, unique("Draft"))), 201);
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        MockHttpSession other = member("VIEWER", "VIEWER");

        JsonNode created = body(post(viewer, "/api/routines", routine(kpi, daily("07:30"),
                Map.of("measure", "total_amount__sum", "operator", "GT", "threshold", 100))), 201);
        long id = created.get("id").asLong();
        assertThat(created.get("name").asString()).isEqualTo("Revenue watch");
        assertThat(created.get("reportId").asLong()).isEqualTo(kpi);
        assertThat(created.get("workspaceId").asLong()).isEqualTo(workspace);
        assertThat(created.get("reportName").asString()).startsWith("Revenue");
        assertThat(created.get("schedule").get("frequency").asString()).isEqualTo("DAILY");
        assertThat(created.get("schedule").get("time").asString()).isEqualTo("07:30");
        assertThat(created.get("schedule").get("timezone").asString()).isEqualTo("UTC");
        assertThat(created.get("schedule").get("dayOfWeek").isNull()).isTrue();
        assertThat(created.get("condition").get("operator").asString()).isEqualTo("GT");
        assertThat(created.get("condition").get("threshold").asInt()).isEqualTo(100);
        assertThat(created.get("enabled").asBoolean()).isTrue();
        assertThat(created.get("nextRunAt").asString()).startsWith("2024-03-10T07:30");
        assertThat(created.get("consecutiveFailures").asInt()).isZero();
        assertThat(countAudit("ROUTINE_CREATED", id)).isEqualTo(1);

        assertThat(body(get(viewer, "/api/routines"), 200)).hasSize(1);
        assertThat(body(get(other, "/api/routines"), 200)).isEmpty();
        assertThat(get(other, "/api/routines/" + id)).hasStatus(404);
        assertThat(get(admin, "/api/routines/" + id)).as("administrators too").hasStatus(404);
        assertThat(put(other, "/api/routines/" + id, routine(kpi, daily("08:00"), null))).hasStatus(404);
        assertThat(delete(admin, "/api/routines/" + id)).hasStatus(404);
        assertThat(post(other, "/api/routines/" + id + "/run", Map.of())).hasStatus(404);
        assertThat(get(other, "/api/routines/" + id + "/runs")).hasStatus(404);

        // Validation.
        assertThat(post(viewer, "/api/routines", routine(draft, daily("07:00"), null))).as("unreadable report")
                .hasStatus(404);
        assertThat(detail(post(viewer, "/api/routines", routine(kpi, daily("24:00"), null)), 400))
                .contains("HH:mm");
        assertThat(detail(post(viewer, "/api/routines", routine(kpi, Map.of("frequency", "WEEKLY", "time", "09:00"),
                null)), 400)).contains("dayOfWeek");
        assertThat(detail(post(viewer, "/api/routines", routine(kpi, Map.of("frequency", "DAILY",
                "timezone", "Mars/Olympus"), null)), 400)).contains("time zone");
        assertThat(detail(post(viewer, "/api/routines", routine(kpi, Map.of("time", "09:00"), null)), 400))
                .contains("frequency");
        assertThat(detail(post(viewer, "/api/routines", routine(kpi, daily("07:00"),
                Map.of("measure", "revenue", "operator", "GT", "threshold", 1))), 400))
                .contains("[total_amount__sum]");
        assertThat(detail(post(viewer, "/api/routines", routine(kpi, daily("07:00"),
                Map.of("measure", "total_amount__sum", "operator", "GT"))), 400)).contains("threshold");
        Map<String, Object> nameless = routine(kpi, daily("07:00"), null);
        nameless.put("name", " ");
        assertThat(post(viewer, "/api/routines", nameless)).hasStatus(400);
        nameless.put("name", "x");
        nameless.remove("reportId");
        assertThat(post(viewer, "/api/routines", nameless)).hasStatus(400);

        // Update: weekly, server time zone by default, then off.
        Map<String, Object> weekly = routine(kpi, Map.of("frequency", "WEEKLY", "time", "09:15",
                "dayOfWeek", "FRIDAY"), null);
        weekly.put("name", "Weekly revenue");
        JsonNode updated = body(put(viewer, "/api/routines/" + id, weekly), 200);
        assertThat(updated.get("name").asString()).isEqualTo("Weekly revenue");
        assertThat(updated.get("condition").isNull()).isTrue();
        assertThat(updated.get("schedule").get("dayOfWeek").asString()).isEqualTo("FRIDAY");
        assertThat(updated.get("schedule").get("timezone").asString()).isEqualTo("UTC");
        assertThat(updated.get("nextRunAt").asString()).startsWith("2024-03-15T09:15");
        weekly.put("enabled", false);
        JsonNode off = body(put(viewer, "/api/routines/" + id, weekly), 200);
        assertThat(off.get("enabled").asBoolean()).isFalse();
        assertThat(off.get("nextRunAt").isNull()).isTrue();
        assertThat(countAudit("ROUTINE_UPDATED", id)).isEqualTo(2);

        assertThat(delete(viewer, "/api/routines/" + id)).hasStatus(204);
        assertThat(get(viewer, "/api/routines/" + id)).hasStatus(404);
        assertThat(countAudit("ROUTINE_DELETED", id)).isEqualTo(1);
    }

    @Test
    void everyUserHasALimit() {
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long kpi = publishedReport(revenueKpi(ds, unique("Revenue")));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        long viewerId = userId(viewer);
        platform.sql("""
                        insert into routine (owner_id, report_id, name, frequency, run_at, timezone, enabled)
                        select ?, ?, 'r' || n, 'DAILY', '08:00', 'UTC', false from generate_series(1, 20) n""")
                .params(viewerId, kpi).update();
        assertThat(detail(post(viewer, "/api/routines", routine(kpi, daily("07:00"), null)), 409))
                .contains("at most 20");
    }

    @Test
    void runsAlertWhenTheConditionHoldsAndDigestOtherwise() {
        at("2024-03-10T06:00:00Z");
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long kpi = publishedReport(revenueKpi(ds, unique("Revenue")));
        MockHttpSession viewer = member("VIEWER", "VIEWER");

        long alerting = body(post(viewer, "/api/routines", routine(kpi, daily("07:30"),
                Map.of("measure", "total_amount__sum", "operator", "GT", "threshold", 100))), 201).get("id").asLong();
        JsonNode run = body(post(viewer, "/api/routines/" + alerting + "/run", Map.of()), 200);
        assertThat(run.get("routineId").asLong()).isEqualTo(alerting);
        assertThat(run.get("trigger").asString()).isEqualTo("MANUAL");
        assertThat(run.get("status").asString()).isEqualTo("SUCCESS");
        assertThat(run.get("rowCount").asInt()).isEqualTo(1);
        assertThat(run.get("conditionMet").asBoolean()).isTrue();
        assertThat(run.get("value").asDouble()).isEqualTo(150);
        assertThat(run.get("error").isNull()).isTrue();
        assertThat(run.get("millis").asLong()).isGreaterThanOrEqualTo(0);
        JsonNode alert = feed(viewer).getFirst();
        assertThat(alert.get("type").asString()).isEqualTo("ROUTINE_ALERT");
        assertThat(alert.get("severity").asString()).isEqualTo("WARNING");
        assertThat(alert.get("routineId").asLong()).isEqualTo(alerting);
        assertThat(alert.get("reportId").asLong()).isEqualTo(kpi);
        assertThat(alert.get("title").asString()).isEqualTo("Revenue watch: Total Amount is 150");
        assertThat(alert.get("body").asString()).contains("is 150").contains("above 100");
        assertThat(alert.get("metric").get("current").asDouble()).isEqualTo(150);
        assertThat(countAudit("ROUTINE_RUN", alerting)).isEqualTo(1);
        JsonNode stored = body(get(viewer, "/api/routines/" + alerting), 200);
        assertThat(stored.get("lastStatus").asString()).isEqualTo("SUCCESS");
        assertThat(stored.get("lastRunAt").isNull()).isFalse();
        assertThat(stored.get("nextRunAt").asString()).as("manual runs keep the schedule")
                .startsWith("2024-03-10T07:30");

        // A change condition compares with the last run: no change, no alert.
        Map<String, Object> change = routine(kpi, daily("07:30"),
                Map.of("measure", "total_amount__sum", "operator", "CHANGE_PCT_GT", "threshold", 5));
        assertThat(body(put(viewer, "/api/routines/" + alerting, change), 200).get("condition").get("operator")
                .asString()).isEqualTo("CHANGE_PCT_GT");
        assertThat(body(post(viewer, "/api/routines/" + alerting + "/run", Map.of()), 200).get("conditionMet")
                .asBoolean()).isFalse();
        assertThat(feed(viewer)).hasSize(1);

        long digesting = body(post(viewer, "/api/routines", routine(kpi, daily("07:30"), null)), 201).get("id")
                .asLong();
        JsonNode plain = body(post(viewer, "/api/routines/" + digesting + "/run", Map.of()), 200);
        assertThat(plain.get("conditionMet").isNull()).isTrue();
        assertThat(plain.get("value").isNull()).isTrue();
        JsonNode digest = feed(viewer).getFirst();
        assertThat(digest.get("type").asString()).isEqualTo("ROUTINE_DIGEST");
        assertThat(digest.get("severity").asString()).isEqualTo("INFO");
        assertThat(digest.get("body").asString()).contains("returned 1 row").contains("Total Amount: 150");

        JsonNode runs = body(get(viewer, "/api/routines/" + alerting + "/runs"), 200);
        assertThat(runs).hasSize(2);
        assertThat(runs.get(0).get("id").asLong()).isGreaterThan(runs.get(1).get("id").asLong());
        assertThat(body(get(viewer, "/api/routines/" + alerting + "/runs?limit=1"), 200)).hasSize(1);
        assertThat(get(viewer, "/api/routines/" + alerting + "/runs?limit=0")).hasStatus(400);
    }

    @Test
    void theSchedulerRunsDueRoutinesOnceAndMovesThemOn() {
        at("2024-03-10T06:00:00Z");
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long kpi = publishedReport(revenueKpi(ds, unique("Revenue")));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        long id = body(post(viewer, "/api/routines", routine(kpi, Map.of("frequency", "HOURLY", "time", "00:45",
                "timezone", "UTC"), null)), 201).get("id").asLong();
        assertThat(runner.runDue()).as("not due yet").isZero();

        at("2024-03-10T06:46:00Z");
        assertThat(runner.runDue()).isEqualTo(1);
        assertThat(runner.runDue()).as("claimed once").isZero();
        JsonNode runs = body(get(viewer, "/api/routines/" + id + "/runs"), 200);
        assertThat(runs).hasSize(1);
        assertThat(runs.get(0).get("trigger").asString()).isEqualTo("SCHEDULED");
        assertThat(body(get(viewer, "/api/routines/" + id), 200).get("nextRunAt").asString())
                .startsWith("2024-03-10T07:45");

        // After a long pause it runs once and catches up to the next future slot.
        at("2024-03-10T11:00:00Z");
        assertThat(runner.runDue()).isEqualTo(1);
        assertThat(body(get(viewer, "/api/routines/" + id), 200).get("nextRunAt").asString())
                .startsWith("2024-03-10T11:45");

        // A disabled owner's routines are claimed but not run.
        long viewerId = platform.sql("select owner_id from routine where id = ?").param(id).query(Long.class).single();
        platform.sql("update app_user set enabled = false where id = ?").param(viewerId).update();
        at("2024-03-10T12:00:00Z");
        assertThat(runner.runDue()).isEqualTo(1);
        assertThat(platform.sql("select count(*) from routine_run where routine_id = ?").param(id)
                .query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void aRoutineLockedByAnotherInstanceIsSkipped() throws Exception {
        at("2024-03-10T06:00:00Z");
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long kpi = publishedReport(revenueKpi(ds, unique("Revenue")));
        long id = body(post(admin, "/api/routines", routine(kpi, daily("06:30"), null)), 201).get("id").asLong();
        at("2024-03-10T06:31:00Z");

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread other = Thread.ofVirtual().start(() -> tx.executeWithoutResult(status -> {
            platform.sql("select id from routine where id = ? for update").param(id).query(Long.class).single();
            locked.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        assertThat(locked.await(30, TimeUnit.SECONDS)).isTrue();
        try {
            assertThat(runner.runDue()).as("held by the other instance").isZero();
        } finally {
            release.countDown();
            other.join(Duration.ofSeconds(30));
        }
        assertThat(runner.runDue()).isEqualTo(1);
    }

    @Test
    void repeatedFailuresTurnTheRoutineOffAndTellTheOwner() {
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long kpi = publishedReport(revenueKpi(ds, unique("Revenue")));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        long viewerId = userId(viewer);
        long id = body(post(viewer, "/api/routines", routine(kpi, daily("07:00"), null)), 201).get("id").asLong();
        assertThat(delete(admin, "/api/workspaces/" + workspace + "/members/" + viewerId)).hasStatus(204);

        for (int i = 1; i <= 4; i++) {
            JsonNode run = body(post(viewer, "/api/routines/" + id + "/run", Map.of()), 200);
            assertThat(run.get("status").asString()).isEqualTo("FAILED");
            assertThat(run.get("error").asString()).isEqualTo("The report is not available to the routine's owner");
            assertThat(body(get(viewer, "/api/routines/" + id), 200).get("consecutiveFailures").asInt()).isEqualTo(i);
        }
        assertThat(feed(viewer)).isEmpty();
        post(viewer, "/api/routines/" + id + "/run", Map.of());
        JsonNode routine = body(get(viewer, "/api/routines/" + id), 200);
        assertThat(routine.get("enabled").asBoolean()).isFalse();
        assertThat(routine.get("lastStatus").asString()).isEqualTo("FAILED");
        JsonNode alert = feed(viewer).getFirst();
        assertThat(alert.get("type").asString()).isEqualTo("ROUTINE_ALERT");
        assertThat(alert.get("severity").asString()).isEqualTo("CRITICAL");
        assertThat(alert.get("title").asString()).contains("was turned off");
        assertThat(alert.get("body").asString()).contains("5 times");
        assertThat(countAudit("ROUTINE_AUTO_DISABLED", id)).isEqualTo(1);

        // Back in the workspace and turned on again: failures are forgotten.
        assertThat(put(admin, "/api/workspaces/" + workspace + "/members/" + viewerId, Map.of("role", "VIEWER")))
                .hasStatus(204);
        Map<String, Object> on = routine(kpi, daily("07:00"), null);
        on.put("enabled", true);
        assertThat(body(put(viewer, "/api/routines/" + id, on), 200).get("consecutiveFailures").asInt()).isZero();
        assertThat(body(post(viewer, "/api/routines/" + id + "/run", Map.of()), 200).get("status").asString())
                .isEqualTo("SUCCESS");
    }

    @Test
    void conditionsThatCannotBeCheckedFailTheRun() {
        long ds = createDataset(admin, ordersDataset("LEFT"));
        Map<String, Object> byStatus = report(workspace, ds, unique("By status"), "BAR");
        byStatus.put("query", Map.of("dimensions", List.of(Map.of("field", "status")),
                "measures", List.of(Map.of("field", "total_amount", "aggregation", "AVG"))));
        long report = publishedReport(byStatus);
        long id = body(post(admin, "/api/routines", routine(report, daily("07:00"),
                Map.of("measure", "total_amount__avg", "operator", "GT", "threshold", 1))), 201).get("id").asLong();
        JsonNode run = body(post(admin, "/api/routines/" + id + "/run", Map.of()), 200);
        assertThat(run.get("status").asString()).isEqualTo("FAILED");
        assertThat(run.get("error").asString()).contains("several rows");

        assertThat(delete(admin, "/api/reports/" + report)).hasStatus(204);
        assertThat(get(admin, "/api/routines/" + id)).as("deleted with its report").hasStatus(404);
    }
}
