package com.utp.integrations.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/** Traccar proves itself with a shared secret, checked before the body is read. */
@Configuration
class IngestSecurityConfiguration {

    @Bean
    @Order(1)
    SecurityFilterChain ingestSecurity(HttpSecurity http, @Value("${utp.traccar.secret}") String secret) throws Exception {
        if (secret.isBlank()) {
            throw new IllegalArgumentException("utp.traccar.secret is empty, so anyone could submit positions");
        }
        var expected = secret.getBytes(StandardCharsets.UTF_8);
        return http.securityMatcher("/internal/**")
                .authorizeHttpRequests(requests -> requests.anyRequest().access((authentication, context) -> {
                    var given = context.getRequest().getHeader("X-Traccar-Secret");
                    return new AuthorizationDecision(given != null
                            && MessageDigest.isEqual(expected, given.getBytes(StandardCharsets.UTF_8)));
                }))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .build();
    }
}
