package com.easybi.identity.oidc;

import com.easybi.identity.AuthProperties;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

/**
 * Reads the provider's discovery document on first use rather than at startup, and retries until it succeeds, so
 * EasyBi starts (and keeps serving signed-in users) while Keycloak is briefly unavailable.
 */
public class LazyClientRegistrationRepository implements ClientRegistrationRepository {

    private static final Logger log = LoggerFactory.getLogger(LazyClientRegistrationRepository.class);

    private final AuthProperties.Oidc config;
    private final AtomicReference<ClientRegistration> registration = new AtomicReference<>();

    public LazyClientRegistrationRepository(AuthProperties.Oidc config) {
        if (config.issuerUri() == null || config.issuerUri().isBlank()
                || config.clientId() == null || config.clientId().isBlank()) {
            throw new IllegalStateException(
                    "OIDC sign-in needs EASYBI_OIDC_ISSUER_URI and EASYBI_OIDC_CLIENT_ID (or set EASYBI_AUTH_MODE=LOCAL)");
        }
        this.config = config;
    }

    @Override
    public ClientRegistration findByRegistrationId(String registrationId) {
        if (!config.registrationId().equals(registrationId)) {
            return null;
        }
        ClientRegistration current = registration.get();
        if (current != null) {
            return current;
        }
        try {
            ClientRegistration loaded = ClientRegistrations.fromIssuerLocation(config.issuerUri())
                    .registrationId(config.registrationId())
                    .clientId(config.clientId())
                    .clientSecret(config.clientSecret())
                    .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                    .scope(config.scopes())
                    .userNameAttributeName(config.usernameClaim())
                    .build();
            registration.compareAndSet(null, loaded);
            return registration.get();
        } catch (RuntimeException e) {
            log.error("Cannot read the identity provider configuration from {}: {}", config.issuerUri(), e.getMessage());
            throw e;
        }
    }

    /** The provider's sign-out endpoint, once discovery has succeeded. */
    public String endSessionEndpoint() {
        ClientRegistration current = findByRegistrationId(config.registrationId());
        Object endpoint = current.getProviderDetails().getConfigurationMetadata().get("end_session_endpoint");
        return endpoint == null ? null : endpoint.toString();
    }
}
