package com.easybi.identity;

import com.easybi.audit.AuditService;
import com.easybi.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.Set;
import com.easybi.identity.oidc.LazyClientRegistrationRepository;
import com.easybi.identity.oidc.OidcLoginHandlers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Sign-in, sign-out and "who am I" for the browser application. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository contextRepository;
    private final LoginAttemptLimiter limiter;
    private final AuditService audit;
    private final AuthProperties auth;
    private final ObjectProvider<LazyClientRegistrationRepository> oidcRegistrations;

    public AuthController(AuthenticationManager authenticationManager, SecurityContextRepository contextRepository,
                          LoginAttemptLimiter limiter, AuditService audit, AuthProperties auth,
                          ObjectProvider<LazyClientRegistrationRepository> oidcRegistrations) {
        this.authenticationManager = authenticationManager;
        this.contextRepository = contextRepository;
        this.limiter = limiter;
        this.audit = audit;
        this.auth = auth;
        this.oidcRegistrations = oidcRegistrations;
    }

    /** How the web app should sign users in: its own form (LOCAL) or a redirect to Keycloak (OIDC). */
    public record AuthConfig(AuthProperties.Mode mode, String loginUrl) {
    }

    public record LogoutResult(String redirectUrl) {
    }

    @GetMapping("/config")
    public AuthConfig config() {
        return new AuthConfig(auth.mode(),
                auth.isOidc() ? "/oauth2/authorization/" + auth.oidc().registrationId() : null);
    }

    public record LoginRequest(@NotBlank @Size(max = 100) String username, @NotBlank @Size(max = 128) String password) {
    }

    public record Me(long id, String username, String displayName, Set<Role> roles) {
        static Me of(AppUser user) {
            return new Me(user.id(), user.username(), user.displayName(), user.roles());
        }
    }

    /** Issues the CSRF cookie before the first state-changing request (the sign-in itself). */
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName());
    }

    @PostMapping("/login")
    public Me login(@Valid @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        if (auth.isOidc()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Password sign-in is not enabled. Sign in with Keycloak.");
        }
        String address = request.getRemoteAddr();
        if (limiter.isBlocked(body.username(), address)) {
            audit.record(body.username(), "LOGIN", "USER", null, AuditService.Outcome.DENIED,
                    Map.of("reason", "too many failed attempts", "address", address));
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Too many failed sign-in attempts. Try again in 15 minutes.");
        }
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    UsernamePasswordAuthenticationToken.unauthenticated(body.username(), body.password()));
        } catch (AuthenticationException e) {
            limiter.recordFailure(body.username(), address);
            audit.record(body.username(), "LOGIN", "USER", null, AuditService.Outcome.FAILURE,
                    Map.of("address", address));
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Wrong username or password");
        }
        limiter.recordSuccess(body.username(), address);

        AppUser user = ((AppUser) authentication.getPrincipal()).withoutPassword();
        // New session id on sign-in, so a session id planted before sign-in is worthless.
        HttpSession existing = request.getSession(false);
        if (existing != null) {
            existing.invalidate();
        }
        request.getSession(true);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);

        audit.record(user.username(), "LOGIN", "USER", user.id(), Map.of("address", address));
        return Me.of(user);
    }

    /**
     * Ends the EasyBi session. With Keycloak, also returns the provider's sign-out URL: the browser must visit it to
     * end the Keycloak session too, otherwise the next sign-in would happen silently.
     */
    @PostMapping("/logout")
    public LogoutResult logout(@AuthenticationPrincipal AppUser user, HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        String idToken = session == null ? null
                : (String) session.getAttribute(OidcLoginHandlers.ID_TOKEN_SESSION_ATTRIBUTE);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        if (user != null) {
            audit.record(user.username(), "LOGOUT", "USER", user.id(), Map.of());
        }
        return new LogoutResult(auth.isOidc() ? providerLogoutUrl(idToken) : null);
    }

    private String providerLogoutUrl(String idToken) {
        LazyClientRegistrationRepository registrations = oidcRegistrations.getIfAvailable();
        if (registrations == null) {
            return null;
        }
        try {
            String endpoint = registrations.endSessionEndpoint();
            if (endpoint == null) {
                return null;
            }
            String appUrl = auth.oidc().appUrl();
            UriComponentsBuilder url = UriComponentsBuilder.fromUriString(endpoint)
                    .queryParam("client_id", auth.oidc().clientId())
                    .queryParam("post_logout_redirect_uri", appUrl.endsWith("/") ? appUrl : appUrl + "/");
            if (idToken != null) {
                url.queryParam("id_token_hint", idToken);
            }
            return url.encode().build().toUriString();
        } catch (RuntimeException e) {
            return null; // provider unreachable: the EasyBi session is still ended
        }
    }

    @GetMapping("/me")
    public Me me(@AuthenticationPrincipal AppUser user) {
        return Me.of(user);
    }
}
