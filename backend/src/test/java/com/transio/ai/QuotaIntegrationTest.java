package com.transio.ai;

import com.transio.quota.QuotaException;
import com.transio.quota.QuotaService;
import com.transio.user.AccountDirectory;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Mono;

import static com.transio.quota.QuotaService.Metric.*;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("test")
@SpringBootTest(properties = {
        "transio.storage.initialize-bucket=false", "spring.data.redis.host=127.0.0.1", "spring.data.redis.port=1",
        "spring.data.redis.connect-timeout=250ms", "transio.quota.limits.characters=10",
        "transio.quota.limits.requests=10", "transio.quota.limits.tokens=100",
        "transio.quota.paid-enabled=true", "transio.quota.budget-vnd=6.30",
        "transio.quota.tariffs[0].provider=paid-fixture", "transio.quota.tariffs[0].model=model",
        "transio.quota.tariffs[0].capability=TRANSLATION", "transio.quota.tariffs[0].request-vnd=0.10",
        "transio.quota.tariffs[0].input-token-vnd=0.25", "transio.quota.tariffs[0].output-token-vnd=0.50"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Testcontainers(disabledWithoutDocker = true)
class QuotaIntegrationTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");
    private static final QuotaService.Provider PAID = new QuotaService.Provider("paid-fixture", "model", "TRANSLATION", true);
    private static final QuotaService.Demand PRICE_BOUNDS = new QuotaService.Demand(0, 0, 0, 4L, 2L);
    private static final Duration WAIT = Duration.ofSeconds(10);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        var bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        registry.add("transio.auth.signing-key", () -> Base64.getEncoder().encodeToString(bytes));
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired QuotaService quota;
    @Autowired AccountDirectory accounts;
    @Autowired JdbcTemplate db;
    @Autowired StringRedisTemplate redis;
    @Autowired MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;

    @BeforeEach
    void resetIsolatedAccountingTables() {
        db.execute("truncate quota.usage_logs, quota.reservation_items, quota.reservations, quota.windows");
    }

    @Test
    void exactBoundaryAndPartialSettlementRemainAvailableWithoutRedis() {
        assertThrows(org.springframework.data.redis.RedisConnectionFailureException.class, () -> redis.hasKey("fixture"));
        var user = user();
        var reserved = quota.reserveRequest(user, UUID.randomUUID(), demand(10));
        assertMoney("0", balance(user, CHARACTERS).remaining());
        assertTrue(balance(user, CHARACTERS).warning());
        assertEquals(QuotaException.Code.QUOTA_EXCEEDED, assertThrows(QuotaException.class,
                () -> quota.reserveRequest(user, UUID.randomUUID(), demand(1))).code());
        quota.activate(reserved);
        quota.finishPartialRequest(reserved, demand(8));
        quota.finishPartialRequest(reserved, demand(8));
        assertMoney("8", balance(user, CHARACTERS).used());
        assertMoney("0", balance(user, CHARACTERS).reserved());
        assertMoney("2", balance(user, CHARACTERS).remaining());
        var unused = quota.reserveRequest(user, UUID.randomUUID(), demand(2));
        quota.finishRequest(unused, false);
        assertMoney("1", balance(user, REQUESTS).used());
        var newPeriod = balance(user, CHARACTERS);
        assertEquals(86_400, Duration.between(newPeriod.periodStart(), newPeriod.periodEnd()).getSeconds());
    }

    @Test
    void simultaneousReservationsCannotOverspendAUserLimit() throws Exception {
        var user = user();
        var start = new CountDownLatch(1);
        var accepted = new AtomicInteger();
        var rejected = new AtomicInteger();
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Void> attempt = () -> {
                assertTrue(start.await(3, TimeUnit.SECONDS));
                try {
                    quota.reserveRequest(user, UUID.randomUUID(), demand(7));
                    accepted.incrementAndGet();
                } catch (QuotaException error) {
                    assertEquals(QuotaException.Code.QUOTA_EXCEEDED, error.code());
                    rejected.incrementAndGet();
                }
                return null;
            };
            var first = workers.submit(attempt);
            var second = workers.submit(attempt);
            start.countDown();
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertEquals(1, accepted.get());
        assertEquals(1, rejected.get());
        assertMoney("7", balance(user, CHARACTERS).reserved());
    }

    @Test
    void budgetReservationIsExactAndFailureRetainsUnknownCostUntilReconciliation() {
        var user = user();
        var request = quota.startRequest(user, UUID.randomUUID(), demand(0));
        var first = quota.startDispatch(request, UUID.randomUUID(), PAID, PRICE_BOUNDS);
        var second = quota.startDispatch(request, UUID.randomUUID(), PAID, PRICE_BOUNDS);
        quota.startDispatch(request, UUID.randomUUID(), PAID, PRICE_BOUNDS);
        assertMoney("6.30", quota.budget().reserved());
        assertTrue(quota.budget().warning());
        assertEquals(QuotaException.Code.BUDGET_EXCEEDED, assertThrows(QuotaException.class,
                () -> quota.startDispatch(request, UUID.randomUUID(), PAID, PRICE_BOUNDS)).code());
        quota.finishDispatch(first, usage(QuotaService.Status.SUCCEEDED, count(2), count(1), null));
        quota.finishDispatch(first, usage(QuotaService.Status.SUCCEEDED, count(2), count(1), null));
        quota.finishDispatch(second, usage(QuotaService.Status.FAILED, null, null, null));
        assertMoney("1.10", quota.budget().used());
        assertMoney("4.20", quota.budget().reserved());
        assertEquals(1, totals().unknownCostRequests());
        quota.reconcileDispatch(second, usage(QuotaService.Status.FAILED, count(2), count(1), new BigDecimal("0.3333333")));
        quota.reconcileDispatch(second, usage(QuotaService.Status.FAILED, count(2), count(1), new BigDecimal("0.3333333")));
        assertMoney("1.433334", quota.budget().used());
        assertMoney("2.10", quota.budget().reserved());
        assertEquals(2, totals().requests());
        assertEquals(1, totals().failures());
        assertEquals(0, totals().unknownCostRequests());
        assertMoney("6", balance(user, TOKENS).used());
    }

    @Test
    void expiryReleasesUnusedWorkAndProtectsInFlightExposure() {
        var user = user();
        var unused = quota.reserveRequest(user, UUID.randomUUID(), demand(4));
        var request = quota.startRequest(user, UUID.randomUUID(), demand(5));
        var attempt = quota.startDispatch(request, UUID.randomUUID(), PAID, PRICE_BOUNDS);
        db.update("update quota.reservations set expires_at=now()-interval '1 minute' where user_id=?", user);
        quota.recoverExpired();
        assertMoney("5", balance(user, CHARACTERS).reserved());
        assertMoney("2.10", quota.budget().reserved());
        assertEquals("CLOSED", state(unused));
        assertEquals("RECONCILE", state(attempt));
        assertEquals(QuotaException.Code.INVALID_RESERVATION,
                assertThrows(QuotaException.class, () -> quota.activate(unused)).code());
        quota.finishRequest(request, false);
        quota.reconcileDispatch(attempt, usage(QuotaService.Status.CANCELLED, count(0), count(0), BigDecimal.ZERO));
        assertMoney("0", quota.budget().reserved());
        assertMoney("0", balance(user, CHARACTERS).reserved());
    }

    @Test
    void reconcilesTokenCountsReceivedInSeparateReports() {
        var user = user();
        var request = quota.startRequest(user, UUID.randomUUID(), demand(0));
        var dispatch = quota.startDispatch(request, UUID.randomUUID(), PAID, PRICE_BOUNDS);
        quota.finishDispatch(dispatch, usage(QuotaService.Status.FAILED, count(2), null, null));
        assertEquals("RECONCILE", state(dispatch));
        assertMoney("6", balance(user, TOKENS).reserved());

        quota.reconcileDispatch(dispatch, usage(QuotaService.Status.FAILED, null, count(1), BigDecimal.ONE));
        assertEquals("CLOSED", state(dispatch));
        assertMoney("3", balance(user, TOKENS).used());
        assertMoney("0", balance(user, TOKENS).reserved());
        assertMoney("1", quota.budget().used());
        assertMoney("0", quota.budget().reserved());
    }

    @Test
    void rollsBackEarlierCountersWhenAnotherMetricRejectsTheReservation() {
        var user = user();
        for (int i = 0; i < 10; i++) {
            quota.reserveRequest(user, UUID.randomUUID(), demand(0));
        }
        var rejected = UUID.randomUUID();
        assertEquals(QuotaException.Code.QUOTA_EXCEEDED, assertThrows(QuotaException.class,
                () -> quota.reserveRequest(user, rejected, demand(1))).code());
        assertMoney("0", balance(user, CHARACTERS).reserved());
        assertEquals(0, db.queryForObject(
                "select count(*) from quota.reservations where user_id=? and operation_id=?",
                Integer.class, user, rejected));
    }

    @Test
    void gatewayDeniesUnknownPriceBeforeDispatchAndRecordsLocalSuccessOnlyOnce() {
        var user = user();
        var calls = new AtomicInteger();
        var denied = gateway("unpriced-fixture", true, calls, false);
        var error = assertThrows(AiFailure.class, () -> denied.translate(user, AiGatewayTest.request()).block(WAIT));
        assertEquals(AiFailure.Code.UNKNOWN_PRICING, error.code());
        assertEquals(0, calls.get());
        var local = gateway("local-fixture", false, calls, false);
        var request = AiGatewayTest.request();
        local.translate(user, request).block(WAIT);
        assertEquals(AiFailure.Code.DUPLICATE_OPERATION, assertThrows(AiFailure.class,
                () -> local.translate(user, request).block(WAIT)).code());
        assertEquals(1, calls.get());
        assertEquals(1, totals().requests());
        assertMoney("5", balance(user, CHARACTERS).used());
        assertNull(totals().estimatedCostVnd());
    }

    @Test
    void gatewayCancellationRecordsDispatchAndReleasesUnprocessedCharacters() {
        var user = user();
        var calls = new AtomicInteger();
        var gateway = gateway("local-pending", false, calls, true);
        var subscription = gateway.translate(user, AiGatewayTest.request()).subscribe();
        try {
            await().atMost(WAIT).until(() -> calls.get() == 1);
            assertMoney("5", balance(user, CHARACTERS).reserved());
        } finally {
            subscription.dispose();
        }
        await().atMost(WAIT).until(() -> balance(user, CHARACTERS).reserved().signum() == 0 && !providerTotals().isEmpty());
        assertMoney("0", balance(user, CHARACTERS).used());
        assertEquals(1, totals().failures());
        assertEquals("CANCELLED", db.queryForObject("select status from quota.usage_logs", String.class));
    }

    @Test
    void usageEndpointUsesTheAuthenticatedOwnerAndNeverReturnsProviderBudget() throws Exception {
        var other = user();
        var otherRequest = quota.startRequest(other, UUID.randomUUID(), demand(9));
        quota.finishRequest(otherRequest, true);
        String password = "quota-fixture-" + UUID.randomUUID();
        String email = UUID.randomUUID() + "@example.invalid";
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON).content(
                json.writeValueAsBytes(Map.of("email", email, "fullName", "Quota fixture", "password", password))))
                .andExpect(status().isCreated());
        var login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content(
                json.writeValueAsBytes(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn();
        String bearer = "Bearer " + json.readTree(login.getResponse().getContentAsByteArray()).get("accessToken").asText();
        mvc.perform(get("/api/v1/users/me/usage")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/{id}/usage", other).header("Authorization", bearer)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/users/me/usage").param("userId", other.toString()).header("Authorization", bearer))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$[?(@.metric == 'CHARACTERS')].used").value(org.hamcrest.Matchers.contains(0)))
                .andExpect(jsonPath("$[?(@.metric == 'COST_VND')]").isEmpty());
    }

    private AiGateway gateway(String id, boolean paid, AtomicInteger calls, boolean pending) {
        TranslationProvider fixture = new TranslationProvider() {
            public String id() { return id; }
            public boolean mayBill() { return paid; }
            public Mono<Boolean> available(String model) { return Mono.just(true); }
            public TokenBounds tokenBounds(String model, AiRequest.Translation request) { return new TokenBounds(4L, 2L); }
            public Mono<Reply<AiResponse.Translation>> invoke(String model, AiRequest.Translation request) {
                calls.incrementAndGet();
                return pending ? Mono.never() : Mono.just(new Reply<>(new AiResponse.Translation(request.segments()),
                        new AiUsage.Count(2, AiUsage.Source.PROVIDER_REPORTED),
                        new AiUsage.Count(1, AiUsage.Source.PROVIDER_REPORTED), null));
            }
        };
        var settings = new AiGatewayProperties(List.of(AiGatewayTest.route(id, "model", 1)),
                Duration.ofSeconds(1), WAIT, 0, Duration.ofMillis(10), Duration.ofSeconds(1),
                3, Duration.ofSeconds(1), AiGatewayProperties.Fallback.NONE, "http://127.0.0.1:8081");
        return new AiGateway(new AiProviderRegistry(settings, List.of(fixture), List.of(), List.of()),
                settings, event -> {}, quota);
    }

    private UUID user() {
        return accounts.createUser(UUID.randomUUID() + "@example.invalid", "Quota fixture", Instant.now()).id();
    }

    private QuotaService.Demand demand(long characters) {
        return new QuotaService.Demand(characters, 0, 0, null, null);
    }

    private QuotaService.Balance balance(UUID user, QuotaService.Metric metric) {
        return quota.usage(user).stream().filter(row -> row.metric() == metric).findFirst().orElseThrow();
    }

    private static QuotaService.Count count(long amount) {
        return new QuotaService.Count(amount, QuotaService.Source.PROVIDER_REPORTED);
    }

    private QuotaService.Usage usage(QuotaService.Status status, QuotaService.Count input, QuotaService.Count output,
            BigDecimal cost) {
        return new QuotaService.Usage(status, null, input, output, 0L, 0L, 0L, 12L, cost);
    }

    private List<QuotaService.ProviderTotals> providerTotals() {
        return quota.providerTotals(Instant.now().minusSeconds(120), Instant.now().plusSeconds(120));
    }

    private QuotaService.ProviderTotals totals() {
        return providerTotals().getFirst();
    }

    private String state(QuotaService.Ticket ticket) {
        return db.queryForObject("select state from quota.reservations where user_id=? and operation_id=?",
                String.class, ticket.userId(), ticket.operationId());
    }

    private static void assertMoney(String expected, BigDecimal value) {
        assertEquals(0, new BigDecimal(expected).compareTo(value));
    }
}
