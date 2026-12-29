package com.transio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "transio.storage.initialize-bucket=false")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AuthenticationIntegrationTest {
    private static final String AUTH = "/api/v1/auth";
    private static final String ADMIN = "/api/v1/admin/me";
    private static final String PASSWORD = "test-only-" + UUID.randomUUID();
    private static final String OWNER_EMAIL = "owner@example.invalid";
    private static final String OWNER_PASSWORD = "test-owner-" + UUID.randomUUID();

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        var secret = new byte[32];
        new SecureRandom().nextBytes(secret);
        registry.add("transio.auth.signing-key", () -> Base64.getEncoder().encodeToString(secret));
        registry.add("transio.auth.owner-email", () -> OWNER_EMAIL);
        registry.add("transio.auth.owner-password", () -> OWNER_PASSWORD);
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired JwtEncoder encoder;

    @Test
    void registersLogsInAndReturnsCurrentUserWithoutCookies() throws Exception {
        var email = email();
        var profile = read(register(email).andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("USER")).andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn());
        var id = UUID.fromString(profile.get("id").asText());
        assertTrue(db.queryForObject("select password_hash from auth.credentials where user_id = ?",
                String.class, id).startsWith("$2a$12$"));
        assertEquals("{}", db.queryForObject("select preferences::text from usr.settings where user_id = ?",
                String.class, id));
        var tokens = login(email.toUpperCase(java.util.Locale.ROOT), PASSWORD);
        assertTrue(Instant.parse(tokens.get("refreshExpiresAt").asText())
                .isAfter(Instant.parse(tokens.get("accessExpiresAt").asText())));
        mvc.perform(get(AUTH + "/me").header(HttpHeaders.AUTHORIZATION, bearer(tokens)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.email").value(email));
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(tokens.get("refreshToken").asText().getBytes(StandardCharsets.US_ASCII));
        assertEquals(1, db.queryForObject("select count(*) from auth.refresh_tokens where token_hash = ?",
                Integer.class, digest));
    }

    @Test
    void rejectsDuplicateInvalidCredentialsAndUnsupportedPasswords() throws Exception {
        var email = email();
        register(email).andExpect(status().isCreated());
        register(email.toUpperCase(java.util.Locale.ROOT)).andExpect(status().isConflict());
        send("/login", Map.of("email", email, "password", "incorrect-password")).andExpect(status().isUnauthorized());
        send("/login", Map.of("email", email(), "password", PASSWORD)).andExpect(status().isUnauthorized());
        send("/register", Map.of("email", email(), "fullName", "Tester", "password", "ứ".repeat(25)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsAnonymousTamperedExpiredWrongAudienceAndOpaqueAccessTokens() throws Exception {
        mvc.perform(get(AUTH + "/me")).andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
        var email = email();
        var id = read(register(email).andExpect(status().isCreated()).andReturn()).get("id").asText();
        var tokens = login(email, PASSWORD);
        var parts = tokens.get("accessToken").asText().split("\\.");
        parts[2] = (parts[2].startsWith("a") ? "b" : "a") + parts[2].substring(1);
        var sessionId = db.queryForObject("select id from auth.sessions where user_id = ?", UUID.class,
                UUID.fromString(id));
        var invalid = List.of(String.join(".", parts), tokens.get("refreshToken").asText(),
                sign(id, sessionId, "transio-api", Instant.now().minusSeconds(20)),
                sign(id, sessionId, "another-api", Instant.now().plusSeconds(60)));
        for (String token : invalid) {
            mvc.perform(get(AUTH + "/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void rotationAndReuseRevokeTheEntireSessionButNotAnotherLogin() throws Exception {
        var email = email();
        register(email).andExpect(status().isCreated());
        var first = login(email, PASSWORD);
        var otherSession = login(email, PASSWORD);
        var next = read(refresh(first).andExpect(status().isOk()).andReturn());
        assertNotEquals(first.get("refreshToken"), next.get("refreshToken"));
        assertEquals(first.get("refreshExpiresAt"), next.get("refreshExpiresAt"));
        refresh(first).andExpect(status().isUnauthorized());
        refresh(next).andExpect(status().isUnauthorized());
        mvc.perform(get(AUTH + "/me").header(HttpHeaders.AUTHORIZATION, bearer(next)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(AUTH + "/me").header(HttpHeaders.AUTHORIZATION, bearer(otherSession)))
                .andExpect(status().isOk());
    }

    @Test
    void logoutAndLockedAccountsRejectAccessAndRefresh() throws Exception {
        var email = email();
        register(email).andExpect(status().isCreated());
        var tokens = login(email, PASSWORD);
        mvc.perform(post(AUTH + "/logout").header(HttpHeaders.AUTHORIZATION, bearer(tokens)))
                .andExpect(status().isNoContent());
        refresh(tokens).andExpect(status().isUnauthorized());
        mvc.perform(get(AUTH + "/me").header(HttpHeaders.AUTHORIZATION, bearer(tokens)))
                .andExpect(status().isUnauthorized());

        var locked = login(email, PASSWORD);
        db.update("update usr.accounts set status = 'LOCKED' where email_key = ?", email);
        mvc.perform(get(AUTH + "/me").header(HttpHeaders.AUTHORIZATION, bearer(locked)))
                .andExpect(status().isUnauthorized());
        refresh(locked).andExpect(status().isUnauthorized());
        send("/login", Map.of("email", email, "password", PASSWORD)).andExpect(status().isUnauthorized());
    }

    @Test
    void expiredRefreshCannotCreateAnotherToken() throws Exception {
        var email = email();
        var profile = read(register(email).andExpect(status().isCreated()).andReturn());
        var id = UUID.fromString(profile.get("id").asText());
        var tokens = login(email, PASSWORD);
        db.update("""
                update auth.sessions set created_at = created_at - interval '3 minutes',
                    expires_at = now() - interval '1 minute' where user_id = ?
                """, id);
        db.update("""
                update auth.refresh_tokens set created_at = created_at - interval '3 minutes',
                    expires_at = now() - interval '1 minute'
                where session_id in (select id from auth.sessions where user_id = ?)
                """, id);
        refresh(tokens).andExpect(status().isUnauthorized());
        assertEquals(1, db.queryForObject("""
                select count(*) from auth.refresh_tokens t join auth.sessions s on t.session_id = s.id
                where s.user_id = ?
                """, Integer.class, id));
    }

    @Test
    void publicRoleIsAlwaysUserAndOnlyBootstrappedOwnerCanReachAdmin() throws Exception {
        var email = email();
        send("/register", Map.of("email", email, "fullName", "Tester", "password", PASSWORD, "role", "ADMIN"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("USER"));
        var user = login(email, PASSWORD);
        mvc.perform(get(ADMIN)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN).header(HttpHeaders.AUTHORIZATION, bearer(user))).andExpect(status().isForbidden());
        var owner = login(OWNER_EMAIL, OWNER_PASSWORD);
        mvc.perform(get(ADMIN).header(HttpHeaders.AUTHORIZATION, bearer(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ADMIN"));
        assertEquals(1, db.queryForObject("select count(*) from usr.accounts where role = 'OWNER'", Integer.class));
        send("/register", Map.of("email", OWNER_EMAIL, "fullName", "Tester", "password", PASSWORD))
                .andExpect(status().isConflict());
    }

    @Test
    void concurrentRefreshHasOneSuccessorAndRevokesOnReuse() throws Exception {
        var email = email();
        var id = read(register(email).andExpect(status().isCreated()).andReturn()).get("id").asText();
        var tokens = login(email, PASSWORD);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        Callable<MvcResult> attempt = () -> {
            ready.countDown();
            assertTrue(start.await(10, TimeUnit.SECONDS));
            return refresh(tokens).andReturn();
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            var one = workers.submit(attempt);
            var two = workers.submit(attempt);
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            MvcResult first = one.get(15, TimeUnit.SECONDS);
            MvcResult second = two.get(15, TimeUnit.SECONDS);
            assertEquals(List.of(200, 401), List.of(first.getResponse().getStatus(),
                    second.getResponse().getStatus()).stream().sorted().toList());
            var successor = read(first.getResponse().getStatus() == 200 ? first : second);
            refresh(successor).andExpect(status().isUnauthorized());
            mvc.perform(get(AUTH + "/me").header(HttpHeaders.AUTHORIZATION, bearer(successor)))
                    .andExpect(status().isUnauthorized());
        }
        assertEquals(2, db.queryForObject("""
                select count(*) from auth.refresh_tokens t
                join auth.sessions s on s.id = t.session_id
                where s.user_id = ? and s.revoked_at is not null
                """, Integer.class, UUID.fromString(id)));
    }

    @Test
    void crossOriginPreflightAndFormLoginCannotUseTheJsonContract() throws Exception {
        mvc.perform(options(AUTH + "/login").header(HttpHeaders.ORIGIN, "https://elsewhere.invalid")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        mvc.perform(post(AUTH + "/login").contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(status().isUnsupportedMediaType());
    }

    private String sign(String id, UUID sessionId, String audience, Instant expiry) {
        var issued = Instant.now().minusSeconds(120);
        var claims = JwtClaimsSet.builder().issuer("transio").audience(List.of(audience)).subject(id)
                .claim("sid", sessionId.toString()).claim("token_use", "access")
                .issuedAt(issued).notBefore(issued).expiresAt(expiry).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private ResultActions register(String email) throws Exception {
        return send("/register", Map.of("email", email, "fullName", "Test User", "password", PASSWORD));
    }

    private JsonNode login(String email, String password) throws Exception {
        return read(send("/login", Map.of("email", email, "password", password)).andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andReturn());
    }

    private ResultActions refresh(JsonNode tokens) throws Exception {
        return send("/refresh", Map.of("refreshToken", tokens.get("refreshToken").asText()));
    }

    private ResultActions send(String path, Map<String, String> body) throws Exception {
        return mvc.perform(post(AUTH + path).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)));
    }

    private JsonNode read(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }

    private String bearer(JsonNode tokens) {
        return "Bearer " + tokens.get("accessToken").asText();
    }

    private String email() {
        return UUID.randomUUID() + "@example.invalid";
    }
}
