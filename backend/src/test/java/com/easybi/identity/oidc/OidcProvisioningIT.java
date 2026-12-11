package com.easybi.identity.oidc;

import com.easybi.IntegrationTest;
import com.easybi.identity.AppUser;
import com.easybi.identity.Role;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What a Keycloak sign-in does to EasyBi's users (the provider's token is built by hand here). */
class OidcProvisioningIT extends IntegrationTest {

    @Autowired
    OidcUserProvisioner provisioner;

    @Autowired
    JdbcClient platform;

    private static OidcUser token(String subject, String username, List<String> roles, Map<String, Object> extra) {
        Map<String, Object> claims = new HashMap<>(extra);
        claims.put("sub", subject);
        claims.put("preferred_username", username);
        claims.put("name", "Nora North");
        claims.put("roles", roles);
        claims.put("nonce", "n-123");
        OidcIdToken idToken = new OidcIdToken("token-value", Instant.now(), Instant.now().plusSeconds(300), claims);
        return new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), idToken, "preferred_username");
    }

    @Test
    void firstSignInCreatesTheUserWithRolesAndClaims() {
        String username = unique("nora");
        String subject = unique("sub");
        AppUser user = provisioner.provision(token(subject, username, List.of("ANALYST", "offline_access"),
                Map.of("branch", List.of("B001", "B002"))));

        assertThat(user.username()).isEqualTo(username);
        assertThat(user.roles()).containsExactly(Role.ANALYST);
        assertThat(user.displayName()).isEqualTo("Nora North");
        String claims = platform.sql("select idp_claims::text from app_user where id = ?").param(user.id())
                .query(String.class).single();
        assertThat(claims).contains("B001").doesNotContain("nonce");
        assertThat(platform.sql("select password_hash from app_user where id = ?").param(user.id())
                .query(String.class).optional()).as("no local password").isEmpty();
    }

    @Test
    void laterSignInsRefreshRolesFromTheProvider() {
        String username = unique("riley");
        String subject = unique("sub");
        AppUser first = provisioner.provision(token(subject, username, List.of("ANALYST"), Map.of()));
        AppUser second = provisioner.provision(token(subject, username, List.of("VIEWER", "AUDITOR"), Map.of()));

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.roles()).containsExactlyInAnyOrder(Role.VIEWER, Role.AUDITOR);
        assertThat(platform.sql("select count(*) from audit_event where action = 'USER_ROLES_CHANGED' "
                + "and object_id = ?").param(String.valueOf(first.id())).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    void anExistingLocalAccountIsLinkedByUsername() {
        MockHttpSession admin = loginAsAdmin();
        String username = unique("local");
        long localId = createUser(admin, username, "VIEWER");

        AppUser linked = provisioner.provision(token(unique("sub"), username, List.of("ANALYST"), Map.of()));
        assertThat(linked.id()).isEqualTo(localId);

        assertThatThrownBy(() -> provisioner.provision(token(unique("other"), username, List.of("ANALYST"), Map.of())))
                .as("a second identity cannot take over a linked username")
                .isInstanceOf(OidcUserProvisioner.AccessRefusedException.class);
    }

    @Test
    void usersWithoutAnEasyBiRoleOrDisabledInEasyBiAreRefused() {
        assertThatThrownBy(() -> provisioner.provision(token(unique("sub"), unique("norole"),
                List.of("offline_access", "uma_authorization"), Map.of())))
                .isInstanceOf(OidcUserProvisioner.AccessRefusedException.class)
                .hasMessageContaining("no EasyBi role");

        String subject = unique("sub");
        AppUser user = provisioner.provision(token(subject, unique("off"), List.of("ANALYST"), Map.of()));
        platform.sql("update app_user set enabled = false where id = ?").param(user.id()).update();
        assertThatThrownBy(() -> provisioner.provision(token(subject, user.username(), List.of("ANALYST"), Map.of())))
                .isInstanceOf(OidcUserProvisioner.AccessRefusedException.class).hasMessageContaining("disabled");
    }

    @Test
    void roleNamesCanCarryAPrefix() {
        assertThat(OidcUserProvisioner.mapRoles(List.of("easybi_analyst", "easybi-bi-developer", "ANALYST", "other"),
                "easybi_")).containsExactly(Role.ANALYST);
        assertThat(OidcUserProvisioner.mapRoles(List.of("bi-developer", "data_steward"), ""))
                .containsExactlyInAnyOrder(Role.BI_DEVELOPER, Role.DATA_STEWARD);
    }
}
