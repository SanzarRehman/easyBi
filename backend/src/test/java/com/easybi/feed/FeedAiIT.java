package com.easybi.feed;

import com.easybi.ai.AiIntegrationTest;
import com.easybi.ai.StubAiServer;
import com.easybi.ai.StubAiServer.Reply;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Feed items narrated by the (stubbed) assistant, and EasyBi's own sentences when it fails. */
class FeedAiIT extends AiIntegrationTest {

    @Autowired
    InsightEngine insights;

    private List<JsonNode> items(MockHttpSession session) {
        List<JsonNode> items = new ArrayList<>();
        body(get(session, "/api/feed"), 200).get("items").forEach(items::add);
        return items;
    }

    private static JsonNode ofType(List<JsonNode> items, String type) {
        return items.stream().filter(i -> i.get("type").asString().equals(type)).findFirst().orElseThrow();
    }

    @Test
    void theAssistantNarratesChangesAndTheBriefing() {
        at("2024-03-10T09:00:00Z");
        STUB.fallback(request -> Reply.ok(StubAiServer.chat("""
                {"summary": "Orders halved last month. Revenue held steady. Nothing else moved.",
                 "highlights": [], "caveats": []}""")));
        long ds = createDataset(admin, ordersDataset("LEFT"));
        long report = publishedReport(monthlyOrders(ds, unique("Orders per month")));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        assertThat(put(viewer, "/api/follows/reports/" + report, Map.of())).hasStatus(204);

        insights.runForUser(userId(viewer));
        List<JsonNode> feed = items(viewer);
        JsonNode change = ofType(feed, "METRIC_CHANGE");
        assertThat(change.get("aiGenerated").asBoolean()).isTrue();
        assertThat(change.get("body").asString()).isEqualTo("Orders halved last month. Revenue held steady.");
        JsonNode briefing = ofType(feed, "DAILY_BRIEFING");
        assertThat(briefing.get("aiGenerated").asBoolean()).isTrue();
        assertThat(briefing.get("body").asString()).startsWith("Orders halved last month. Revenue held steady.")
                .contains("• " + change.get("title").asString());
        assertThat(everythingSent()).contains("<data name=\"updates\">");
        assertThat(platform.sql("select count(*) from audit_event where action = 'AI_REQUEST' "
                + "and details->>'purpose' = 'FEED_NARRATIVE'").query(Long.class).single()).isPositive();
    }

    @Test
    void whenTheAssistantFailsEasyBiWritesTheFactsItself() {
        at("2024-03-10T09:00:00Z");
        long ds = createDataset(admin, ordersDataset("LEFT"));
        String name = unique("Orders per month");
        long report = publishedReport(monthlyOrders(ds, name));
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        assertThat(put(viewer, "/api/follows/reports/" + report, Map.of())).hasStatus(204);

        insights.runForUser(userId(viewer));
        List<JsonNode> feed = items(viewer);
        JsonNode change = ofType(feed, "METRIC_CHANGE");
        assertThat(change.get("aiGenerated").asBoolean()).isFalse();
        assertThat(change.get("body").asString()).contains("“" + name + "”");
        JsonNode briefing = ofType(feed, "DAILY_BRIEFING");
        assertThat(briefing.get("aiGenerated").asBoolean()).isFalse();
        assertThat(briefing.get("body").asString()).startsWith("• ");
    }
}
