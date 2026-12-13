package com.easybi.embed;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;

/**
 * The only API paths open without signing in besides sign-in itself: the public embed endpoints (authorised by their
 * token, checked in {@link EmbedTokenService}) and the frame-policy check for the web server. They never read or
 * create a session, so no cookie can act on them and CSRF does not apply; the frame headers are set per token by
 * {@link PublicEmbedController}. Every other path stays with the main chain in
 * {@link com.easybi.identity.SecurityConfig}.
 */
@Configuration
public class EmbedSecurityConfig {

    @Bean
    @Order(1)
    SecurityFilterChain publicEmbedChain(HttpSecurity http) throws Exception {
        http
                .securityMatcher("/api/embed/public/**", "/api/embed/frame-policy")
                .authorizeHttpRequests(rules -> rules.anyRequest().permitAll())
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .securityContext(context -> context
                        .securityContextRepository(new RequestAttributeSecurityContextRepository()))
                .requestCache(cache -> cache.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .headers(headers -> headers.frameOptions(frame -> frame.disable()));
        return http.build();
    }
}
