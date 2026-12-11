package com.easybi.identity;

import com.easybi.identity.oidc.OidcLoginHandlers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Session-cookie authentication for the browser application (IAM-01, IAM-04).
 *
 * <p>Every /api route needs a signed-in user except sign-in itself; finer rules are {@code @PreAuthorize} checks on
 * the endpoints. Unauthenticated API calls get 401, never a redirect. CSRF protection uses the cookie-to-header
 * pattern Angular supports out of the box (XSRF-TOKEN cookie, X-XSRF-TOKEN header).
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SessionUserRefreshFilter refreshFilter,
                                            AuthProperties auth, ObjectProvider<OidcLoginHandlers> oidcHandlers,
                                            ObjectProvider<OAuth2AuthorizedClientRepository> authorizedClients,
                                            JsonMapper json)
            throws Exception {
        if (auth.isOidc()) {
            // Browser goes to /oauth2/authorization/{registrationId}; Keycloak returns to /login/oauth2/code/*.
            OidcLoginHandlers handlers = oidcHandlers.getObject();
            http.oauth2Login(oauth -> oauth
                    .authorizedClientRepository(authorizedClients.getObject())
                    .successHandler(handlers)
                    .failureHandler(handlers));
        }
        http
                .authorizeHttpRequests(rules -> rules
                        .requestMatchers("/api/auth/login", "/api/auth/csrf", "/api/auth/config").permitAll()
                        .requestMatchers("/oauth2/authorization/**", "/login/oauth2/code/**").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .csrf(csrf -> csrf.spa())
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                        .sessionFixation(fixation -> fixation.changeSessionId()))
                .securityContext(context -> context.securityContextRepository(securityContextRepository()))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED))
                        .accessDeniedHandler(new CsrfAwareAccessDeniedHandler(json)))
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .frameOptions(frame -> frame.deny()))
                .addFilterAfter(refreshFilter, SecurityContextHolderFilter.class);
        return http.build();
    }

    /** The refresh filter belongs inside the security chain only, not also as a plain servlet filter. */
    @Bean
    FilterRegistrationBean<SessionUserRefreshFilter> refreshFilterRegistration(SessionUserRefreshFilter filter) {
        FilterRegistrationBean<SessionUserRefreshFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(UserService userService, PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userService);
        provider.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(provider);
    }
}
