package com.easybi.workspace;

import com.easybi.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

class WorkspaceIT extends IntegrationTest {

    @Test
    void membershipDecidesWhoSeesAndManagesAWorkspace() {
        MockHttpSession admin = loginAsAdmin();
        String devName = unique("dev");
        String analystName = unique("analyst");
        createUser(admin, devName, "BI_DEVELOPER");
        long analystId = createUser(admin, analystName, "ANALYST");
        MockHttpSession dev = login(devName, TEST_PASSWORD);
        MockHttpSession analyst = login(analystName, TEST_PASSWORD);

        String name = unique("Finance");
        long id = createWorkspace(dev, name);
        assertThat(mvc.get().uri("/api/workspaces/" + id).session(dev)).hasStatusOk().bodyJson()
                .extractingPath("$.workspace.myRole").isEqualTo("ADMIN");

        // Outsiders neither see nor can probe it.
        assertThat(listNames(analyst)).doesNotContain(name);
        assertThat(mvc.get().uri("/api/workspaces/" + id).session(analyst)).hasStatus(404);
        assertThat(setMember(analyst, id, analystId, "ADMIN")).as("cannot add yourself").isEqualTo(404);

        // Added as a viewer: sees it, still cannot manage it.
        assertThat(setMember(dev, id, analystId, "VIEWER")).isEqualTo(204);
        assertThat(listNames(analyst)).contains(name);
        assertThat(setMember(analyst, id, analystId, "ADMIN")).isEqualTo(403);

        // Platform admins see every workspace.
        assertThat(listNames(admin)).contains(name);

        assertThat(mvc.delete().uri("/api/workspaces/" + id + "/members/" + analystId).session(dev).with(csrf()))
                .hasStatus(204);
        assertThat(listNames(analyst)).doesNotContain(name);
    }

    @Test
    void aWorkspaceAlwaysKeepsAnAdministrator() {
        MockHttpSession admin = loginAsAdmin();
        String devName = unique("owner");
        long devId = createUser(admin, devName, "BI_DEVELOPER");
        MockHttpSession dev = login(devName, TEST_PASSWORD);
        long id = createWorkspace(dev, unique("Ops"));

        assertThat(setMember(dev, id, devId, "VIEWER")).isEqualTo(400);
        assertThat(mvc.delete().uri("/api/workspaces/" + id + "/members/" + devId).session(dev).with(csrf()))
                .hasStatus(400);
    }

    @Test
    void onlyBuildersCreateWorkspacesAndNamesAreUnique() {
        MockHttpSession admin = loginAsAdmin();
        String viewerName = unique("viewer");
        createUser(admin, viewerName, "VIEWER");
        MockHttpSession viewer = login(viewerName, TEST_PASSWORD);
        assertThat(create(viewer, unique("Nope")).getResponse().getStatus()).isEqualTo(403);

        String name = unique("Sales");
        createWorkspace(admin, name);
        assertThat(create(admin, name.toLowerCase()).getResponse().getStatus()).isEqualTo(409);
        assertThat(create(admin, " ").getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void archivedWorkspacesDisappear() {
        MockHttpSession admin = loginAsAdmin();
        String name = unique("Temp");
        long id = createWorkspace(admin, name);
        assertThat(mvc.delete().uri("/api/workspaces/" + id).session(admin).with(csrf())).hasStatus(204);
        assertThat(listNames(admin)).doesNotContain(name);
        assertThat(create(admin, name).getResponse().getStatus()).as("name is free again").isEqualTo(201);
    }

    private MvcTestResult create(MockHttpSession session, String name) {
        return mvc.post().uri("/api/workspaces").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("name", name))).exchange();
    }

    private long createWorkspace(MockHttpSession session, String name) {
        MvcTestResult result = create(session, name);
        assertThat(result).hasStatus(201);
        return json.readTree(result.getResponse().getContentAsByteArray()).get("id").asLong();
    }

    private int setMember(MockHttpSession session, long workspaceId, long userId, String role) {
        return mvc.put().uri("/api/workspaces/" + workspaceId + "/members/" + userId).session(session).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(toJson(Map.of("role", role))).exchange()
                .getResponse().getStatus();
    }

    private java.util.List<String> listNames(MockHttpSession session) {
        MvcTestResult result = mvc.get().uri("/api/workspaces").session(session).exchange();
        assertThat(result).hasStatusOk();
        java.util.List<String> names = new java.util.ArrayList<>();
        json.readTree(result.getResponse().getContentAsByteArray()).forEach(n -> names.add(n.get("name").asString()));
        return names;
    }
}
