package com.transio.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static com.transio.ai.AiGatewayProperties.Fallback.*;
import static org.junit.jupiter.api.Assertions.*;

class LlamaCppTranslationProviderTest {
    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final String CHAT = "/v1/chat/completions";
    private WireMockServer server;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void start() {
        server = new WireMockServer(options().dynamicPort());
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    void checksConfiguredModelAndTranslatesATypedBatchWithoutSendingSecrets() throws Exception {
        var first = new AiSegment(UUID.randomUUID(), "Text with \"quotes\"");
        var second = new AiSegment(UUID.randomUUID(), "Another");
        var request = new AiRequest.Translation(UUID.randomUUID(), "en", "vi", List.of(first, second));
        server.stubFor(get("/health").willReturn(okJson("{\"status\":\"ok\"}")));
        server.stubFor(get("/v1/models").willReturn(okJson("{\"data\":[{\"id\":\"local-model\"}]}")));
        server.stubFor(post(CHAT).willReturn(okJson(reply(List.of(
                new AiSegment(second.id(), "Đoạn tiếp theo"), new AiSegment(first.id(), "Văn bản"))))));
        var gateway = gateway(0, Duration.ofSeconds(2));
        assertTrue(gateway.availability(AiCapability.TRANSLATION).blockFirst(WAIT).available());
        var result = gateway.translate(TestQuota.USER, request).block(WAIT);
        assertEquals(List.of(first.id(), second.id()), result.response().segments().stream().map(AiSegment::id).toList());
        assertEquals("Văn bản", result.response().segments().getFirst().text());
        var usage = result.attempts().getFirst();
        assertEquals(new AiUsage.Count(12, AiUsage.Source.PROVIDER_REPORTED), usage.inputTokens());
        assertEquals(new AiUsage.Count(9, AiUsage.Source.PROVIDER_REPORTED), usage.outputTokens());
        assertNull(usage.estimatedCost());
        server.verify(1, postRequestedFor(urlEqualTo(CHAT)).withHeader("Authorization", absent())
                .withHeader("x-api-key", absent())
                .withRequestBody(matchingJsonPath("$.model", equalTo("local-model")))
                .withRequestBody(matchingJsonPath("$.messages[0].role", equalTo("system")))
                .withRequestBody(matchingJsonPath("$.messages[1].role", equalTo("user"))));
    }

    @Test
    void normalizesPermanentErrorsWithoutReflectionOrRetries() {
        server.stubFor(post(CHAT).willReturn(aResponse().withStatus(401).withBody("upstream-secret-canary")));
        var failure = assertThrows(AiFailure.class, () -> gateway(3, Duration.ofSeconds(2))
                .translate(TestQuota.USER, AiGatewayTest.request()).block(WAIT));
        assertEquals(AiFailure.Code.AUTHENTICATION_FAILED, failure.code());
        assertFalse(failure.toString().contains("upstream-secret-canary"));
        assertNull(failure.getCause());
        server.verify(1, postRequestedFor(urlEqualTo(CHAT)));
    }

    @Test
    void honorsTheHttpRetryAfterWhenTheHintExceedsTheBudget() {
        server.stubFor(post(CHAT).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "9")));
        var failure = assertThrows(AiFailure.class, () -> gateway(3, Duration.ofSeconds(2))
                .translate(TestQuota.USER, AiGatewayTest.request()).block(WAIT));
        assertEquals(AiFailure.Code.RATE_LIMITED, failure.code());
        assertEquals(Duration.ofSeconds(9), failure.retryAfter());
        server.verify(1, postRequestedFor(urlEqualTo(CHAT)));
    }

    @Test
    void rejectsProviderToolCallsAndForeignSegmentIds() throws Exception {
        server.stubFor(post(CHAT).willReturn(okJson("""
                {"choices":[{"message":{"content":"{}","tool_calls":[{"function":{"name":"delete"}}]}}]}
                """)));
        var gateway = gateway(3, Duration.ofSeconds(2));
        assertEquals(AiFailure.Code.INVALID_RESPONSE, assertThrows(AiFailure.class,
                () -> gateway.translate(TestQuota.USER, AiGatewayTest.request()).block(WAIT)).code());
        server.resetAll();
        server.stubFor(post(CHAT).willReturn(okJson(reply(List.of(new AiSegment(UUID.randomUUID(), "foreign"))))));
        assertEquals(AiFailure.Code.INVALID_RESPONSE, assertThrows(AiFailure.class,
                () -> gateway.translate(TestQuota.USER, AiGatewayTest.request()).block(WAIT)).code());
        server.verify(1, postRequestedFor(urlEqualTo(CHAT)));
    }

    @Test
    void refusesAdditionalPayloadFollowingAnOtherwiseValidObject() throws Exception {
        var request = AiGatewayTest.request();
        String content = json.writeValueAsString(Map.of("segments", request.segments())) + " {}";
        String payload = json.writeValueAsString(Map.of(
                "choices", List.of(Map.of("message", Map.of("content", content)))));
        server.stubFor(post(CHAT).willReturn(okJson(payload)));
        var error = assertThrows(AiFailure.class,
                () -> gateway(3, Duration.ofSeconds(2)).translate(TestQuota.USER, request).block(WAIT));
        assertEquals(AiFailure.Code.INVALID_RESPONSE, error.code());
        server.verify(1, postRequestedFor(urlEqualTo(CHAT)));
    }

    @Test
    void appliesTimeoutToARealDelayedHttpResponseAndDoesNotFollowRedirects() {
        server.stubFor(post(CHAT).willReturn(okJson("{}").withFixedDelay(2200)));
        var failure = assertThrows(AiFailure.class, () -> gateway(0, Duration.ofMillis(600))
                .translate(TestQuota.USER, AiGatewayTest.request()).block(WAIT));
        assertEquals(AiFailure.Code.TIMEOUT, failure.code());
        server.verify(1, postRequestedFor(urlEqualTo(CHAT)));
        server.resetAll();
        server.stubFor(post(CHAT).willReturn(aResponse().withStatus(307).withHeader("Location", "/unexpected")));
        var redirect = assertThrows(AiFailure.class, () -> gateway(3, Duration.ofSeconds(2))
                .translate(TestQuota.USER, AiGatewayTest.request()).block(WAIT));
        assertEquals(AiFailure.Code.REJECTED, redirect.code());
        server.verify(0, anyRequestedFor(urlEqualTo("/unexpected")));
    }

    private String reply(List<AiSegment> segments) throws Exception {
        var content = json.writeValueAsString(Map.of("segments", segments));
        return json.writeValueAsString(Map.of(
                "choices", List.of(Map.of("finish_reason", "stop", "message", Map.of("content", content))),
                "usage", Map.of("prompt_tokens", 12, "completion_tokens", 9)));
    }

    private AiGateway gateway(int retries, Duration timeout) {
        var settings = new AiGatewayProperties(List.of(AiGatewayTest.route("llama-cpp", "local-model", 1)),
                Duration.ofSeconds(1), timeout, retries, Duration.ofMillis(10), Duration.ofMillis(200),
                3, Duration.ofSeconds(1), NONE, "http://127.0.0.1:" + server.port());
        var adapter = new LlamaCppTranslationProvider(settings, json);
        return new AiGateway(new AiProviderRegistry(settings, List.of(adapter), List.of(), List.of()), settings, event -> {}, TestQuota.stub());
    }
}
