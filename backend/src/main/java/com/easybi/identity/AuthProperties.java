package com.easybi.identity;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How users sign in (IAM-01).
 *
 * <p>{@code OIDC}: through Keycloak or another OpenID Connect provider; roles and access attributes come from the
 * provider's token at every sign-in. {@code LOCAL}: EasyBi's own accounts and passwords (development, tests, or a
 * deliberate break-glass setup).
 */
@ConfigurationProperties("easybi.auth")
public record AuthProperties(Mode mode, Oidc oidc) {

    public enum Mode { LOCAL, OIDC }

    public AuthProperties {
        mode = mode == null ? Mode.OIDC : mode;
        oidc = oidc == null ? new Oidc(null, null, null, null, null, null, null, null, null) : oidc;
    }

    public boolean isOidc() {
        return mode == Mode.OIDC;
    }

    /**
     * @param roleClaim     dotted path to the list of role names in the ID token, e.g. {@code roles} or
     *                      {@code resource_access.easybi-web.roles}
     * @param rolePrefix    prefix on provider role names, stripped before matching EasyBi roles (e.g. {@code easybi_})
     * @param usernameClaim the claim used as the EasyBi username
     * @param appUrl        where the browser goes after signing in or out (the web application)
     */
    public record Oidc(String issuerUri, String clientId, String clientSecret, List<String> scopes, String roleClaim,
                       String rolePrefix, String usernameClaim, String appUrl, String registrationId) {

        public Oidc {
            scopes = scopes == null || scopes.isEmpty() ? List.of("openid", "profile", "email") : List.copyOf(scopes);
            roleClaim = blank(roleClaim) ? "roles" : roleClaim;
            rolePrefix = rolePrefix == null ? "" : rolePrefix;
            usernameClaim = blank(usernameClaim) ? "preferred_username" : usernameClaim;
            appUrl = blank(appUrl) ? "/" : appUrl;
            registrationId = blank(registrationId) ? "keycloak" : registrationId;
        }

        private static boolean blank(String value) {
            return value == null || value.isBlank();
        }
    }
}
