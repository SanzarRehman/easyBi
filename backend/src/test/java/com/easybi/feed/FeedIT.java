package com.easybi.feed;

import com.easybi.SemanticTestSupport;
import com.easybi.feed.FeedApi.RefreshResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Followed reports, the insight engine run as each follower, and the feed API. */
class FeedIT extends SemanticTestSupport {

    @Autowired
    InsightEngine insights;

    @Autowired
    FeedService feedService;

    private List<JsonNode> items(MockHttpSession session, String query) {
        List<JsonNode> items = new ArrayList<>();
        body(get(session, "/api/feed" + query), 200).get("items").forEach(items::add);
        return items;
    }

    private JsonNode ofType(List<JsonNode> items, String type) {
        return items.stream().filter(i -> i.get("type").asString().equals(type)).findFirst().orElseThrow();
    }

    @Test
    void followingNeedsReadAccessAndTheListHidesReportsNoLongerReadable() {
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long draft = id(post(admin, "/api/reports", report(workspace, ds, unique("Draft"), "BAR")), 201);
        String name = unique("Revenue");
        long published = publishedReport(report(workspace, ds, name, "BAR"));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        MockHttpSession outsider = member(null, "ANALYST");

        assertThat(put(viewer, "/api/follows/reports/" + draft, Map.of())).as("viewers cannot read drafts")
                .hasStatus(404);
        assertThat(put(outsider, "/api/follows/reports/" + published, Map.of())).hasStatus(404);
        assertThat(put(viewer, "/api/follows/reports/999999999", Map.of())).hasStatus(404);
        assertThat(put(viewer, "/api/follows/reports/" + published, Map.of())).hasStatus(204);
        assertThat(put(viewer, "/api/follows/reports/" + published, Map.of())).as("idempotent").hasStatus(204);
        assertThat(countAudit("REPORT_FOLLOWED", published)).isEqualTo(1);

        JsonNode follows = body(get(viewer, "/api/follows"), 200);
        assertThat(follows).hasSize(1);
        assertThat(follows.get(0).get("reportId").asLong()).isEqualTo(published);
        assertThat(follows.get(0).get("name").asString()).isEqualTo(name);
        assertThat(follows.get(0).get("workspaceId").asLong()).isEqualTo(workspace);
        assertThat(follows.get(0).get("followedAt").isNull()).isFalse();
        assertThat(body(get(outsider, "/api/follows"), 200)).isEmpty();

        assertThat(post(admin, "/api/reports/" + published + "/unpublish", Map.of())).hasStatus(204);
        assertThat(body(get(viewer, "/api/follows"), 200)).as("hidden while unpublished").isEmpty();
        assertThat(post(admin, "/api/reports/" + published + "/publish", Map.of())).hasStatus(204);
        assertThat(body(get(viewer, "/api/follows"), 200)).hasSize(1);

        assertThat(delete(viewer, "/api/follows/reports/" + published)).hasStatus(204);
        assertThat(delete(viewer, "/api/follows/reports/" + published)).hasStatus(204);
        assertThat(body(get(viewer, "/api/follows"), 200)).isEmpty();
        assertThat(countAudit("REPORT_UNFOLLOWED", published)).isEqualTo(1);
    }

    @Test
    void timeSeriesChangesAndRecordsReachTheFollowerOnce() {
        at("2024-03-10T09:00:00Z");
        long ds = createDataset(admin, ordersDataset("LEFT"));
        String name = unique("Orders per month");
        long report = publishedReport(monthlyOrders(ds, name));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        long viewerId = userId(viewer);
        assertThat(put(viewer, "/api/follows/reports/" + report, Map.of())).hasStatus(204);

        RefreshResult first = insights.runForUser(viewerId);
        assertThat(first.checked()).isEqualTo(1);
        assertThat(first.created()).as("orders fell from 2 to 1; revenue stayed at 30").isEqualTo(1);
        List<JsonNode> feed = items(viewer, "");
        assertThat(feed).hasSize(2);
        assertThat(feed.getFirst().get("type").asString()).as("newest first").isEqualTo("DAILY_BRIEFING");
        JsonNode change = ofType(feed, "METRIC_CHANGE");
        assertThat(change.get("title").asString()).isEqualTo("Row Count down 50% month over month");
        assertThat(change.get("severity").asString()).isEqualTo("WARNING");
        assertThat(change.get("reportId").asLong()).isEqualTo(report);
        assertThat(change.get("dashboardId").isNull()).isTrue();
        assertThat(change.get("routineId").isNull()).isTrue();
        assertThat(change.get("aiGenerated").asBoolean()).isFalse();
        assertThat(change.get("read").asBoolean()).isFalse();
        assertThat(change.get("body").asString()).isEqualTo("Row Count in “" + name + "” was 1 in February "
                + "2024, compared with 2 in January 2024 (−50%).");
        JsonNode metric = change.get("metric");
        assertThat(metric.get("label").asString()).isEqualTo("Row Count");
        assertThat(metric.get("current").asDouble()).isEqualTo(1);
        assertThat(metric.get("previous").asDouble()).isEqualTo(2);
        assertThat(metric.get("changePct").asDouble()).isEqualTo(-50);
        assertThat(metric.get("period").asString()).isEqualTo("February 2024");
        JsonNode briefing = ofType(feed, "DAILY_BRIEFING");
        assertThat(briefing.get("title").asString()).isEqualTo("Your daily briefing: 1 update");
        assertThat(briefing.get("body").asString()).isEqualTo("• Row Count down 50% month over month");
        assertThat(briefing.get("metric").isNull()).isTrue();

        assertThat(insights.runForUser(viewerId).created()).as("deduplicated").isZero();
        assertThat(items(viewer, "")).hasSize(2);

        // December: November's revenue (50) beats every earlier month of 2024; October had no orders.
        at("2024-12-05T07:00:00Z");
        assertThat(insights.runForUser(viewerId).created()).isEqualTo(1);
        JsonNode record = ofType(items(viewer, ""), "METRIC_RECORD");
        assertThat(record.get("title").asString()).endsWith("reached an all-time high");
        assertThat(record.get("metric").get("current").asDouble()).isEqualTo(50);
        assertThat(record.get("metric").get("previous").asDouble()).isEqualTo(40);
        assertThat(record.get("metric").get("period").asString()).isEqualTo("November 2024");
        assertThat(record.get("metric").get("changePct").isNull()).isTrue();
        assertThat(items(viewer, "").stream().filter(i -> i.get("type").asString().equals("DAILY_BRIEFING")))
                .as("one briefing per day").hasSize(2);
        assertThat(platform.sql("select last_checked_at is not null from report_follow where report_id = ?")
                .param(report).query(Boolean.class).single()).isTrue();
    }

    @Test
    void feedItemsArePrivatePagedAndHaveAReadState() {
        at("2024-03-10T09:00:00Z");
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long report = publishedReport(monthlyOrders(ds, unique("Monthly")));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        MockHttpSession other = member("VIEWER", "VIEWER");
        assertThat(put(viewer, "/api/follows/reports/" + report, Map.of())).hasStatus(204);
        insights.runForUser(userId(viewer));

        assertThat(body(get(viewer, "/api/feed/unread-count"), 200).get("count").asLong()).isEqualTo(2);
        assertThat(body(get(other, "/api/feed/unread-count"), 200).get("count").asLong()).isZero();
        assertThat(items(other, "")).isEmpty();

        JsonNode page1 = body(get(viewer, "/api/feed?limit=1"), 200);
        assertThat(page1.get("items")).hasSize(1);
        long next = page1.get("nextBefore").asLong();
        JsonNode page2 = body(get(viewer, "/api/feed?limit=1&before=" + next), 200);
        assertThat(page2.get("items")).hasSize(1);
        assertThat(page2.get("items").get(0).get("id").asLong()).isLessThan(next);
        assertThat(page2.get("nextBefore").isNull()).isTrue();
        assertThat(get(viewer, "/api/feed?limit=0")).hasStatus(400);
        assertThat(get(viewer, "/api/feed?limit=101")).hasStatus(400);

        long id = page2.get("items").get(0).get("id").asLong();
        assertThat(post(other, "/api/feed/" + id + "/read", Map.of())).as("not theirs").hasStatus(404);
        assertThat(post(viewer, "/api/feed/" + id + "/read", Map.of())).hasStatus(204);
        assertThat(post(viewer, "/api/feed/" + id + "/read", Map.of())).as("idempotent").hasStatus(204);
        assertThat(body(get(viewer, "/api/feed/unread-count"), 200).get("count").asLong()).isEqualTo(1);
        assertThat(items(viewer, "?unreadOnly=true")).hasSize(1);
        assertThat(body(post(viewer, "/api/feed/read-all", Map.of()), 200).get("updated").asInt()).isEqualTo(1);
        assertThat(items(viewer, "?unreadOnly=true")).isEmpty();
        assertThat(items(viewer, "")).allSatisfy(i -> assertThat(i.get("read").asBoolean()).isTrue());

        // Old items are removed by the daily clean-up.
        testClock.advance(Duration.ofDays(91));
        assertThat(feedService.cleanup()).isGreaterThanOrEqualTo(2);
        assertThat(items(viewer, "")).isEmpty();
    }

    @Test
    void snapshotChecksUseOnlyTheFollowersOwnNumbers() {
        at("2024-06-01T09:00:00Z");
        long accounts = createDataset(admin, Map.of("workspaceId", workspace, "name", unique("Accounts"),
                "tables", List.of(Map.of("alias", "account", "tableId", tableId("sales", "account")))));
        Map<String, Object> kpi = report(workspace, accounts, unique("Balance"), "KPI");
        kpi.put("query", Map.of("measures", List.of(Map.of("field", "balance", "aggregation", "SUM"))));
        long report = publishedReport(kpi);
        long region = attribute(unique("region"));
        rowPolicy("sales", "account", "region", region);
        MockHttpSession north = member("VIEWER", "VIEWER");
        long northId = userId(north);
        setValues(northId, region, List.of("NORTH"));
        assertThat(put(north, "/api/follows/reports/" + report, Map.of())).hasStatus(204);
        assertThat(put(admin, "/api/follows/reports/" + report, Map.of())).hasStatus(204);

        assertThat(insights.runForUser(northId).created()).as("first check: nothing to compare").isZero();
        long follow = platform.sql("select id from report_follow where user_id = ? and report_id = ?")
                .params(northId, report).query(Long.class).single();
        assertThat(platform.sql("select value from metric_snapshot where follow_id = ?").param(follow)
                .query(java.math.BigDecimal.class).single()).isEqualByComparingTo("600");

        // Pretend earlier checks saw less.
        platform.sql("update metric_snapshot set value = 400 where follow_id = ?").param(follow).update();
        platform.sql("""
                        insert into metric_snapshot (follow_id, measure, value, taken_at)
                        values (?, 'balance__sum', 300, '2024-05-01T00:00:00Z'),
                               (?, 'balance__sum', 200, '2024-04-01T00:00:00Z')""")
                .params(follow, follow).update();
        testClock.advance(Duration.ofHours(1));
        assertThat(insights.runForUser(northId).created()).isEqualTo(2);
        List<JsonNode> feed = items(north, "");
        JsonNode change = ofType(feed, "METRIC_CHANGE");
        assertThat(change.get("title").asString()).endsWith("up 50% since the last check");
        assertThat(change.get("metric").get("current").asDouble()).isEqualTo(600);
        assertThat(change.get("metric").get("period").asString()).isEqualTo("now");
        assertThat(ofType(feed, "METRIC_RECORD").get("body").asString()).contains("600").contains("above every");
        for (JsonNode item : feed) {
            assertThat(item.get("body").asString()).as("never the unrestricted total").doesNotContain("1,500")
                    .doesNotContain("1500");
        }

        insights.runForUser(userId(admin));
        assertThat(platform.sql("""
                        select s.value from metric_snapshot s join report_follow f on f.id = s.follow_id
                        where f.user_id = ? and f.report_id = ?""").params(userId(admin), report)
                .query(java.math.BigDecimal.class).single()).isEqualByComparingTo("1500");
    }

    @Test
    void lostAccessIsRecordedAndDisabledFollowersAreSkipped() {
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long report = publishedReport(revenueKpi(ds, unique("Revenue")));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        long viewerId = userId(viewer);
        assertThat(put(viewer, "/api/follows/reports/" + report, Map.of())).hasStatus(204);
        assertThat(delete(admin, "/api/workspaces/" + workspace + "/members/" + viewerId)).hasStatus(204);

        RefreshResult result = insights.runForUser(viewerId);
        assertThat(result.checked()).isEqualTo(1);
        assertThat(result.created()).isZero();
        assertThat(platform.sql("select last_error from report_follow where user_id = ?").param(viewerId)
                .query(String.class).single()).isEqualTo("This report is no longer available to you");
        assertThat(platform.sql("select count(*) from metric_snapshot s join report_follow f on f.id = s.follow_id "
                + "where f.user_id = ?").param(viewerId).query(Long.class).single()).isZero();

        platform.sql("update app_user set enabled = false where id = ?").param(viewerId).update();
        assertThat(insights.runForUser(viewerId).checked()).isZero();
        assertThat(insights.runForUser(999_999_999L).checked()).isZero();
        assertThat(insights.runAll()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void refreshingIsLimitedPerUser() {
        at("2024-03-10T09:00:00Z");
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long report = publishedReport(monthlyOrders(ds, unique("Monthly")));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        assertThat(put(viewer, "/api/follows/reports/" + report, Map.of())).hasStatus(204);

        JsonNode refreshed = body(post(viewer, "/api/feed/refresh", Map.of()), 200);
        assertThat(refreshed.get("checked").asInt()).isEqualTo(1);
        assertThat(refreshed.get("created").asInt()).isEqualTo(1);
        assertThat(detail(post(viewer, "/api/feed/refresh", Map.of()), 429)).contains("try again in");
        testClock.advance(Duration.ofMinutes(6));
        assertThat(body(post(viewer, "/api/feed/refresh", Map.of()), 200).get("created").asInt()).isZero();
    }

    @Test
    void deletingAReportKeepsItsFeedItems() {
        at("2024-03-10T09:00:00Z");
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long report = publishedReport(monthlyOrders(ds, unique("Monthly")));
        assertThat(put(admin, "/api/follows/reports/" + report, Map.of())).hasStatus(204);
        long adminId = userId(admin);
        insights.runForUser(adminId);
        assertThat(delete(admin, "/api/reports/" + report)).hasStatus(204);
        assertThat(platform.sql("select count(*) from report_follow where report_id = ?").param(report)
                .query(Long.class).single()).isZero();
        assertThat(platform.sql("select count(*) from feed_item where user_id = ? and type = 'METRIC_CHANGE' "
                + "and report_id is null and title like 'Row Count%'").param(adminId).query(Long.class).single())
                .isGreaterThanOrEqualTo(1);
    }
}
