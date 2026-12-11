package com.easybi.identity.oidc;

import com.easybi.IntegrationTest;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.util.EnumSet;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/** The application in Keycloak mode (the provider itself is never contacted by these checks). */
@TestPropertySource(properties = {
        "easybi.auth.mode=OIDC",
        "easybi.auth.oidc.issuer-uri=http://127.0.0.1:9/realms/none",
        "easybi.auth.oidc.client-id=easybi-web",
        "easybi.auth.oidc.client-secret=unused",
        "easybi.auth.oidc.app-url=http://localhost:4200"})
class OidcModeIT extends IntegrationTest {

    @Autowired
    JdbcClient platform;

    @Test
    void theWebAppIsToldToSendUsersToKeycloak() {
        assertThat(mvc.get().uri("/api/auth/config")).hasStatusOk().bodyJson()
                .extractingPath("$.loginUrl").isEqualTo("/oauth2/authorization/keycloak");
    }

    @Test
    void passwordSignInIsSwitchedOff() {
        assertThat(mvc.post().uri("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("username", "admin", "password", "whatever-password")))).hasStatus(404);
        assertThat(platform.sql("select count(*) from app_user where username = 'admin'").query(Long.class).single())
                .as("no bootstrap administrator in OIDC mode").isZero();
    }

    @Test
    void usersAndRolesCannotBeEditedInEasyBi() {
        long id = platform.sql("""
                        insert into app_user (username, display_name, idp_subject) values ('kc.admin', 'KC', 'kc-1')
                        returning id""").query(Long.class).single();
        platform.sql("insert into app_user_role values (?, 'PLATFORM_ADMIN')").param(id).update();
        AppUser admin = new AppUser(id, "kc.admin", "KC", "", true, EnumSet.of(Role.PLATFORM_ADMIN));
        var auth = authentication(UsernamePasswordAuthenticationToken.authenticated(admin, null, admin.getAuthorities()));

        assertThat(mvc.post().uri("/api/admin/users").with(auth).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("username", "x1", "password", "long-enough-password", "roles",
                        new String[] {"VIEWER"})))).hasStatus(409);
        assertThat(mvc.put().uri("/api/admin/users/" + id + "/roles").with(auth).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"VIEWER\"]}")).hasStatus(409);
        assertThat(mvc.get().uri("/api/admin/users").with(auth)).hasStatusOk();
    }

    @Test
    void signOutStillEndsTheSessionWhenKeycloakIsUnreachable() {
        long id = platform.sql("""
                        insert into app_user (username, display_name, idp_subject) values ('kc.user', 'KC', 'kc-2')
                        returning id""").query(Long.class).single();
        platform.sql("insert into app_user_role values (?, 'VIEWER')").param(id).update();
        AppUser user = new AppUser(id, "kc.user", "KC", "", true, EnumSet.of(Role.VIEWER));
        assertThat(mvc.post().uri("/api/auth/logout").with(csrf())
                .with(authentication(UsernamePasswordAuthenticationToken.authenticated(user, null,
                        user.getAuthorities())))).hasStatusOk().bodyJson().extractingPath("$.redirectUrl").isNull();
    }
}
