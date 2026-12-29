package com.transio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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
class UserManagementIntegrationTest {
    private static final String PROFILE = "/api/v1/users/me";
    private static final String PREFERENCES = PROFILE + "/preferences";
    private static final String PASSWORD = "test-only-" + UUID.randomUUID();
    private static final String OWNER_EMAIL = "owner@example.invalid";
    private static final String OWNER_PASSWORD = "test-owner-" + UUID.randomUUID();

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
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

    private record Client(UUID id, String email, String bearer) {}

    @Test
    void readsAndUpdatesOnlyThePublicProfile() throws Exception {
        var user = createUser();
        var initial = body(mvc.perform(withAuth(get(PROFILE), user)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andReturn());
        assertEquals(json.valueToTree(Map.of("id", user.id().toString(), "email", user.email(),
                "fullName", "Test User", "role", "USER")), initial);

        patchName(user, Map.of("fullName", "  Nguyễn An  ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Nguyễn An"));
        mvc.perform(withAuth(get("/api/v1/auth/me"), user)).andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Nguyễn An"));
        assertEquals(1L, db.queryForObject("select version from usr.accounts where id = ?", Long.class, user.id()));
        patchName(user, Map.of("fullName", "Nguyễn An")).andExpect(status().isOk());
        assertEquals(1L, db.queryForObject("select version from usr.accounts where id = ?", Long.class, user.id()));
    }

    @Test
    void rejectsInvalidProfileAndMassAssignment() throws Exception {
        var user = createUser();
        for (var value : List.of("", "   ", "\u00a0", "A".repeat(121), "Name\nLine", 123)) {
            patchName(user, Map.of("fullName", value)).andExpect(status().isBadRequest());
        }
        patchName(user, Map.of()).andExpect(status().isBadRequest());
        for (var field : List.of("id", "email", "emailKey", "role", "status", "passwordHash", "version")) {
            patchName(user, Map.of("fullName", "Forged", field, "ADMIN")).andExpect(status().isBadRequest());
        }
        mvc.perform(withAuth(get(PROFILE), user)).andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("Test User")).andExpect(jsonPath("$.role").value("USER"));
        mvc.perform(withAuth(get("/api/v1/admin/me"), user)).andExpect(status().isForbidden());
    }

    @Test
    void preferencesPersistAcrossSessionsAndPutResetsOmittedFields() throws Exception {
        var user = createUser();
        mvc.perform(withAuth(get(PREFERENCES), user)).andExpect(status().isOk())
                .andExpect(jsonPath("$.theme").value("SYSTEM"))
                .andExpect(jsonPath("$.defaultSourceLanguage").doesNotExist())
                .andExpect(jsonPath("$.liveMeetingBox.alwaysOnTop").value(true))
                .andExpect(jsonPath("$.liveMeetingBox.compactMode").value(false))
                .andExpect(jsonPath("$.liveMeetingBox.opacityPercent").value(100));
        var saved = body(putPreferences(user, Map.of("defaultSourceLanguage", "EN-us", "defaultTargetLanguage", "vi",
                "interfaceLanguage", "vi-vn", "theme", "DARK", "liveMeetingBox",
                Map.of("alwaysOnTop", false, "compactMode", true, "opacityPercent", 75)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.defaultSourceLanguage").value("en-US"))
                .andExpect(jsonPath("$.interfaceLanguage").value("vi-VN")).andReturn());
        var nextSession = new Client(user.id(), user.email(), signIn(user.email()));
        assertEquals(saved, body(mvc.perform(withAuth(get(PREFERENCES), nextSession))
                .andExpect(status().isOk()).andReturn()));
        assertEquals("DARK", db.queryForObject("select preferences ->> 'theme' from usr.settings where user_id = ?",
                String.class, user.id()));
        putPreferences(nextSession, Map.of()).andExpect(status().isOk())
                .andExpect(jsonPath("$.theme").value("SYSTEM"))
                .andExpect(jsonPath("$.defaultTargetLanguage").doesNotExist())
                .andExpect(jsonPath("$.liveMeetingBox.opacityPercent").value(100));
    }

    @Test
    void rejectsInvalidPreferenceValuesAndUnknownNestedFields() throws Exception {
        var user = createUser();
        for (var input : List.of(Map.of("defaultSourceLanguage", "en_US"),
                Map.of("defaultSourceLanguage", "en-US", "defaultTargetLanguage", "EN-us"),
                Map.of("defaultTargetLanguage", "und"), Map.of("interfaceLanguage", "*"),
                Map.of("theme", "blue"), Map.of("theme", 1), Map.of("theme", true),
                Map.of("userId", user.id()), Map.of("translationModel", "unapproved"),
                Map.of("liveMeetingBox", Map.of("opacityPercent", 101)),
                Map.of("liveMeetingBox", Map.of("opacityPercent", 0)),
                Map.of("liveMeetingBox", Map.of("opacityPercent", 3.5)),
                Map.of("liveMeetingBox", Map.of("alwaysOnTop", "false")),
                Map.of("liveMeetingBox", Map.of("audioCaptureEnabled", true)))) {
            putPreferences(user, input).andExpect(status().isBadRequest());
        }
        assertEquals("{}", db.queryForObject("select preferences::text from usr.settings where user_id = ?",
                String.class, user.id()));
    }

    @Test
    void requiresAuthenticationAndDoesNotAcceptAnotherAccountAsTarget() throws Exception {
        for (var request : List.of(get(PROFILE), patch(PROFILE), get(PREFERENCES), put(PREFERENCES))) {
            mvc.perform(request).andExpect(status().isUnauthorized());
        }
        var first = createUser();
        var second = createUser();
        mvc.perform(withAuth(get("/api/v1/users/" + second.id()), first)).andExpect(status().isForbidden());
        mvc.perform(withAuth(patch("/api/v1/users/" + second.id()), first)).andExpect(status().isForbidden());
        mvc.perform(withAuth(put("/api/v1/users/" + second.id() + "/preferences"), first))
                .andExpect(status().isForbidden());
        mvc.perform(withAuth(get(PROFILE).param("userId", second.id().toString()), first))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(first.id().toString()));
        mvc.perform(withAuth(delete(PROFILE), first)).andExpect(status().isForbidden());
        mvc.perform(withAuth(jsonBody(put(PREFERENCES).param("userId", second.id().toString()),
                Map.of("theme", "DARK")), first)).andExpect(status().isOk());
        mvc.perform(withAuth(get(PREFERENCES), second)).andExpect(status().isOk())
                .andExpect(jsonPath("$.theme").value("SYSTEM"));
    }

    @Test
    void fillsAnOptionalSettingsRowAndKeepsDatabaseConstraints() throws Exception {
        var user = createUser();
        db.update("delete from usr.settings where user_id = ?", user.id());
        mvc.perform(withAuth(get(PREFERENCES), user)).andExpect(status().isOk())
                .andExpect(jsonPath("$.theme").value("SYSTEM"));
        assertEquals(0, db.queryForObject("select count(*) from usr.settings where user_id = ?", Integer.class, user.id()));
        putPreferences(user, Map.of("theme", "LIGHT")).andExpect(status().isOk());
        assertEquals(1, db.queryForObject("select count(*) from usr.settings where user_id = ?", Integer.class, user.id()));
        String insert = "insert into usr.settings(user_id, preferences, updated_at) values (?, '{}'::jsonb, now())";
        assertThrows(DataIntegrityViolationException.class, () -> db.update(insert, user.id()));
        assertThrows(DataIntegrityViolationException.class, () -> db.update(insert, UUID.randomUUID()));
        assertThrows(DataIntegrityViolationException.class, () -> db.update(
                "update usr.settings set preferences = '[]'::jsonb where user_id = ?", user.id()));
        assertThrows(DataIntegrityViolationException.class, () -> db.update(
                "update usr.accounts set full_name = '' where id = ?", user.id()));
    }

    @Test
    void publishesOpenApiRequestSchemasAndBearerRequirements() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/users/me'].patch.security[0].transioBearer").isArray())
                .andExpect(jsonPath("$.paths['/api/v1/users/me'].patch.requestBody.content['application/json'].schema").exists())
                .andExpect(jsonPath("$.paths['/api/v1/users/me/preferences'].put.requestBody.content['application/json'].schema").exists());
    }

    @Test
    void onlyOwnerCanLockAndUnlockAndOldSessionsStayRevoked() throws Exception {
        var user = createUser();
        var secondLogin = authenticate(user.email(), PASSWORD);
        var ownerLogin = authenticate(OWNER_EMAIL, OWNER_PASSWORD);
        String ownerBearer = "Bearer " + ownerLogin.get("accessToken").asText();
        var adminProfile = body(mvc.perform(get("/api/v1/admin/me").header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk()).andReturn());
        String route = "/api/v1/admin/users/" + user.id() + "/status";
        var lock = Map.of("status", "LOCKED");
        mvc.perform(jsonBody(patch(route), lock)).andExpect(status().isUnauthorized());
        mvc.perform(withAuth(jsonBody(patch(route), lock), user)).andExpect(status().isForbidden());
        mvc.perform(jsonBody(patch(route), Map.of("status", "LOCKED", "role", "ADMIN"))
                .header(HttpHeaders.AUTHORIZATION, ownerBearer)).andExpect(status().isBadRequest());
        mvc.perform(jsonBody(patch(route), Map.of("status", "DISABLED"))
                .header(HttpHeaders.AUTHORIZATION, ownerBearer)).andExpect(status().isBadRequest());
        mvc.perform(jsonBody(patch("/api/v1/admin/users/" + UUID.randomUUID() + "/status"), lock)
                .header(HttpHeaders.AUTHORIZATION, ownerBearer)).andExpect(status().isNotFound());
        mvc.perform(jsonBody(patch("/api/v1/admin/users/" + adminProfile.get("id").asText() + "/status"), lock)
                .header(HttpHeaders.AUTHORIZATION, ownerBearer)).andExpect(status().isConflict());
        mvc.perform(jsonBody(patch(route), lock).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("LOCKED"));
        mvc.perform(jsonBody(patch(route), lock).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk());
        assertEquals(1L, db.queryForObject("select version from usr.accounts where id = ?", Long.class, user.id()));
        assertEquals(2, db.queryForObject("select count(*) from auth.sessions where user_id = ? and revoked_at is not null",
                Integer.class, user.id()));
        mvc.perform(withAuth(get(PROFILE), user)).andExpect(status().isUnauthorized());

        mvc.perform(jsonBody(patch(route), Map.of("status", "ACTIVE")).header(HttpHeaders.AUTHORIZATION, ownerBearer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(withAuth(get(PROFILE), user)).andExpect(status().isUnauthorized());
        mvc.perform(jsonBody(post("/api/v1/auth/refresh"), Map.of("refreshToken", secondLogin.get("refreshToken").asText())))
                .andExpect(status().isUnauthorized());
        var nextSession = new Client(user.id(), user.email(), signIn(user.email()));
        mvc.perform(withAuth(get(PROFILE), nextSession)).andExpect(status().isOk());
    }

    private Client createUser() throws Exception {
        var email = UUID.randomUUID() + "@example.invalid";
        var profile = body(mvc.perform(jsonBody(post("/api/v1/auth/register"),
                Map.of("email", email, "password", PASSWORD, "fullName", "Test User")))
                .andExpect(status().isCreated()).andReturn());
        return new Client(UUID.fromString(profile.get("id").asText()), email, signIn(email));
    }

    private String signIn(String email) throws Exception {
        return "Bearer " + authenticate(email, PASSWORD).get("accessToken").asText();
    }

    private JsonNode authenticate(String email, String password) throws Exception {
        return body(mvc.perform(jsonBody(post("/api/v1/auth/login"),
                Map.of("email", email, "password", password))).andExpect(status().isOk()).andReturn());
    }

    private ResultActions patchName(Client user, Map<String, ?> data) throws Exception {
        return mvc.perform(withAuth(jsonBody(patch(PROFILE), data), user));
    }

    private ResultActions putPreferences(Client user, Map<String, ?> data) throws Exception {
        return mvc.perform(withAuth(jsonBody(put(PREFERENCES), data), user));
    }

    private MockHttpServletRequestBuilder withAuth(MockHttpServletRequestBuilder request, Client user) {
        return request.header(HttpHeaders.AUTHORIZATION, user.bearer());
    }

    private MockHttpServletRequestBuilder jsonBody(MockHttpServletRequestBuilder request, Map<String, ?> data)
            throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(data));
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }
}
