package com.pesabook.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.pesabook.api.ApiError;
import com.pesabook.ratelimit.RateLimitFilter;
import com.pesabook.ratelimit.RateLimiter;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;

/**
 * Every /v1 endpoint needs a bearer token, and each one needs a scope.
 *
 * Tokens are HS256 JWTs checked against a shared secret, with a fixed issuer
 * and audience. Behind a real identity provider (Entra ID, Keycloak) the
 * decoder would instead be built from the provider's JWKS and nothing else
 * here would change: the rules below only look at scopes and the subject.
 */
@Configuration
public class SecurityConfig {

    public static final String ISSUER = "pesabook";
    public static final String AUDIENCE = "pesabook-api";

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    SecurityFilterChain api(HttpSecurity http, ObjectMapper json, RateLimiter limiter) throws Exception {
        var bearer = new BearerTokenAuthenticationEntryPoint();
        http
                // A stateless API with no cookies has no session for CSRF to ride on.
                .csrf(c -> c.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health/**", "/docs/**", "/swagger-ui/**",
                                "/v3/api-docs/**").permitAll()
                        // Spring Boot forwards errors here. Guarding it would turn
                        // a 404 or 500 into a 401 or 403 and hide the real answer.
                        .requestMatchers("/error").permitAll()
                        .requestMatchers(HttpMethod.POST, "/v1/demo/tokens").permitAll()
                        // Deciding on held money and undoing settled money are
                        // the reviewer's calls, not the sender's.
                        .requestMatchers(HttpMethod.POST, "/v1/transfers/*/decision",
                                "/v1/transfers/*/reversals").hasAuthority(scope(Scopes.REVIEW))
                        .requestMatchers(HttpMethod.GET, "/v1/transfers")
                                .hasAuthority(scope(Scopes.REVIEW))
                        .requestMatchers(HttpMethod.POST, "/v1/**").hasAuthority(scope(Scopes.WRITE))
                        .requestMatchers(HttpMethod.GET, "/v1/**").hasAuthority(scope(Scopes.READ))
                        .anyRequest().denyAll())
                .oauth2ResourceServer(rs -> rs
                        .jwt(j -> { })
                        .authenticationEntryPoint((request, response, e) -> {
                            bearer.commence(request, response, e);   // keeps WWW-Authenticate
                            write(json, response, 401, ApiError.of("unauthenticated",
                                    "A valid bearer token is required"));
                        })
                        .accessDeniedHandler((request, response, e) ->
                                write(json, response, 403, ApiError.of("forbidden",
                                        "This token does not carry the scope this endpoint needs"))))
                .addFilterAfter(new RateLimitFilter(limiter, json), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    SecretKey jwtKey(@Value("${pesabook.auth.hmac-secret:}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0) {
            // Tokens then stop working at every restart, which is fine for a
            // sandbox and a reason to set the secret anywhere else.
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            log.warn("pesabook.auth.hmac-secret is not set: using a random key for this run only");
        } else if (bytes.length < 32) {
            throw new IllegalStateException("pesabook.auth.hmac-secret must be at least 32 bytes for HS256");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey key) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256).build();
        OAuth2TokenValidator<Jwt> audience = new JwtClaimValidator<List<String>>("aud",
                aud -> aud != null && aud.contains(AUDIENCE));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(ISSUER), audience));
        return decoder;
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey key) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    private static String scope(String scope) {
        return "SCOPE_" + scope;
    }

    private static void write(ObjectMapper json, HttpServletResponse response, int status, ApiError body)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), body);
    }
}
