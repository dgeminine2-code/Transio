package com.transio.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.transio.user.AccountDirectory;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableConfigurationProperties(AuthProperties.class)
@EnableMethodSecurity
class AuthSecurity {
    record Principal(AccountDirectory.Account account, UUID sessionId) implements java.security.Principal {
        @Override
        public String getName() {
            return account.id().toString();
        }
    }

    @Bean
    Clock authClock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecretKey jwtSigningKey(AuthProperties properties) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(properties.signingKey());
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new IllegalStateException("TRANSIO_JWT_SECRET must be Base64 for at least 32 random bytes");
        }
        if (raw.length < 32) {
            throw new IllegalStateException("TRANSIO_JWT_SECRET must be Base64 for at least 32 random bytes");
        }
        return new SecretKeySpec(raw, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey key) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey key, Clock clock) {
        var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps,
                new JwtIssuerValidator(AccessTokens.ISSUER), jwt -> {
                    if (jwt.getAudience() != null && jwt.getAudience().contains(AccessTokens.AUDIENCE)
                            && "access".equals(jwt.getClaims().get("token_use"))
                            && jwt.getExpiresAt() != null && jwt.getExpiresAt().isAfter(clock.instant())) {
                        return OAuth2TokenValidatorResult.success();
                    }
                    return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
                }));
        return decoder;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, Environment env, JwtDecoder decoder,
            AccountDirectory accounts, SessionsRepository sessions, Clock clock, ObjectMapper json) throws Exception {
        AuthenticationEntryPoint unauthorized = (request, response, error) -> {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
            writeProblem(response, json, HttpStatus.UNAUTHORIZED, "Authentication required");
        };
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler((request, response, error) ->
                                writeProblem(response, json, HttpStatus.FORBIDDEN, "Access denied")))
                .authorizeHttpRequests(routes -> {
                    routes.requestMatchers(HttpMethod.GET, "/api/v1/health", "/actuator/health").permitAll();
                    if (env.acceptsProfiles(Profiles.of("(local | test) & !staging & !prod"))) {
                        routes.requestMatchers(HttpMethod.GET, "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**")
                                .permitAll();
                    }
                    routes.requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                            "/api/v1/auth/refresh").permitAll();
                    routes.requestMatchers(HttpMethod.GET, "/api/v1/auth/me").authenticated();
                    routes.requestMatchers(HttpMethod.POST, "/api/v1/auth/logout").authenticated();
                    routes.requestMatchers(HttpMethod.GET, "/api/v1/users/me",
                            "/api/v1/users/me/preferences", "/api/v1/users/me/usage").authenticated();
                    routes.requestMatchers(HttpMethod.PATCH, "/api/v1/users/me").authenticated();
                    routes.requestMatchers(HttpMethod.PUT, "/api/v1/users/me/preferences").authenticated();
                    routes.requestMatchers(HttpMethod.POST, "/api/v1/files").authenticated();
                    routes.requestMatchers(HttpMethod.GET, "/api/v1/files/{id}", "/api/v1/files/{id}/content").authenticated();
                    routes.requestMatchers(HttpMethod.DELETE, "/api/v1/files/{id}").authenticated();
                    routes.requestMatchers("/api/v1/admin/**").hasRole("ADMIN");
                    routes.anyRequest().denyAll();
                })
                .oauth2ResourceServer(resource -> resource.authenticationEntryPoint(unauthorized)
                        .jwt(jwt -> jwt.decoder(decoder).jwtAuthenticationConverter(token -> {
                            UUID accountId;
                            UUID sessionId;
                            try {
                                accountId = UUID.fromString(token.getSubject());
                                sessionId = UUID.fromString(token.getClaimAsString("sid"));
                            } catch (IllegalArgumentException | NullPointerException ex) {
                                throw new InvalidBearerTokenException("Invalid access token");
                            }
                            if (!sessions.existsByIdAndUserIdAndRevokedAtIsNullAndExpiresAtAfter(
                                    sessionId, accountId, clock.instant())) {
                                throw new InvalidBearerTokenException("Invalid session");
                            }
                            var account = accounts.findById(accountId)
                                    .filter(found -> found.status() == AccountDirectory.Status.ACTIVE)
                                    .orElseThrow(() -> new InvalidBearerTokenException("Invalid account"));
                            return UsernamePasswordAuthenticationToken.authenticated(
                                    new Principal(account, sessionId), null,
                                    List.of(new SimpleGrantedAuthority("ROLE_" + account.authorityRole())));
                        })))
                .build();
    }

    private void writeProblem(HttpServletResponse response, ObjectMapper json, HttpStatus status,
            String detail) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(status, detail));
    }
}
