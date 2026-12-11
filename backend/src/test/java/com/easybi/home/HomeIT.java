package com.easybi.home;

import com.easybi.SemanticTestSupport;
import com.easybi.feed.InsightEngine;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** The home page: greeting, deterministic suggestions from readable data, and previews. */
class HomeIT extends SemanticTestSupport {

    @Autowired
    InsightEngine insights;

    private static List<String> questions(JsonNode home) {
        List<String> questions = new ArrayList<>();
        home.get("suggestedQuestions").forEach(q -> questions.add(q.get("question").asString()));
        return questions;
    }

    @Test
    void theHomePageGathersTheCallersOwnThings() {
        at("2024-03-10T08:00:00Z");
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        String datasetName = platform.sql("select name from bi_dataset where id = ?").param(dataset)
                .query(String.class).single();
        long report = publishedReport(monthlyOrders(dataset, unique("Monthly")));
        MockHttpSession viewer = member("VIEWER", "VIEWER");

        JsonNode empty = body(get(viewer, "/api/home"), 200);
        assertThat(empty.get("displayName").asString()).startsWith("u_");
        assertThat(empty.get("greeting").asString()).isEqualTo("Good morning");
        assertThat(empty.get("aiEnabled").asBoolean()).isFalse();
        assertThat(questions(empty)).as("the dataset is a draft").noneMatch(q -> q.contains(datasetName));
        assertThat(empty.get("recentConversations")).isEmpty();
        assertThat(empty.get("favorites")).isEmpty();
        assertThat(empty.get("recentItems")).isEmpty();
        assertThat(empty.get("feedPreview")).isEmpty();
        assertThat(empty.get("unreadFeedCount").asLong()).isZero();
        assertThat(empty.get("spaces").toString()).contains("\"id\":" + workspace);

        assertThat(post(admin, "/api/datasets/" + dataset + "/publish", Map.of())).hasStatus(204);
        assertThat(get(viewer, "/api/reports/" + report)).hasStatusOk();
        assertThat(put(viewer, "/api/favorites/REPORT/" + report, Map.of())).hasStatus(204);
        assertThat(put(viewer, "/api/follows/reports/" + report, Map.of())).hasStatus(204);
        insights.runForUser(userId(viewer));
        platform.sql("insert into conversation (owner_id, workspace_id, title) values (?, ?, 'Revenue?')")
                .params(userId(viewer), workspace).update();
        at("2024-03-10T15:00:00Z");

        JsonNode home = body(get(viewer, "/api/home"), 200);
        assertThat(home.get("greeting").asString()).isEqualTo("Good afternoon");
        List<String> questions = questions(home);
        assertThat(questions).contains("How many " + datasetName + " by Order Date per month?");
        assertThat(questions).anyMatch(q -> q.startsWith("Top 10 ") && q.contains(" by "));
        assertThat(questions.size()).isLessThanOrEqualTo(6);
        JsonNode suggestion = home.get("suggestedQuestions").get(0);
        assertThat(suggestion.get("workspaceId").asLong()).isPositive();
        assertThat(suggestion.get("datasetId").asLong()).isPositive();
        assertThat(suggestion.get("datasetName").asString()).isNotBlank();
        assertThat(home.get("favorites").get(0).get("id").asLong()).isEqualTo(report);
        assertThat(home.get("recentItems").get(0).get("id").asLong()).isEqualTo(report);
        assertThat(home.get("feedPreview")).isNotEmpty();
        assertThat(home.get("unreadFeedCount").asLong()).isGreaterThanOrEqualTo(home.get("feedPreview").size());
        assertThat(home.get("recentConversations").get(0).get("title").asString()).isEqualTo("Revenue?");

        // Hidden columns are never suggested.
        columnPolicy("sales", "sales_order", "order_date", "HIDE");
        assertThat(questions(body(get(viewer, "/api/home"), 200)))
                .noneMatch(q -> q.equals("How many " + datasetName + " by Order Date per month?"));
        at("2024-03-10T21:00:00Z");
        assertThat(body(get(viewer, "/api/home"), 200).get("greeting").asString()).isEqualTo("Good evening");
    }
}
