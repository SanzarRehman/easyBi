package com.easybi.report;

import com.easybi.SemanticTestSupport;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Reports: versions, publishing, restore, duplicate, running with extra filters, and who may do what. */
class ReportIT extends SemanticTestSupport {

    private long dataset() {
        return createDataset(admin, ordersDataset("LEFT"));
    }

    @Test
    void draftsVersionsPublishingAndRestore() {
        MockHttpSession contributor = member("CONTRIBUTOR", "BI_DEVELOPER");
        MockHttpSession viewer = member("VIEWER", "VIEWER");
        long ds = dataset();
        String name = unique("Revenue");
        long id = id(post(contributor, "/api/reports", report(workspace, ds, name, "BAR")), 201);

        assertThat(get(viewer, "/api/reports/" + id)).as("never published").hasStatus(404);
        assertThat(names(viewer)).doesNotContain(name);
        assertThat(post(contributor, "/api/reports/" + id + "/publish", Map.of())).hasStatus(403);
        assertThat(post(admin, "/api/reports/" + id + "/publish", Map.of())).hasStatus(204);

        JsonNode seen = body(get(viewer, "/api/reports/" + id), 200);
        assertThat(seen.get("myRole").asString()).isEqualTo("VIEWER");
        assertThat(seen.get("version").get("versionNo").asInt()).isEqualTo(1);
        assertThat(seen.get("version").get("visual").get("type").asString()).isEqualTo("BAR");
        assertThat(seen.get("version").get("visual").get("options").get("colors").get(0).asString())
                .isEqualTo("#123456");
        assertThat(seen.get("version").get("query").get("datasetId").asLong()).isEqualTo(ds);
        assertThat(seen.get("createdBy").asString()).isNotBlank();

        Map<String, Object> changed = report(workspace, ds, name + " v2", "PIE");
        changed.put("note", "Pie looks better");
        assertThat(body(put(contributor, "/api/reports/" + id, changed), 200).get("versionNo").asInt()).isEqualTo(2);
        assertThat(body(get(viewer, "/api/reports/" + id), 200).get("version").get("visual").get("type").asString())
                .as("viewers keep the published version").isEqualTo("BAR");
        assertThat(names(viewer)).contains(name).doesNotContain(name + " v2");
        JsonNode latest = body(get(contributor, "/api/reports/" + id), 200);
        assertThat(latest.get("version").get("versionNo").asInt()).isEqualTo(2);
        assertThat(latest.get("version").get("note").asString()).isEqualTo("Pie looks better");
        assertThat(latest.get("publishedVersionNo").asInt()).isEqualTo(1);
        assertThat(body(get(contributor, "/api/reports/" + id + "?version=PUBLISHED"), 200).get("version")
                .get("versionNo").asInt()).isEqualTo(1);
        JsonNode listed = body(get(contributor, "/api/reports?workspaceId=" + workspace), 200);
        assertThat(listed.toString()).contains("\"unpublishedChanges\":true").contains("\"visualType\":\"PIE\"");

        JsonNode versions = body(get(contributor, "/api/reports/" + id + "/versions"), 200);
        assertThat(versions).hasSize(2);
        assertThat(versions.get(1).get("published").asBoolean()).isTrue();
        assertThat(versions.get(0).get("latest").asBoolean()).isTrue();
        assertThat(get(viewer, "/api/reports/" + id + "/versions")).hasStatus(403);
        long v1 = versions.get(1).get("id").asLong();
        assertThat(body(get(contributor, "/api/reports/" + id + "/versions/" + v1), 200).get("name").asString())
                .isEqualTo(name);

        assertThat(body(post(contributor, "/api/reports/" + id + "/versions/" + v1 + "/restore", Map.of()), 200)
                .get("versionNo").asInt()).isEqualTo(3);
        JsonNode restored = body(get(contributor, "/api/reports/" + id), 200).get("version");
        assertThat(restored.get("visual").get("type").asString()).isEqualTo("BAR");
        assertThat(restored.get("note").asString()).isEqualTo("Restored from version 1");

        long v2 = versions.get(0).get("id").asLong();
        assertThat(post(admin, "/api/reports/" + id + "/publish", Map.of("versionId", v2))).hasStatus(204);
        assertThat(body(get(viewer, "/api/reports/" + id), 200).get("version").get("visual").get("type").asString())
                .isEqualTo("PIE");
        assertThat(post(admin, "/api/reports/" + id + "/unpublish", Map.of())).hasStatus(204);
        assertThat(get(viewer, "/api/reports/" + id)).hasStatus(404);
        assertThat(platform.sql("select count(*) from audit_event where object_type = 'REPORT' and object_id = ?")
                .param(String.valueOf(id)).query(Long.class).single()).isGreaterThanOrEqualTo(6);
    }

    @Test
    void duplicateAndDelete() {
        MockHttpSession contributor = member("CONTRIBUTOR", "ANALYST");
        long ds = dataset();
        String name = unique("Sales");
        long id = id(post(contributor, "/api/reports", report(workspace, ds, name, "TABLE")), 201);

        long copy = id(post(contributor, "/api/reports/" + id + "/duplicate", Map.of()), 201);
        JsonNode copied = body(get(contributor, "/api/reports/" + copy), 200);
        assertThat(copied.get("version").get("name").asString()).isEqualTo("Copy of " + name);
        assertThat(copied.get("publishedVersionNo").isNull()).isTrue();
        long second = id(post(contributor, "/api/reports/" + id + "/duplicate", Map.of()), 201);
        assertThat(body(get(contributor, "/api/reports/" + second), 200).get("version").get("name").asString())
                .isEqualTo("Copy of " + name + " (2)");
        assertThat(post(contributor, "/api/reports/" + id + "/duplicate", Map.of("name", name))).hasStatus(409);

        assertThat(delete(contributor, "/api/reports/" + copy)).hasStatus(403);
        assertThat(delete(admin, "/api/reports/" + copy)).hasStatus(204);
        assertThat(get(admin, "/api/reports/" + copy)).hasStatus(404);
        assertThat(delete(admin, "/api/datasets/" + ds)).as("still used by reports").hasStatus(409);
    }

    @Test
    void reportsAreValidatedWhenSaved() {
        long ds = dataset();
        Map<String, Object> bad = report(workspace, ds, unique("Bad"), "BAR");
        bad.put("query", Map.of("dimensions", List.of(Map.of("field", "nope"))));
        assertThat(detail(post(admin, "/api/reports", bad), 400)).contains("no field 'nope'");

        bad = report(workspace, ds, unique("Bad"), "BAR");
        bad.put("visual", Map.of("type", "SPIDER"));
        assertThat(detail(post(admin, "/api/reports", bad), 400)).contains("'SPIDER'").contains("type")
                .contains("Allowed: TABLE, BAR");
        bad.put("visual", Map.of("options", Map.of()));
        assertThat(detail(post(admin, "/api/reports", bad), 400)).contains("visual type");
        bad.put("visual", Map.of("type", "KPI", "options", Map.of("big", "x".repeat(70_000))));
        assertThat(detail(post(admin, "/api/reports", bad), 400)).contains("too large");

        long otherWorkspace = id(post(admin, "/api/workspaces", Map.of("name", unique("other"))), 201);
        assertThat(detail(post(admin, "/api/reports", report(otherWorkspace, ds, unique("X"), "BAR")), 400))
                .contains("report's workspace");

        String name = unique("Dup");
        id(post(admin, "/api/reports", report(workspace, ds, name, "BAR")), 201);
        assertThat(post(admin, "/api/reports", report(workspace, ds, name.toUpperCase(), "BAR"))).hasStatus(409);
        assertThat(post(admin, "/api/reports", report(workspace, ds, " ", "BAR"))).hasStatus(400);
    }

    @Test
    void runningAppliesExtraFiltersAndTheViewersRowSecurity() {
        long ds = dataset();
        long id = id(post(admin, "/api/reports", report(workspace, ds, unique("Run"), "BAR")), 201);
        JsonNode all = body(post(admin, "/api/reports/" + id + "/run", Map.of()), 200);
        assertThat(rows(all)).containsExactly(List.of("CANCELLED", "50.0"), List.of("COMPLETED", "70.0"),
                List.of("OPEN", "30.0"));

        JsonNode filtered = body(post(admin, "/api/reports/" + id + "/run", Map.of("filters", List.of(
                Map.of("field", "status", "operator", "EQ", "values", List.of("OPEN")),
                Map.of("field", "no_such_field", "operator", "EQ", "values", List.of("x"))))), 200);
        assertThat(rows(filtered)).containsExactly(List.of("OPEN", "30.0"));
        assertThat(filtered.get("warnings").get(0).asString()).contains("no_such_field");

        long region = attribute("region");
        rowPolicy("sales", "customer", "region", region);
        String viewerName = unique("north");
        long viewerId = createUser(admin, viewerName, "VIEWER");
        put(admin, "/api/workspaces/" + workspace + "/members/" + viewerId, Map.of("role", "VIEWER"));
        setValues(viewerId, region, List.of("NORTH"));
        MockHttpSession viewer = login(viewerName, TEST_PASSWORD);
        assertThat(post(viewer, "/api/reports/" + id + "/run", Map.of())).as("not published yet").hasStatus(404);
        post(admin, "/api/reports/" + id + "/publish", Map.of());

        JsonNode secured = body(post(viewer, "/api/reports/" + id + "/run", Map.of("filters", List.of(
                Map.of("field", "region", "operator", "IS_NOT_NULL")))), 200);
        assertThat(rows(secured)).containsExactly(List.of("CANCELLED", "50.0"), List.of("COMPLETED", "10.0"),
                List.of("OPEN", "30.0"));
        assertThat(secured.get("sql").isNull()).isTrue();
        assertThat(platform.sql("select count(*) from bi_query_history where report_id = ?").param(id)
                .query(Long.class).single()).isEqualTo(3L);
    }

    @Test
    void permissionMatrix() {
        long ds = dataset();
        long id = id(post(admin, "/api/reports", report(workspace, ds, unique("Matrix"), "BAR")), 201);
        post(admin, "/api/reports/" + id + "/publish", Map.of());
        Map<String, MockHttpSession> users = Map.of(
                "ADMIN", member("ADMIN", "BI_DEVELOPER"),
                "CONTRIBUTOR", member("CONTRIBUTOR", "BI_DEVELOPER"),
                "VIEWER", member("VIEWER", "VIEWER"),
                "OUTSIDER", member(null, "BI_DEVELOPER"));
        Map<String, List<Integer>> expected = Map.of(
                // read, run, save, versions, publish, create
                "ADMIN", List.of(200, 200, 200, 200, 204, 201),
                "CONTRIBUTOR", List.of(200, 200, 200, 200, 403, 201),
                "VIEWER", List.of(200, 200, 403, 403, 403, 403),
                "OUTSIDER", List.of(404, 404, 404, 404, 404, 404));
        expected.forEach((who, statuses) -> {
            MockHttpSession s = users.get(who);
            List<Integer> actual = List.of(
                    get(s, "/api/reports/" + id).getResponse().getStatus(),
                    post(s, "/api/reports/" + id + "/run", Map.of()).getResponse().getStatus(),
                    put(s, "/api/reports/" + id, report(workspace, ds, unique("Matrix"), "BAR")).getResponse()
                            .getStatus(),
                    get(s, "/api/reports/" + id + "/versions").getResponse().getStatus(),
                    post(s, "/api/reports/" + id + "/publish", Map.of()).getResponse().getStatus(),
                    post(s, "/api/reports", report(workspace, ds, unique("New"), "BAR")).getResponse().getStatus());
            assertThat(actual).as(who).isEqualTo(statuses);
        });
        assertThat(delete(users.get("OUTSIDER"), "/api/reports/" + id)).hasStatus(404);
        assertThat(delete(users.get("VIEWER"), "/api/reports/" + id)).hasStatus(403);
        assertThat(delete(users.get("ADMIN"), "/api/reports/" + id)).hasStatus(204);
    }

    private java.util.List<String> names(MockHttpSession session) {
        java.util.List<String> names = new java.util.ArrayList<>();
        body(get(session, "/api/reports?workspaceId=" + workspace), 200).forEach(r -> names.add(r.get("name")
                .asString()));
        return names;
    }
}
