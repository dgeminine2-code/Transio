package com.transio.ai;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import reactor.core.publisher.Mono;

import static com.transio.ai.AiCapability.TRANSLATION;
import static com.transio.ai.AiGatewayProperties.Fallback.*;
import static com.transio.ai.MockTranslationProvider.Scenario.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

class AiGatewayTest {
    private static final Duration WAIT = Duration.ofSeconds(4);
    private final List<AiUsage> events = new CopyOnWriteArrayList<>();

    @Test
    void accountingDatabaseFailureStopsProviderDispatch() {
        var provider = mock("a", SUCCESS);
        var settings = properties(List.of(route("a", "test", 1)), 0, NONE);
        var quota = TestQuota.stub();
        doThrow(new DataAccessResourceFailureException("fixture")).when(quota).startDispatch(any(), any(), any(), any());
        var gateway = new AiGateway(new AiProviderRegistry(settings, List.of(provider), List.of(), List.of()),
                settings, event -> fail("No dispatch event expected"), quota);
        var failure = assertThrows(AiFailure.class, () -> gateway.translate(TestQuota.USER, request()).block(WAIT));
        assertEquals(AiFailure.Code.ACCOUNTING_UNAVAILABLE, failure.code());
        assertEquals(0, provider.calls.get());
    }

    @Test
    void discoversAndSelectsLowestPriorityAndUsesConfiguredModel() {
        var primary = mock("a", SUCCESS);
        var secondary = mock("b", SUCCESS);
        var gateway = gateway(0, NONE, List.of(route("b", "fallback-v1", 20), route("a", "primary-v2", 1)),
                primary, secondary);
        var discovery = gateway.availability(TRANSLATION).collectList().block(WAIT);
        assertEquals(List.of("a", "b"), discovery.stream().map(AiGateway.Availability::provider).toList());
        assertTrue(discovery.stream().allMatch(AiGateway.Availability::available));
        var request = request();
        var result = gateway.translate(TestQuota.USER, request).block(WAIT);
        assertEquals("[MOCK vi] hello", result.response().segments().getFirst().text());
        var usage = result.attempts().getFirst();
        assertEquals(request.requestId(), usage.requestId());
        assertEquals("primary-v2", usage.model());
        assertEquals(TRANSLATION, usage.capability());
        assertEquals(AiUsage.Status.SUCCEEDED, usage.status());
        assertEquals(new AiUsage.Count(5, AiUsage.Source.MEASURED), usage.processedCharacters());
        assertNull(usage.inputTokens());
        assertNull(usage.estimatedCost());
        assertEquals(0, secondary.calls.get());
        assertEquals(result.attempts(), events);
    }

    @Test
    void timeoutRetriesOnceThenFallsBack() {
        var primary = mock("a", TIMEOUT);
        var secondary = mock("b", SUCCESS);
        var gateway = gateway(1, TRANSIENT, routes(), primary, secondary);
        var result = gateway.translate(TestQuota.USER, request()).block(WAIT);
        assertEquals(List.of(AiUsage.Status.FAILED, AiUsage.Status.FAILED, AiUsage.Status.SUCCEEDED),
                result.attempts().stream().map(AiUsage::status).toList());
        assertEquals(AiFailure.Code.TIMEOUT, result.attempts().getFirst().failure());
        assertEquals(3, result.attempts().stream().map(AiUsage::dispatchId).distinct().count());
        assertEquals(2, primary.calls.get());
        assertEquals(1, secondary.calls.get());
    }

    @Test
    void rateLimitWaitsForRetryAfterAndDoesNotRepeatForever() {
        var primary = mock("a", RATE_LIMIT, SUCCESS);
        var gateway = gateway(1, NONE, List.of(route("a", "test", 1)), primary);
        long start = System.nanoTime();
        var result = gateway.translate(TestQuota.USER, request()).block(WAIT);
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofMillis(120)) >= 0);
        assertEquals(AiFailure.Code.RATE_LIMITED, result.attempts().getFirst().failure());
        assertEquals(2, result.attempts().size());
    }

    @Test
    void unrepeatableDispatchStopsEvenWithFallbackEnabled() {
        var possiblyBillable = new MockTranslationProvider("a", false, TIMEOUT);
        var other = mock("b", SUCCESS);
        var gateway = gateway(3, TRANSIENT, routes(), possiblyBillable, other);
        var error = assertThrows(AiFailure.class, () -> gateway.translate(TestQuota.USER, request()).block(WAIT));
        assertEquals(AiFailure.Code.TIMEOUT, error.code());
        assertEquals(1, error.attempts().size());
        assertEquals(1, possiblyBillable.calls.get());
        assertEquals(0, other.calls.get());
    }

    @Test
    void invalidResponseIsNeverRetriedAndOnlyFallsBackWhenOptedIn() {
        var primary = mock("a", INVALID_RESPONSE);
        var other = mock("b", SUCCESS);
        var gateway = gateway(3, TRANSIENT, routes(), primary, other);
        var error = assertThrows(AiFailure.class, () -> gateway.translate(TestQuota.USER, request()).block(WAIT));
        assertEquals(AiFailure.Code.INVALID_RESPONSE, error.code());
        assertEquals(1, primary.calls.get());
        assertEquals(0, other.calls.get());
        var optedIn = gateway(3, TRANSIENT_OR_INVALID_RESPONSE, routes(), primary, other);
        assertEquals(2, optedIn.translate(TestQuota.USER, request()).block(WAIT).attempts().size());
        assertEquals(2, primary.calls.get());
    }

    @Test
    void allUnavailableFailsExplicitlyAndOpenCircuitsSkipDispatch() {
        var first = mock("a", UNAVAILABLE);
        var second = mock("b", UNAVAILABLE);
        var settings = new AiGatewayProperties(routes(), Duration.ofSeconds(1), Duration.ofSeconds(1), 0,
                Duration.ofMillis(10), Duration.ofMillis(250), 1, Duration.ofSeconds(5), TRANSIENT,
                "http://127.0.0.1:8081");
        var gateway = new AiGateway(new AiProviderRegistry(settings, List.of(first, second), List.of(), List.of()),
                settings, event -> events.add((AiUsage) event), TestQuota.stub());
        var initial = assertThrows(AiFailure.class, () -> gateway.translate(TestQuota.USER, request()).block(WAIT));
        assertEquals(AiFailure.Code.UNAVAILABLE, initial.code());
        assertEquals(2, initial.attempts().size());
        var open = assertThrows(AiFailure.class, () -> gateway.translate(TestQuota.USER, request()).block(WAIT));
        assertEquals(AiFailure.Code.UNAVAILABLE, open.code());
        assertTrue(open.attempts().isEmpty());
        assertEquals(1, first.calls.get());
        assertEquals(1, second.calls.get());
    }

    @Test
    void disposalCancelsProviderAndDoesNotDispatchFallback() throws InterruptedException {
        var cancellation = new AtomicBoolean();
        var started = new java.util.concurrent.CountDownLatch(1);
        TranslationProvider pending = new TranslationProvider() {
            public String id() { return "a"; }
            public Mono<Boolean> available(String model) { return Mono.just(true); }
            public Mono<Reply<AiResponse.Translation>> invoke(String model, AiRequest.Translation request) {
                started.countDown();
                return Mono.<Reply<AiResponse.Translation>>never().doOnCancel(() -> cancellation.set(true));
            }
        };
        var fallback = mock("b", SUCCESS);
        var gateway = gateway(3, TRANSIENT, routes(), pending, fallback);
        var subscription = gateway.translate(TestQuota.USER, request()).subscribe();
        assertTrue(started.await(2, java.util.concurrent.TimeUnit.SECONDS));
        subscription.dispose();
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2))
                .until(() -> cancellation.get() && !events.isEmpty());
        assertEquals(AiUsage.Status.CANCELLED, events.getFirst().status());
        assertEquals(0, fallback.calls.get());
    }

    @Test
    void supportsTypedSpeechAndOcrAndReportsMeasuredInputAndPages() {
        SpeechToTextProvider speech = new SpeechToTextProvider() {
            public String id() { return "fixture"; }
            public Mono<Boolean> available(String model) { return Mono.just(true); }
            public Mono<Reply<AiResponse.Transcript>> invoke(String model, AiRequest.Speech request) {
                return Mono.just(new Reply<>(new AiResponse.Transcript("fixture transcript")));
            }
        };
        OcrProvider ocr = new OcrProvider() {
            public String id() { return "fixture"; }
            public Mono<Boolean> available(String model) { return Mono.just(true); }
            public Mono<Reply<AiResponse.ExtractedText>> invoke(String model, AiRequest.Ocr request) {
                return Mono.just(new Reply<>(new AiResponse.ExtractedText("fixture page")));
            }
        };
        var settings = properties(List.of(
                new AiGatewayProperties.Route("fixture", AiCapability.SPEECH_TO_TEXT, "speech", 1, true),
                new AiGatewayProperties.Route("fixture", AiCapability.OCR, "ocr", 1, true)), 0, NONE);
        var gateway = new AiGateway(new AiProviderRegistry(settings, List.of(), List.of(speech), List.of(ocr)),
                settings, event -> events.add((AiUsage) event), TestQuota.stub());
        var transcript = gateway.transcribe(TestQuota.USER, new AiRequest.Speech(UUID.randomUUID(), new byte[32000], "en")).block(WAIT);
        assertEquals("fixture transcript", transcript.response().text());
        assertEquals(Duration.ofSeconds(1), transcript.attempts().getFirst().audioDuration());
        var extracted = gateway.extract(TestQuota.USER, new AiRequest.Ocr(UUID.randomUUID(), new byte[2], AiRequest.ImageFormat.PNG, null))
                .block(WAIT);
        assertEquals(AiCapability.OCR, extracted.attempts().getFirst().capability());
        assertEquals(new AiUsage.Count(1, AiUsage.Source.MEASURED), extracted.attempts().getFirst().processedPages());
    }

    @Test
    void circuitAllowsAProbeAfterCooldownAndIgnoresLatePreviousGenerationSuccess() {
        var breaker = new ProviderCircuit(1, Duration.ofMillis(20));
        var first = breaker.acquire();
        var concurrent = breaker.acquire();
        breaker.complete(first, new AiFailure(AiFailure.Code.UNAVAILABLE));
        breaker.complete(concurrent, null);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(2)).pollDelay(Duration.ZERO)
                .until(() -> !breaker.unavailable());
        var probe = breaker.acquire();
        assertTrue(probe.probe());
        assertNull(breaker.acquire());
        breaker.complete(probe, null);
        assertFalse(breaker.acquire().probe());
    }

    private AiGateway gateway(int retries, AiGatewayProperties.Fallback fallback, List<AiGatewayProperties.Route> routes,
            TranslationProvider... providers) {
        var settings = properties(routes, retries, fallback);
        return new AiGateway(new AiProviderRegistry(settings, List.of(providers), List.of(), List.of()),
                settings, event -> events.add((AiUsage) event), TestQuota.stub());
    }

    static AiGatewayProperties properties(List<AiGatewayProperties.Route> routes, int retries,
            AiGatewayProperties.Fallback fallback) {
        return new AiGatewayProperties(routes, Duration.ofSeconds(1), Duration.ofMillis(80), retries,
                Duration.ofMillis(5), Duration.ofMillis(250), 3, Duration.ofMillis(15), fallback,
                "http://127.0.0.1:8081");
    }

    private static List<AiGatewayProperties.Route> routes() {
        return List.of(route("a", "primary", 1), route("b", "alternate", 2));
    }

    static AiGatewayProperties.Route route(String id, String model, int priority) {
        return new AiGatewayProperties.Route(id, TRANSLATION, model, priority, true);
    }

    static AiRequest.Translation request() {
        return new AiRequest.Translation(UUID.randomUUID(), "en", "vi", List.of(new AiSegment(UUID.randomUUID(), "hello")));
    }

    private static MockTranslationProvider mock(String id, MockTranslationProvider.Scenario... scenarios) {
        return new MockTranslationProvider(id, true, scenarios);
    }

}
