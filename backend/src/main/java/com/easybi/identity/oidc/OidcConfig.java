package com.easybi.identity.oidc;

import com.easybi.identity.AuthProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.web.context.SecurityContextRepository;

/** Beans for Keycloak / OIDC sign-in, present only when {@code easybi.auth.mode=OIDC} (the default). */
@Configuration
@ConditionalOnProperty(name = "easybi.auth.mode", havingValue = "OIDC", matchIfMissing = true)
public class OidcConfig {

    @Bean
    LazyClientRegistrationRepository clientRegistrationRepository(AuthProperties auth) {
        return new LazyClientRegistrationRepository(auth.oidc());
    }

    /** Provider tokens live in the server-side session only; the browser never sees them. */
    @Bean
    OAuth2AuthorizedClientRepository authorizedClientRepository() {
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    @Bean
    OidcLoginHandlers oidcLoginHandlers(OidcUserProvisioner provisioner, SecurityContextRepository contextRepository,
                                        AuthProperties auth) {
        return new OidcLoginHandlers(provisioner, contextRepository, auth.oidc().appUrl());
    }
}
