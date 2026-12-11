package com.easybi.identity;

import com.easybi.IntegrationTest;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

class SecurityIT extends IntegrationTest {

    @Autowired
    JdbcClient platform;

    @Test
    void apiRequiresSignInAndAnswers401NotARedirect() {
        assertThat(mvc.get().uri("/api/catalog/overview")).hasStatus(401);
        assertThat(mvc.get().uri("/api/auth/me")).hasStatus(401);
        assertThat(mvc.get().uri("/actuator/health")).hasStatusOk();
    }

    @Test
    void signInNeedsCsrfToken() {
        assertThat(mvc.post().uri("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("username", "admin", "password", "test-admin-password")))).hasStatus(403);
    }

    @Test
    void wrongPasswordIsRejectedAndRepeatedFailuresAreBlocked() {
        MockHttpSession admin = loginAsAdmin();
        String username = unique("guess");
        createUser(admin, username, "ANALYST");

        for (int i = 0; i < LoginAttemptLimiter.MAX_FAILURES; i++) {
            assertThat(attemptLogin(username, "not-the-password")).isEqualTo(401);
        }
        assertThat(attemptLogin(username, TEST_PASSWORD)).as("blocked even with the right password").isEqualTo(429);
        assertThat(platform.sql("select count(*) from audit_event where actor = ? and action = 'LOGIN' "
                + "and outcome = 'FAILURE'").param(username).query(Long.class).single())
                .isEqualTo(LoginAttemptLimiter.MAX_FAILURES);
    }

    @Test
    void meReturnsTheSignedInUserWithRoles() {
        MockHttpSession admin = loginAsAdmin();
        assertThat(mvc.get().uri("/api/auth/me").session(admin)).hasStatusOk().bodyJson()
                .extractingPath("$.roles").asArray().contains("PLATFORM_ADMIN", "DATA_ADMIN");
    }

    @Test
    void viewersCannotReadTheCatalogOrAdministerAnything() {
        MockHttpSession admin = loginAsAdmin();
        String username = unique("viewer");
        createUser(admin, username, "VIEWER");
        MockHttpSession viewer = login(username, TEST_PASSWORD);

        assertThat(mvc.get().uri("/api/auth/me").session(viewer)).hasStatusOk();
        assertThat(mvc.get().uri("/api/catalog/overview").session(viewer)).hasStatus(403);
        assertThat(mvc.get().uri("/api/admin/users").session(viewer)).hasStatus(403);
        assertThat(mvc.get().uri("/api/source").session(viewer)).hasStatus(403);
        assertThat(mvc.post().uri("/api/catalog/scans").session(viewer).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"FULL\"}")).hasStatus(403);
    }

    @Test
    void analystsCanReadTheCatalogButNotStartScans() {
        MockHttpSession admin = loginAsAdmin();
        String username = unique("analyst");
        createUser(admin, username, "ANALYST");
        MockHttpSession analyst = login(username, TEST_PASSWORD);

        assertThat(mvc.get().uri("/api/catalog/overview").session(analyst)).hasStatusOk();
        assertThat(mvc.get().uri("/api/catalog/search").param("q", "customer").session(analyst)).hasStatusOk();
        assertThat(mvc.post().uri("/api/catalog/scans").session(analyst).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"type\":\"FULL\"}")).hasStatus(403);
    }

    @Test
    void roleChangesAndDisablingTakeEffectOnTheNextRequest() {
        MockHttpSession admin = loginAsAdmin();
        String username = unique("changing");
        long id = createUser(admin, username, "ANALYST");
        MockHttpSession user = login(username, TEST_PASSWORD);
        assertThat(mvc.get().uri("/api/catalog/overview").session(user)).hasStatusOk();

        assertThat(mvc.put().uri("/api/admin/users/" + id + "/roles").session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"VIEWER\"]}")).hasStatus(204);
        assertThat(mvc.get().uri("/api/catalog/overview").session(user)).as("downgraded without signing in again")
                .hasStatus(403);

        assertThat(mvc.put().uri("/api/admin/users/" + id + "/enabled").session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")).hasStatus(204);
        assertThat(mvc.get().uri("/api/auth/me").session(user)).as("disabled user is signed out").hasStatus(401);
        assertThat(attemptLogin(username, TEST_PASSWORD)).isEqualTo(401);
    }

    @Test
    void adminsCannotLockThemselvesOut() {
        MockHttpSession admin = loginAsAdmin();
        long adminId = platform.sql("select id from app_user where username = 'admin'").query(Long.class).single();
        assertThat(mvc.put().uri("/api/admin/users/" + adminId + "/enabled").session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")).hasStatus(400);
        assertThat(mvc.put().uri("/api/admin/users/" + adminId + "/roles").session(admin).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"ANALYST\"]}")).hasStatus(400);
    }

    @Test
    void userCreationIsValidatedAndAudited() {
        MockHttpSession admin = loginAsAdmin();
        assertThat(mvc.post().uri("/api/admin/users").session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("username", unique("weak"), "password", "short", "roles", new String[] {"VIEWER"}))))
                .hasStatus(400);
        assertThat(mvc.post().uri("/api/admin/users").session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("username", unique("bad"), "password", TEST_PASSWORD, "roles",
                        new String[] {"SUPERUSER"})))).hasStatus(400);

        String username = unique("audited");
        createUser(admin, username, "VIEWER");
        assertThat(mvc.post().uri("/api/admin/users").session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("username", username.toUpperCase(), "password", TEST_PASSWORD, "roles",
                        new String[] {"VIEWER"})))).as("usernames are case-insensitive").hasStatus(409);
        assertThat(platform.sql("select count(*) from audit_event where action = 'USER_CREATED' "
                + "and details ->> 'username' = ?").param(username).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void logoutEndsTheSession() {
        MockHttpSession admin = loginAsAdmin();
        assertThat(mvc.post().uri("/api/auth/logout").session(admin).with(csrf())).hasStatusOk()
                .bodyJson().extractingPath("$.redirectUrl").isNull();
        assertThat(mvc.get().uri("/api/auth/me").session(admin)).hasStatus(401);
    }

    @Test
    void errorsDoNotLeakInternals() {
        MockHttpSession admin = loginAsAdmin();
        assertThat(mvc.get().uri("/api/catalog/tables/not-a-number").session(admin)).hasStatus(400)
                .bodyJson().extractingPath("$.detail").isEqualTo("The request is not valid");
        assertThat(mvc.get().uri("/api/catalog/tables/999999999").session(admin)).hasStatus(404);
    }

    private int attemptLogin(String username, String password) {
        return mvc.post().uri("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("username", username, "password", password))).exchange()
                .getResponse().getStatus();
    }
}
