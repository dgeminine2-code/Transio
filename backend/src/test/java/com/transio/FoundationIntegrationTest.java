package com.transio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.transio.ai.AiFailure;
import com.transio.ai.AiGateway;
import com.transio.ai.AiRequest;
import com.transio.ai.AiSegment;
import com.transio.ai.CoreReviewProvider;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "management.endpoint.health.show-components=always", "transio.quota.limits.characters=5",
        "transio.ai.routes[0].provider=core-review-fixture", "transio.ai.routes[0].capability=TRANSLATION",
        "transio.ai.routes[0].model=fixture", "transio.ai.routes[0].enabled=true", "transio.ai.routes[0].priority=0"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(CoreReviewProvider.class)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class FoundationIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Container
    static final GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Container
    static final GenericContainer<?> minio =
            new GenericContainer<>("transio-minio:2025-10-15")
                    .withImagePullPolicy(image -> false)
                    .withCommand("server", "/data")
                    .withEnv("MINIO_ROOT_USER", "transio_local")
                    .withEnv("MINIO_ROOT_PASSWORD", "transio_local_secret")
                    .withExposedPorts(9000)
                    .waitingFor(Wait.forHttp("/minio/health/ready"));

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry properties) {
        var signingKey = new byte[32];
        new SecureRandom().nextBytes(signingKey);
        properties.add("transio.auth.signing-key", () -> Base64.getEncoder().encodeToString(signingKey));
        properties.add("spring.datasource.url", postgres::getJdbcUrl);
        properties.add("spring.datasource.username", postgres::getUsername);
        properties.add("spring.datasource.password", postgres::getPassword);
        properties.add("spring.data.redis.host", redis::getHost);
        properties.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        properties.add("transio.storage.endpoint", () -> "http://%s:%d"
                .formatted(minio.getHost(), minio.getMappedPort(9000)));
        properties.add("transio.storage.access-key", () -> "transio_local");
        properties.add("transio.storage.secret-key", () -> "transio_local_secret");
        properties.add("transio.storage.initialize-bucket", () -> true);
    }

    @Autowired
    MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AiGateway gateway;
    @Autowired JdbcTemplate db;


    @Test
    void reportsServiceAndDependencyHealth() throws Exception {
        mvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.redis.status").value("UP"))
                .andExpect(jsonPath("$.components.minio.status").value("UP"));
    }

    @Test
    void servesDocumentationAndDeniesOtherRoutes() throws Exception {
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/health']").exists())
                .andExpect(jsonPath("$.components.securitySchemes.transioBearer.scheme").value("bearer"));
        mvc.perform(get("/api/v1/private")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/health")).andExpect(status().isUnauthorized());
    }

    @Test
    void sameOriginBearerContractRejectsCrossOriginPreflightAndCookieAuthentication() throws Exception {
        var account = signIn();
        mvc.perform(options("/api/v1/users/me").header(HttpHeaders.ORIGIN, "https://example.invalid")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PATCH")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization, content-type"))
                .andExpect(status().is4xxClientError())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        mvc.perform(get("/api/v1/users/me").cookie(new jakarta.servlet.http.Cookie("accessToken", account.access())))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void crossModuleUserLifecycleWithQuotaAndPrivateStorage() throws Exception {
        var owner = signIn();
        var other = signIn();
        mvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(owner.id().toString()));
        mvc.perform(put("/api/v1/users/me/preferences").header(HttpHeaders.AUTHORIZATION, owner.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"theme":"DARK","defaultSourceLanguage":"en","defaultTargetLanguage":"vi"}
                        """))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/me/preferences").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.theme").value("DARK"));

        // AI is an internal module boundary until a product endpoint is introduced.
        // Both attempts use the same persisted account as the HTTP and storage requests.
        assertEquals(AiFailure.Code.REJECTED, gatewayFailure(owner.id(), "error"));
        var translated = gateway.translate(owner.id(), translation("hello")).block(Duration.ofSeconds(5));
        assertNotNull(translated);
        assertEquals(1, translated.attempts().size());
        assertEquals(AiFailure.Code.QUOTA_EXCEEDED, gatewayFailure(owner.id(), "x"));
        assertEquals(List.of("FAILED", "SUCCEEDED"), db.queryForList(
                "select status from quota.usage_logs where user_id=? order by status", String.class, owner.id()));
        var usage = body(mvc.perform(get("/api/v1/users/me/usage").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()));
        var characters = java.util.stream.StreamSupport.stream(usage.spliterator(), false)
                .filter(row -> row.path("metric").asText().equals("CHARACTERS"))
                .findFirst().orElseThrow();
        assertTrue(characters.path("used").isNumber());
        assertEquals(0, characters.path("used").decimalValue().compareTo(java.math.BigDecimal.valueOf(5)));

        byte[] data = "Core review fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var upload = body(mvc.perform(multipart("/api/v1/files")
                        .file(new MockMultipartFile("file", "review.txt", "text/plain", data))
                        .header(HttpHeaders.AUTHORIZATION, owner.bearer())).andExpect(status().isCreated()));
        var route = "/api/v1/files/" + upload.path("id").asText() + "/content";
        mvc.perform(get(route).header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(content().bytes(data));
        mvc.perform(get(route).header(HttpHeaders.AUTHORIZATION, other.bearer())).andExpect(status().isNotFound());
        mvc.perform(get(route)).andExpect(status().isUnauthorized());

        var fresh = body(mvc.perform(post("/api/v1/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("refreshToken", owner.refresh()))))
                .andExpect(status().isOk()));
        String rotated = "Bearer " + fresh.path("accessToken").asText();
        assertNotEquals(owner.refresh(), fresh.path("refreshToken").asText());
        mvc.perform(get(route).header(HttpHeaders.AUTHORIZATION, rotated)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/auth/logout").header(HttpHeaders.AUTHORIZATION, rotated))
                .andExpect(status().isNoContent());
        mvc.perform(get(route).header(HttpHeaders.AUTHORIZATION, rotated)).andExpect(status().isUnauthorized());
    }

    private Account signIn() throws Exception {
        String email = UUID.randomUUID() + "@example.invalid";
        String password = "review-" + UUID.randomUUID();
        var registration = body(mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("fullName", "Core review", "email", email, "password", password))))
                .andExpect(status().isCreated()));
        var tokens = body(mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE)));
        return new Account(UUID.fromString(registration.path("id").asText()),
                tokens.path("accessToken").asText(), tokens.path("refreshToken").asText());
    }

    private JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private AiFailure.Code gatewayFailure(UUID owner, String text) {
        return assertThrows(AiFailure.class, () -> gateway.translate(owner, translation(text))
                .block(Duration.ofSeconds(5))).code();
    }

    private static AiRequest.Translation translation(String text) {
        return new AiRequest.Translation(UUID.randomUUID(), "en", "vi", List.of(new AiSegment(UUID.randomUUID(), text)));
    }

    private record Account(UUID id, String access, String refresh) {
        String bearer() { return "Bearer " + access; }
    }
}
