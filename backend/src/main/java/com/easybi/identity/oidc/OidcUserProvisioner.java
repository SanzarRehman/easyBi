package com.easybi.identity.oidc;

import com.easybi.audit.AuditService;
import com.easybi.identity.AppUser;
import com.easybi.identity.AuthProperties;
import com.easybi.identity.Role;
import com.easybi.identity.UserRepository;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a successful Keycloak sign-in into an EasyBi user: creates the user on first sign-in, links an existing
 * local account with the same username, and refreshes roles and attribute claims from the token every time.
 * The identity provider is authoritative for roles; a user with no EasyBi role is refused.
 */
@Service
public class OidcUserProvisioner {

    /** Why a sign-in was refused, safe to show to the user. */
    public static class AccessRefusedException extends RuntimeException {
        public AccessRefusedException(String message) {
            super(message);
        }
    }

    private static final Set<String> TOKEN_CLAIMS_NOT_STORED =
            Set.of("nonce", "at_hash", "c_hash", "auth_time", "iat", "exp", "nbf", "jti", "sid", "session_state",
                    "azp", "aud", "typ", "acr", "iss");

    private final UserRepository users;
    private final AuthProperties.Oidc config;
    private final JsonMapper json;
    private final AuditService audit;

    public OidcUserProvisioner(UserRepository users, AuthProperties auth, JsonMapper json, AuditService audit) {
        this.users = users;
        this.config = auth.oidc();
        this.json = json;
        this.audit = audit;
    }

    @Transactional
    public AppUser provision(OidcUser oidcUser) {
        String subject = oidcUser.getSubject();
        Map<String, Object> claims = storedClaims(oidcUser.getClaims());
        String username = Optional.ofNullable(oidcUser.getClaimAsString(config.usernameClaim()))
                .filter(u -> !u.isBlank()).orElse(subject);
        Set<Role> roles = mapRoles(ClaimPaths.values(oidcUser.getClaims(), config.roleClaim()), config.rolePrefix());
        if (roles.isEmpty()) {
            audit.record(username, "LOGIN", "USER", null, AuditService.Outcome.DENIED,
                    Map.of("method", "OIDC", "reason", "no EasyBi role"));
            throw new AccessRefusedException("Your account has no EasyBi role. Ask an administrator for access.");
        }
        String displayName = Optional.ofNullable(oidcUser.getFullName()).filter(n -> !n.isBlank()).orElse(username);
        String claimsJson = json.writeValueAsString(claims);

        Optional<AppUser> existing = users.findByIdpSubject(subject)
                .or(() -> users.findByUsername(username).filter(u -> users.idpSubjectOf(u.id()).isEmpty()));
        long id;
        if (existing.isPresent()) {
            AppUser user = existing.get();
            if (!user.enabled()) {
                audit.record(username, "LOGIN", "USER", user.id(), AuditService.Outcome.DENIED,
                        Map.of("method", "OIDC", "reason", "disabled in EasyBi"));
                throw new AccessRefusedException("Your EasyBi account is disabled.");
            }
            id = user.id();
            users.updateFromIdentityProvider(id, subject, username, displayName, claimsJson);
            if (!user.roles().equals(roles)) {
                users.replaceRoles(id, roles);
                audit.record("system", "USER_ROLES_CHANGED", "USER", id,
                        Map.of("username", username, "from", user.roles(), "to", roles, "source", "OIDC"));
            }
        } else {
            if (users.existsByUsername(username)) {
                // Another identity already owns this username; never merge two different people.
                audit.record(username, "LOGIN", "USER", null, AuditService.Outcome.DENIED,
                        Map.of("method", "OIDC", "reason", "username linked to a different identity"));
                throw new AccessRefusedException("This username is already linked to a different account.");
            }
            id = users.createFromIdentityProvider(subject, username, displayName, claimsJson, roles);
            audit.record("system", "USER_CREATED", "USER", id,
                    Map.of("username", username, "roles", roles, "source", "OIDC"));
        }
        audit.record(username, "LOGIN", "USER", id, Map.of("method", "OIDC"));
        return new AppUser(id, username, displayName, "", true, roles);
    }

    static Set<Role> mapRoles(List<String> providerRoles, String prefix) {
        EnumSet<Role> roles = EnumSet.noneOf(Role.class);
        for (String providerRole : providerRoles) {
            String name = providerRole;
            if (!prefix.isEmpty()) {
                if (!name.toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                name = name.substring(prefix.length());
            }
            String normalized = name.trim().toUpperCase(Locale.ROOT).replace('-', '_');
            for (Role role : Role.values()) {
                if (role.name().equals(normalized)) {
                    roles.add(role);
                }
            }
        }
        return roles;
    }

    /** Identity claims kept for access attributes; token mechanics (expiry, nonce, ...) are dropped. */
    static Map<String, Object> storedClaims(Map<String, Object> claims) {
        Map<String, Object> kept = new LinkedHashMap<>();
        claims.forEach((key, value) -> {
            if (!TOKEN_CLAIMS_NOT_STORED.contains(key)) {
                kept.put(key, value instanceof Collection<?> c ? List.copyOf(c) : value);
            }
        });
        return kept;
    }
}
