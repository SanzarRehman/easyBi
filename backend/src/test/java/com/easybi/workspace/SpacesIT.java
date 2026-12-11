package com.easybi.workspace;

import com.easybi.SemanticTestSupport;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Spaces: workspace appearance, and the counts and flags every workspace list item carries. */
class SpacesIT extends SemanticTestSupport {

    private JsonNode space(MockHttpSession session, long id) {
        for (JsonNode w : body(get(session, "/api/workspaces"), 200)) {
            if (w.get("id").asLong() == id) {
                return w;
            }
        }
        return null;
    }

    private static Map<String, Object> change(String name, String description, String color, String icon) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("description", description);
        body.put("color", color);
        body.put("icon", icon);
        return body;
    }

    @Test
    void administratorsSetTheAppearanceOfASpace() {
        JsonNode appearance = body(get(admin, "/api/workspaces/appearance"), 200);
        assertThat(appearance.get("colors")).hasSize(8);
        assertThat(appearance.get("colors").toString()).contains("BLUE", "PURPLE");
        assertThat(appearance.get("icons").toString()).contains("FOLDER", "CHART");

        long created = id(post(admin, "/api/workspaces", Map.of("name", unique("Sales"), "color", "TEAL",
                "icon", "CART")), 201);
        JsonNode fresh = space(admin, created);
        assertThat(fresh.get("color").asString()).isEqualTo("TEAL");
        assertThat(fresh.get("icon").asString()).isEqualTo("CART");
        assertThat(fresh.get("memberCount").asLong()).isEqualTo(1);
        assertThat(fresh.get("datasetCount").asLong()).isZero();
        assertThat(fresh.get("myRole").asString()).isEqualTo("ADMIN");
        assertThat(fresh.get("favorite").asBoolean()).isFalse();
        assertThat(post(admin, "/api/workspaces", Map.of("name", unique("Bad"), "color", "PINK"))).hasStatus(400);

        MockHttpSession contributor = member("CONTRIBUTOR", "BI_DEVELOPER");
        MockHttpSession outsider = member(null, "BI_DEVELOPER");
        String name = unique("Finance");
        assertThat(put(admin, "/api/workspaces/" + workspace, change(name, "Money matters", "PURPLE", "CHART")))
                .hasStatus(204);
        JsonNode detail = body(get(contributor, "/api/workspaces/" + workspace), 200).get("workspace");
        assertThat(detail.get("name").asString()).isEqualTo(name);
        assertThat(detail.get("description").asString()).isEqualTo("Money matters");
        assertThat(detail.get("color").asString()).isEqualTo("PURPLE");
        assertThat(detail.get("icon").asString()).isEqualTo("CHART");
        assertThat(detail.get("updatedAt").isNull()).isFalse();
        assertThat(detail.get("memberCount").asLong()).isEqualTo(2);
        assertThat(countAudit("WORKSPACE_UPDATED", workspace)).isEqualTo(1);

        assertThat(put(contributor, "/api/workspaces/" + workspace, change(name, null, null, null))).hasStatus(403);
        assertThat(put(outsider, "/api/workspaces/" + workspace, change(name, null, null, null))).hasStatus(404);
        assertThat(put(admin, "/api/workspaces/" + workspace, change(name, null, "PINK", null))).hasStatus(400);
        assertThat(put(admin, "/api/workspaces/" + workspace, change(" ", null, null, null))).hasStatus(400);
        String taken = body(get(admin, "/api/workspaces/" + created), 200).get("workspace").get("name").asString();
        assertThat(put(admin, "/api/workspaces/" + workspace, change(taken, null, null, null))).hasStatus(409);

        assertThat(put(admin, "/api/workspaces/" + workspace, change(name, null, null, null))).hasStatus(204);
        JsonNode cleared = space(admin, workspace);
        assertThat(cleared.get("color").isNull()).isTrue();
        assertThat(cleared.get("icon").isNull()).isTrue();
        assertThat(cleared.get("description").isNull()).isTrue();
    }

    @Test
    void countsAreOfWhatTheCallerMayRead() {
        long dataset = createDataset(admin, ordersDataset("LEFT"));
        id(post(admin, "/api/reports", report(workspace, dataset, unique("Draft"), "BAR")), 201);
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        MockHttpSession contributor = member("CONTRIBUTOR", "BI_DEVELOPER");

        JsonNode asViewer = space(viewer, workspace);
        assertThat(asViewer.get("datasetCount").asLong()).isZero();
        assertThat(asViewer.get("reportCount").asLong()).isZero();
        assertThat(asViewer.get("dashboardCount").asLong()).isZero();
        assertThat(asViewer.get("memberCount").asLong()).isEqualTo(3);
        assertThat(asViewer.get("myRole").asString()).isEqualTo("VIEWER");
        JsonNode asContributor = space(contributor, workspace);
        assertThat(asContributor.get("datasetCount").asLong()).isEqualTo(1);
        assertThat(asContributor.get("reportCount").asLong()).isEqualTo(1);

        publishedReport(report(workspace, dataset, unique("Published"), "BAR"));
        assertThat(post(admin, "/api/datasets/" + dataset + "/publish", Map.of())).hasStatus(204);
        JsonNode after = space(viewer, workspace);
        assertThat(after.get("datasetCount").asLong()).isEqualTo(1);
        assertThat(after.get("reportCount").asLong()).isEqualTo(1);
        assertThat(space(admin, workspace).get("reportCount").asLong()).isEqualTo(2);

        assertThat(put(viewer, "/api/favorites/SPACE/" + workspace, Map.of())).hasStatus(204);
        assertThat(space(viewer, workspace).get("favorite").asBoolean()).isTrue();
        assertThat(space(contributor, workspace).get("favorite").asBoolean()).as("per user").isFalse();
    }
}
