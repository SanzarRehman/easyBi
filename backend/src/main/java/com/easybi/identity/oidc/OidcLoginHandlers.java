package com.easybi.identity.oidc;

import com.easybi.identity.AppUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.context.SecurityContextRepository;

/**
 * What happens when the browser comes back from Keycloak. On success the provider identity is replaced in the
 * session by the EasyBi user (so the rest of the application sees one kind of principal whatever the sign-in
 * method), and the ID token is kept for single sign-out. Every outcome ends with a redirect to the web app.
 */
public class OidcLoginHandlers implements AuthenticationSuccessHandler, AuthenticationFailureHandler {

    public static final String ID_TOKEN_SESSION_ATTRIBUTE = OidcLoginHandlers.class.getName() + ".ID_TOKEN";
    private static final Logger log = LoggerFactory.getLogger(OidcLoginHandlers.class);

    private final OidcUserProvisioner provisioner;
    private final SecurityContextRepository contextRepository;
    private final String appUrl;

    public OidcLoginHandlers(OidcUserProvisioner provisioner, SecurityContextRepository contextRepository,
                             String appUrl) {
        this.provisioner = provisioner;
        this.contextRepository = contextRepository;
        this.appUrl = appUrl.endsWith("/") ? appUrl.substring(0, appUrl.length() - 1) : appUrl;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException {
        OidcUser oidcUser = (OidcUser) authentication.getPrincipal();
        AppUser user;
        try {
            user = provisioner.provision(oidcUser).withoutPassword();
        } catch (OidcUserProvisioner.AccessRefusedException e) {
            signOutLocally(request);
            response.sendRedirect(appUrl + "/login?error=" + URLEncoder.encode(e.getMessage(), StandardCharsets.UTF_8));
            return;
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, user.getAuthorities()));
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);
        request.getSession().setAttribute(ID_TOKEN_SESSION_ATTRIBUTE, oidcUser.getIdToken().getTokenValue());
        response.sendRedirect(appUrl + "/");
    }

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
                                        AuthenticationException exception) throws IOException {
        log.warn("Sign-in through the identity provider failed: {}", exception.getMessage());
        signOutLocally(request);
        response.sendRedirect(appUrl + "/login?error=" + URLEncoder.encode("Sign-in failed. Please try again.",
                StandardCharsets.UTF_8));
    }

    private static void signOutLocally(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }
}
