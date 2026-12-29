package com.transio.storage;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "transio.storage.max-bytes=1024")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class StorageIntegrationTest {
    private static final String PATH = "/api/v1/files";
    private static final String USER = "transio_storage_test";
    private static final String SECRET = "transio_storage_test_secret";
    private static final byte[] CONTENT = "Xin chào Transio".getBytes(StandardCharsets.UTF_8);

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Container
    static final GenericContainer<?> minio = new GenericContainer<>("transio-minio:2025-10-15")
            .withImagePullPolicy(image -> false).withCommand("server", "/data").withExposedPorts(9000)
            .withEnv("MINIO_ROOT_USER", USER).withEnv("MINIO_ROOT_PASSWORD", SECRET)
            .waitingFor(Wait.forHttp("/minio/health/ready"));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("transio.storage.endpoint", StorageIntegrationTest::endpoint);
        registry.add("transio.storage.access-key", () -> USER);
        registry.add("transio.storage.secret-key", () -> SECRET);
        registry.add("transio.storage.initialize-bucket", () -> true);
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        registry.add("transio.auth.signing-key", () -> java.util.Base64.getEncoder().encodeToString(key));
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired StorageService service;
    @Autowired StorageProperties settings;
    @LocalServerPort int apiPort;
    @MockitoSpyBean MinioObjectStore objects;
    @MockitoSpyBean StorageRepository repository;

    @Test
    void roundTripUsesPrivateBucketAndKeepsDuplicateNamesSeparate() throws Exception {
        var user = account();
        UUID first = upload(user, "bản dịch.txt", CONTENT);
        UUID second = upload(user, "bản dịch.txt", CONTENT);
        assertNotEquals(first, second);
        var entry = repository.owned(user.id(), first).orElseThrow();
        assertEquals(StorageService.PREFIX + first, entry.key());
        assertTrue(service.exists(user.id(), first));
        mvc.perform(get(PATH + "/{id}", first).header(HttpHeaders.AUTHORIZATION, user.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.filename").value("bản dịch.txt"))
                .andExpect(jsonPath("$.sizeBytes").value(CONTENT.length))
                .andExpect(jsonPath("$.sha256").value(java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(CONTENT))))
                .andExpect(jsonPath("$.objectKey").doesNotExist()).andExpect(jsonPath("$.userId").doesNotExist());
        mvc.perform(get(PATH + "/{id}/content", first).header(HttpHeaders.AUTHORIZATION, user.bearer()))
                .andExpect(status().isOk()).andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(CONTENT));
        var request = HttpRequest.newBuilder(URI.create(endpoint() + "/" + entry.bucket() + "/" + entry.key())).build();
        assertEquals(403, HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
        for (int i = 0; i < 2; i++) {
            mvc.perform(delete(PATH + "/{id}", first).header(HttpHeaders.AUTHORIZATION, user.bearer()))
                    .andExpect(status().isNoContent());
        }
        assertTrue(objects.stat(entry.bucket(), entry.key()).isEmpty());
        assertTrue(service.exists(user.id(), second));
        assertEquals("DELETED", state(first));
    }

    @Test
    void requiresBearerAndConcealsAnotherOwnersFile() throws Exception {
        var owner = account();
        var stranger = account();
        UUID id = upload(owner, "source.txt", CONTENT);
        mvc.perform(multipart(PATH).file(file("plain.txt", CONTENT))).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/{id}/content", id)).andExpect(status().isUnauthorized());
        mvc.perform(get(PATH + "/{id}", id).header(HttpHeaders.AUTHORIZATION, stranger.bearer()))
                .andExpect(status().isNotFound());
        mvc.perform(get(PATH + "/{id}/content", id).header(HttpHeaders.AUTHORIZATION, stranger.bearer()))
                .andExpect(status().isNotFound());
        mvc.perform(delete(PATH + "/{id}", id).header(HttpHeaders.AUTHORIZATION, stranger.bearer()))
                .andExpect(status().isNotFound());
        assertTrue(service.exists(owner.id(), id));
    }

    @Test
    void validatesNameBytesFormAndSizeBeforePersisting() throws Exception {
        var user = account();
        reject(user, "../report.txt", CONTENT, 400, "INVALID_NAME");
        reject(user, "report.pdf", CONTENT, 415, "UNSUPPORTED_TYPE");
        reject(user, "report.docx", CONTENT, 400, "INVALID_CONTENT");
        reject(user, "report.txt", new byte[] {(byte) 0xff}, 400, "INVALID_CONTENT");
        reject(user, "report.srt", CONTENT, 400, "INVALID_CONTENT");
        reject(user, "large.txt", new byte[1025], 413, "TOO_LARGE");
        mvc.perform(multipart(PATH).header(HttpHeaders.AUTHORIZATION, user.bearer())).andExpect(status().isBadRequest());
        assertEquals(0, count(user));
        assertNotNull(upload(user, "exact.txt", "a".repeat(1024).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void failedInsertDoesNotWriteObject() throws Exception {
        var user = account();
        doThrow(new TransientDataAccessResourceException("test")).when(repository)
                .insert(any(), eq(user.id()), anyString(), anyString(), any(), any(), any());
        reject(user, "source.txt", CONTENT, 503, "UNAVAILABLE");
        verify(objects, never()).put(anyString(), anyString(), any(), anyLong(), anyString());
        assertEquals(0, count(user));
    }

    @Test
    void realServletMultipartParserReturns413BeforeSaving() throws Exception {
        var user = account();
        String boundary = "transio-test-boundary";
        String body = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"large.txt\""
                + "\r\nContent-Type: text/plain\r\n\r\n" + "a".repeat(1025) + "\r\n--" + boundary + "--\r\n";
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + apiPort + PATH))
                .header(HttpHeaders.AUTHORIZATION, user.bearer())
                .header(HttpHeaders.CONTENT_TYPE, "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(413, response.statusCode());
        assertEquals("TOO_LARGE", json.readTree(response.body()).get("code").asText());
        assertEquals(0, count(user));
    }

    @Test
    void compensatesWhenMetadataCommitFailsAfterBlobWrite() throws Exception {
        var user = account();
        doThrow(new TransientDataAccessResourceException("test")).when(repository).ready(any(), any());
        reject(user, "source.txt", CONTENT, 503, "UNAVAILABLE");
        assertCompensated(user);
    }

    @Test
    void compensatesWhenProviderFailsAfterWritingBlob() throws Exception {
        var user = account();
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new StorageFailure(StorageFailure.Code.UNAVAILABLE);
        }).when(objects).put(anyString(), anyString(), any(), anyLong(), anyString());
        reject(user, "source.txt", CONTENT, 503, "UNAVAILABLE");
        assertCompensated(user);
    }

    @Test
    void hidesFileDuringOutageAndRetriesDeletionThroughCleanup() throws Exception {
        var user = account();
        UUID id = upload(user, "source.txt", CONTENT);
        var entry = repository.owned(user.id(), id).orElseThrow();
        var outage = new StorageFailure(StorageFailure.Code.UNAVAILABLE);
        doThrow(outage).when(objects).open(entry.bucket(), entry.key());
        doThrow(outage).doCallRealMethod().when(objects).remove(entry.bucket(), entry.key());
        mvc.perform(get(PATH + "/{id}/content", id).header(HttpHeaders.AUTHORIZATION, user.bearer()))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(delete(PATH + "/{id}", id).header(HttpHeaders.AUTHORIZATION, user.bearer()))
                .andExpect(status().isAccepted());
        assertEquals("DELETE_PENDING", state(id));
        mvc.perform(get(PATH + "/{id}", id).header(HttpHeaders.AUTHORIZATION, user.bearer()))
                .andExpect(status().isNotFound());
        ageRetry(id);
        service.cleanup();
        assertEquals("DELETED", state(id));
        assertTrue(objects.stat(entry.bucket(), entry.key()).isEmpty());
    }

    @Test
    void expiresUnattachedAndPendingFilesAndReportsButPreservesUnknownObjects() throws Exception {
        var user = account();
        UUID expired = upload(user, "expired.txt", CONTENT);
        UUID pending = upload(user, "pending.txt", CONTENT);
        UUID retained = upload(user, "retained.txt", CONTENT);
        service.retain(user.id(), retained, StorageService.Purpose.SOURCE);
        mvc.perform(delete(PATH + "/{id}", retained).header(HttpHeaders.AUTHORIZATION, user.bearer()))
                .andExpect(status().isConflict());
        jdbc.update("update storage.objects set expires_at=now()-interval '1 hour' where id in (?,?)", expired, pending);
        jdbc.update("update storage.objects set status='PENDING' where id=?", pending);
        assertFalse(service.exists(user.id(), expired));
        service.cleanup();
        assertEquals("DELETE_PENDING", state(expired));
        assertEquals("DELETE_PENDING", state(pending));
        ageRetry(expired);
        ageRetry(pending);
        service.cleanup();
        assertEquals("DELETED", state(expired));
        assertEquals("DELETED", state(pending));
        assertTrue(service.exists(user.id(), retained));
        service.retire(user.id(), retained);
        assertFalse(service.exists(user.id(), retained));

        String orphan = StorageService.PREFIX + UUID.randomUUID();
        objects.put(settings.bucket(), orphan, new ByteArrayInputStream(CONTENT), CONTENT.length, "text/plain");
        var maintenance = new StorageMaintenance(service, objects, repository, settings);
        assertTrue(maintenance.findOrphans(100).contains(orphan));
        assertTrue(objects.stat(settings.bucket(), orphan).isPresent());
        objects.remove(settings.bucket(), orphan);
    }

    private void assertCompensated(Account user) {
        UUID id = jdbc.queryForObject("select id from storage.objects where user_id=?", UUID.class, user.id());
        var entry = repository.owned(user.id(), id).orElseThrow();
        assertEquals("DELETED", state(id));
        assertTrue(objects.stat(entry.bucket(), entry.key()).isEmpty());
    }

    private void ageRetry(UUID id) {
        jdbc.update("update storage.objects set updated_at=now()-interval '1 hour' where id=?", id);
    }

    private int count(Account user) {
        return jdbc.queryForObject("select count(*) from storage.objects where user_id=?", Integer.class, user.id());
    }

    private String state(UUID id) {
        return jdbc.queryForObject("select status from storage.objects where id=?", String.class, id);
    }

    private UUID upload(Account user, String name, byte[] data) throws Exception {
        var response = mvc.perform(multipart(PATH).file(file(name, data)).header(HttpHeaders.AUTHORIZATION, user.bearer()))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsByteArray()).get("id").asText());
    }

    private void reject(Account user, String name, byte[] data, int statusCode, String error) throws Exception {
        mvc.perform(multipart(PATH).file(file(name, data)).header(HttpHeaders.AUTHORIZATION, user.bearer()))
                .andExpect(status().is(statusCode)).andExpect(jsonPath("$.code").value(error));
    }

    private static MockMultipartFile file(String name, byte[] data) {
        return new MockMultipartFile("file", name, "application/octet-stream", data);
    }

    private Account account() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        String password = "Storage-test-2026";
        var registered = mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", password, "fullName", "Storage fixture"))))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Account(UUID.fromString(json.readTree(registered.getContentAsByteArray()).get("id").asText()),
                "Bearer " + json.readTree(login.getContentAsByteArray()).get("accessToken").asText());
    }

    private static String endpoint() {
        return "http://%s:%d".formatted(minio.getHost(), minio.getMappedPort(9000));
    }

    private record Account(UUID id, String bearer) {}
}
