package com.easybi.library;

import com.easybi.SemanticTestSupport;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** The Library only ever lists what the caller may read: favorites, recents, shared and all items. */
class LibraryIT extends SemanticTestSupport {

    @Autowired
    LibraryService library;

    private long dataset;
    private long draftReport;
    private long publishedReport;
    private long dashboard;
    private String publishedName;

    private void content() {
        dataset = createDataset(admin, ordersDataset("LEFT"));
        draftReport = id(post(admin, "/api/reports", report(workspace, dataset, unique("Draft report"), "BAR")), 201);
        publishedName = unique("Published report");
        publishedReport = publishedReport(report(workspace, dataset, publishedName, "PIE"));
        Map<String, Object> board = new HashMap<>();
        board.put("workspaceId", workspace);
        board.put("name", unique("Board"));
        board.put("layout", Map.of("tiles", List.of(Map.of("id", "a", "type", "REPORT", "reportId", publishedReport,
                "x", 0, "y", 0, "w", 6, "h", 4))));
        dashboard = id(post(admin, "/api/dashboards", board), 201);
    }

    private JsonNode page(MockHttpSession session, String query) {
        return body(get(session, "/api/library" + query), 200);
    }

    private List<String> keys(JsonNode page) {
        List<String> keys = new ArrayList<>();
        page.get("items").forEach(i -> keys.add(i.get("type").asString() + ":" + i.get("id").asLong()));
        return keys;
    }

    @Test
    void viewersSeeOnlyPublishedItemsOfTheirSpaces() {
        content();
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        MockHttpSession outsider = member(null, "ANALYST");

        List<String> seen = keys(page(viewer, "?workspaceId=" + workspace + "&size=100"));
        assertThat(seen).contains("REPORT:" + publishedReport, "SPACE:" + workspace)
                .doesNotContain("REPORT:" + draftReport, "DATASET:" + dataset, "DASHBOARD:" + dashboard);
        assertThat(keys(page(outsider, "?workspaceId=" + workspace))).isEmpty();

        List<String> editor = keys(page(admin, "?workspaceId=" + workspace + "&size=100"));
        assertThat(editor).contains("REPORT:" + publishedReport, "REPORT:" + draftReport, "DATASET:" + dataset,
                "DASHBOARD:" + dashboard, "SPACE:" + workspace);

        JsonNode report = page(viewer, "?type=report&q=" + publishedName).get("items").get(0);
        assertThat(report.get("type").asString()).isEqualTo("REPORT");
        assertThat(report.get("name").asString()).isEqualTo(publishedName);
        assertThat(report.get("description").asString()).isEqualTo("Revenue by status");
        assertThat(report.get("workspaceId").asLong()).isEqualTo(workspace);
        assertThat(report.get("workspaceName").asString()).startsWith("ws_");
        assertThat(report.get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(report.get("published").asBoolean()).isTrue();
        assertThat(report.get("visualType").asString()).isEqualTo("PIE");
        assertThat(report.get("updatedBy").asString()).isEqualTo("admin");
        assertThat(report.get("updatedAt").isNull()).isFalse();
        assertThat(report.get("favorite").asBoolean()).isFalse();
        assertThat(report.get("lastViewedAt").isNull()).isTrue();

        // Publishing the dataset and dashboard shows them.
        assertThat(post(admin, "/api/datasets/" + dataset + "/publish", Map.of())).hasStatus(204);
        assertThat(post(admin, "/api/dashboards/" + dashboard + "/publish", Map.of())).hasStatus(204);
        assertThat(keys(page(viewer, "?workspaceId=" + workspace + "&size=100")))
                .contains("DATASET:" + dataset, "DASHBOARD:" + dashboard);
        JsonNode ds = page(viewer, "?type=DATASET&workspaceId=" + workspace).get("items").get(0);
        assertThat(ds.get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(ds.get("visualType").isNull()).isTrue();

        // Paging.
        JsonNode first = page(admin, "?workspaceId=" + workspace + "&size=2&page=0");
        assertThat(first.get("items")).hasSize(2);
        assertThat(first.get("total").asLong()).isEqualTo(5);
        assertThat(first.get("page").asInt()).isZero();
        assertThat(first.get("size").asInt()).isEqualTo(2);
        JsonNode beyond = page(admin, "?workspaceId=" + workspace + "&size=2&page=9");
        assertThat(beyond.get("items")).isEmpty();
        assertThat(beyond.get("total").asLong()).isEqualTo(5);
        assertThat(page(admin, "?workspaceId=" + workspace + "&size=2&page=2").get("total").asLong()).isEqualTo(5);

        assertThat(get(viewer, "/api/library?tab=everything")).hasStatus(400);
        assertThat(get(viewer, "/api/library?type=folder")).hasStatus(400);
        assertThat(get(viewer, "/api/library?size=0")).hasStatus(400);
        assertThat(get(viewer, "/api/library?page=-1")).hasStatus(400);
        assertThat(get(viewer, "/api/library?q=" + "x".repeat(201))).hasStatus(400);
    }

    @Test
    void favoritesFollowAccess() {
        content();
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        long viewerId = userId(viewer);

        assertThat(put(viewer, "/api/favorites/REPORT/" + draftReport, Map.of())).as("draft").hasStatus(404);
        assertThat(put(viewer, "/api/favorites/dataset/" + dataset, Map.of())).as("draft").hasStatus(404);
        assertThat(put(viewer, "/api/favorites/SPACE/999999999", Map.of())).hasStatus(404);
        assertThat(put(viewer, "/api/favorites/widget/1", Map.of())).hasStatus(400);
        assertThat(put(viewer, "/api/favorites/report/" + publishedReport, Map.of())).hasStatus(204);
        assertThat(put(viewer, "/api/favorites/REPORT/" + publishedReport, Map.of())).as("idempotent")
                .hasStatus(204);
        assertThat(put(viewer, "/api/favorites/SPACE/" + workspace, Map.of())).hasStatus(204);

        JsonNode favorites = page(viewer, "?tab=favorites");
        assertThat(keys(favorites)).containsExactly("SPACE:" + workspace, "REPORT:" + publishedReport);
        assertThat(favorites.get("items").get(1).get("favorite").asBoolean()).isTrue();
        assertThat(page(viewer, "?tab=favorites&type=SPACE").get("total").asLong()).isEqualTo(1);
        JsonNode spaces = body(get(viewer, "/api/workspaces"), 200);
        assertThat(spaces.toString()).contains("\"favorite\":true");

        // Unpublished: hidden from favorites, and back when published again.
        assertThat(post(admin, "/api/reports/" + publishedReport + "/unpublish", Map.of())).hasStatus(204);
        assertThat(keys(page(viewer, "?tab=favorites"))).containsExactly("SPACE:" + workspace);
        assertThat(post(admin, "/api/reports/" + publishedReport + "/publish", Map.of())).hasStatus(204);
        assertThat(keys(page(viewer, "?tab=favorites"))).hasSize(2);

        // Removed from the space: every favorite in it disappears, and nothing new can be starred.
        assertThat(delete(admin, "/api/workspaces/" + workspace + "/members/" + viewerId)).hasStatus(204);
        assertThat(page(viewer, "?tab=favorites").get("items")).isEmpty();
        assertThat(page(viewer, "?tab=favorites").get("total").asLong()).isZero();
        assertThat(put(viewer, "/api/favorites/REPORT/" + publishedReport, Map.of())).hasStatus(404);
        assertThat(body(get(viewer, "/api/home"), 200).get("favorites")).isEmpty();

        assertThat(delete(viewer, "/api/favorites/REPORT/" + publishedReport)).hasStatus(204);
        assertThat(delete(viewer, "/api/favorites/REPORT/" + publishedReport)).hasStatus(204);
        assertThat(put(admin, "/api/workspaces/" + workspace + "/members/" + viewerId, Map.of("role", "VIEWER")))
                .hasStatus(204);
        assertThat(keys(page(viewer, "?tab=favorites"))).containsExactly("SPACE:" + workspace);
    }

    @Test
    void opening_items_records_recents() {
        content();
        MockHttpSession contributor = member("CONTRIBUTOR", "BI_DEVELOPER");
        MockHttpSession viewer = member("VIEWER", "VIEWER");

        assertThat(get(contributor, "/api/datasets/" + dataset)).hasStatusOk();
        assertThat(get(contributor, "/api/dashboards/" + dashboard)).hasStatusOk();
        assertThat(get(contributor, "/api/reports/" + draftReport)).hasStatusOk();
        assertThat(get(contributor, "/api/datasets/" + dataset)).hasStatusOk();
        assertThat(get(viewer, "/api/reports/" + draftReport)).as("not readable, not recorded").hasStatus(404);

        JsonNode recent = page(contributor, "?tab=recent");
        assertThat(keys(recent)).containsExactly("DATASET:" + dataset, "REPORT:" + draftReport,
                "DASHBOARD:" + dashboard);
        assertThat(recent.get("items").get(0).get("lastViewedAt").isNull()).isFalse();
        assertThat(platform.sql("select view_count from user_recent_item where user_id = ? and item_type = 'DATASET'")
                .param(userId(contributor)).query(Integer.class).single()).isEqualTo(2);
        assertThat(page(viewer, "?tab=recent").get("items")).isEmpty();

        // Shared with me: items others created in my spaces (not my own).
        long mine = id(post(contributor, "/api/reports", report(workspace, dataset, unique("Mine"), "BAR")), 201);
        List<String> shared = keys(page(contributor, "?tab=shared&size=100"));
        assertThat(shared).contains("REPORT:" + draftReport, "DATASET:" + dataset, "SPACE:" + workspace)
                .doesNotContain("REPORT:" + mine);
        assertThat(keys(page(admin, "?tab=shared&size=100&workspaceId=" + workspace)))
                .containsExactly("REPORT:" + mine);

        // At most 200 recents per user.
        long viewerId = userId(viewer);
        platform.sql("""
                        insert into user_recent_item (user_id, item_type, item_id, last_viewed_at)
                        select ?, 'DATASET', -n, now() - n * interval '1 minute' from generate_series(1, 205) n""")
                .param(viewerId).update();
        assertThat(get(viewer, "/api/reports/" + publishedReport)).hasStatusOk();
        assertThat(platform.sql("select count(*) from user_recent_item where user_id = ?").param(viewerId)
                .query(Long.class).single()).isEqualTo(200);
        assertThat(keys(page(viewer, "?tab=recent"))).containsExactly("REPORT:" + publishedReport);
        assertThat(library.removeDangling()).isGreaterThanOrEqualTo(199);
    }

    @Test
    void conversationsAreOnlyEverTheOwners() {
        MockHttpSession analyst = member("CONTRIBUTOR", "ANALYST");
        long analystId = userId(analyst);
        String title = unique("My question");
        long conversation = platform.sql("insert into conversation (owner_id, workspace_id, title) values (?, ?, ?) "
                + "returning id").params(analystId, workspace, title).query(Long.class).single();

        JsonNode mine = page(analyst, "?type=CONVERSATION");
        assertThat(keys(mine)).containsExactly("CONVERSATION:" + conversation);
        assertThat(mine.get("items").get(0).get("name").asString()).isEqualTo(title);
        assertThat(keys(page(admin, "?type=CONVERSATION&size=100"))).doesNotContain("CONVERSATION:" + conversation);
        assertThat(put(admin, "/api/favorites/CONVERSATION/" + conversation, Map.of())).hasStatus(404);
        assertThat(put(analyst, "/api/favorites/CONVERSATION/" + conversation, Map.of())).hasStatus(204);
        assertThat(keys(page(analyst, "?tab=favorites"))).containsExactly("CONVERSATION:" + conversation);
        assertThat(keys(page(analyst, "?tab=shared&size=100"))).doesNotContain("CONVERSATION:" + conversation);
    }
}
