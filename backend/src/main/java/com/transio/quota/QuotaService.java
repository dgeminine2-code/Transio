package com.transio.quota;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static com.transio.quota.QuotaException.Code.*;

/** Public boundary for trusted backend modules. The HTTP controller supplies its owner from the principal. */
@Service
public class QuotaService {
    public enum Metric { REQUESTS, CHARACTERS, TOKENS, AUDIO_MILLIS, PAGES, COST_VND }
    public enum Status { SUCCEEDED, FAILED, CANCELLED, UNKNOWN }
    public enum Source { MEASURED, PROVIDER_REPORTED, ESTIMATED }
    public record Ticket(UUID userId, UUID operationId) {
        public Ticket {
            Objects.requireNonNull(userId);
            Objects.requireNonNull(operationId);
        }
    }
    public record Provider(String id, String model, String capability, boolean mayBill) {
        public Provider {
            Objects.requireNonNull(id);
            Objects.requireNonNull(model);
            Objects.requireNonNull(capability);
        }
    }
    public record Demand(long characters, long pages, long audioMillis, Long inputUpper, Long outputUpper) {
        public Demand {
            requireNonnegative(characters, pages, audioMillis, inputUpper, outputUpper);
        }
    }
    public record Count(long amount, Source source) {
        public Count {
            requireNonnegative(amount);
            Objects.requireNonNull(source);
        }
    }
    public record Usage(Status status, String failureCode, Count inputTokens, Count outputTokens,
                        Long characters, Long pages, Long audioMillis, Long latencyMillis, BigDecimal providerEstimateVnd) {
        public Usage {
            Objects.requireNonNull(status);
            requireNonnegative(characters, pages, audioMillis, latencyMillis);
            if (providerEstimateVnd != null && (providerEstimateVnd.signum() < 0
                    || providerEstimateVnd.compareTo(BigDecimal.TEN.pow(24)) >= 0)) {
                throw new IllegalArgumentException("Invalid cost estimate");
            }
        }
    }
    record Bounds(Instant start, Instant end) {}
    public record Balance(Metric metric, Instant periodStart, Instant periodEnd, BigDecimal used,
                          BigDecimal reserved, BigDecimal limit, BigDecimal remaining, boolean warning) {}
    public record ProviderTotals(String provider, String model, String capability, long requests, long failures,
                                 BigDecimal estimatedCostVnd, long unknownCostRequests) {}

    private static final BigDecimal ZERO = BigDecimal.ZERO;
    private final QuotaStore store;
    private final QuotaProperties config;
    private final TransactionTemplate transactions;

    QuotaService(QuotaStore store, QuotaProperties config, TransactionTemplate transactions) {
        this.store = store;
        this.config = config;
        this.transactions = transactions;
    }

    /** Reserve a job before execution. Call activate before work, or release an unused reservation via finishRequest. */
    @Transactional
    public Ticket reserveRequest(UUID userId, UUID requestId, Demand demand) {
        return reserveRequest(userId, requestId, demand, "HELD");
    }

    /** Used by the gateway to reserve and start atomically before dispatch. */
    @Transactional
    public Ticket startRequest(UUID userId, UUID requestId, Demand demand) {
        return reserveRequest(userId, requestId, demand, "IN_FLIGHT");
    }

    private Ticket reserveRequest(UUID userId, UUID requestId, Demand demand, String state) {
        var amounts = new EnumMap<Metric, BigDecimal>(Metric.class);
        amounts.put(Metric.REQUESTS, BigDecimal.ONE);
        if (demand.characters() > 0) {
            amounts.put(Metric.CHARACTERS, BigDecimal.valueOf(demand.characters()));
        }
        if (demand.pages() > 0) {
            amounts.put(Metric.PAGES, BigDecimal.valueOf(demand.pages()));
        }
        if (demand.audioMillis() > 0) {
            amounts.put(Metric.AUDIO_MILLIS, BigDecimal.valueOf(demand.audioMillis()));
        }
        var ticket = new Ticket(userId, requestId);
        open(ticket, requestId, "REQUEST", state, null, amounts);
        return ticket;
    }

    @Transactional
    public void activate(Ticket ticket) {
        var now = Instant.now();
        if (store.activate(ticket, now, now.plus(config.reservationTtl())) != 1) {
            throw new QuotaException(INVALID_RESERVATION);
        }
    }

    @Transactional
    public Ticket startDispatch(Ticket request, UUID dispatchId, Provider provider, Demand demand) {
        var parent = lock(request, "REQUEST");
        if (!parent.state().equals("IN_FLIGHT") || !parent.expiresAt().isAfter(Instant.now())) {
            throw new QuotaException(INVALID_RESERVATION);
        }
        var amounts = new EnumMap<Metric, BigDecimal>(Metric.class);
        var input = quantity(demand.inputUpper());
        var output = quantity(demand.outputUpper());
        if (limit(request.userId(), Metric.TOKENS) != null && (input == null || output == null)) {
            throw new QuotaException(UNKNOWN_USAGE);
        }
        amounts.put(Metric.TOKENS, knownOrZero(input).add(knownOrZero(output)));
        if (provider.mayBill()) {
            if (!config.paidEnabled()) {
                throw new QuotaException(PAID_DISABLED);
            }
            var estimate = price(provider, input, output, quantity(demand.characters()), quantity(demand.pages()),
                    quantity(demand.audioMillis()));
            if (estimate == null) {
                throw new QuotaException(UNKNOWN_PRICING);
            }
            if (config.budgetVnd() == null) {
                throw new QuotaException(BUDGET_EXCEEDED);
            }
            amounts.put(Metric.COST_VND, estimate);
        }
        var ticket = new Ticket(request.userId(), dispatchId);
        open(ticket, parent.requestId(), "DISPATCH", "IN_FLIGHT", provider, amounts);
        return ticket;
    }

    @Transactional
    public void finishRequest(Ticket ticket, boolean success) {
        completeRequest(ticket, success, null);
    }

    /** Settle only confirmed work when a document or stream completes partially. */
    @Transactional
    public void finishPartialRequest(Ticket ticket, Demand processed) {
        completeRequest(ticket, true, Objects.requireNonNull(processed));
    }

    private void completeRequest(Ticket ticket, boolean success, Demand processed) {
        var row = lock(ticket, "REQUEST");
        if (row.state().equals("CLOSED")) {
            return;
        }
        boolean started = !row.state().equals("HELD");
        if (success && !started) {
            throw new QuotaException(INVALID_RESERVATION);
        }
        var items = store.items(ticket);
        if (processed != null) {
            var reserved = new EnumMap<Metric, BigDecimal>(Metric.class);
            items.forEach(item -> reserved.put(item.window().metric(), item.held()));
            requireWithin(reserved, Metric.CHARACTERS, processed.characters());
            requireWithin(reserved, Metric.PAGES, processed.pages());
            requireWithin(reserved, Metric.AUDIO_MILLIS, processed.audioMillis());
        }
        for (var item : items) {
            var metric = item.window().metric();
            BigDecimal actual = success || (started && metric == Metric.REQUESTS) ? item.held() : ZERO;
            if (processed != null) {
                actual = switch (metric) {
                    case CHARACTERS -> quantity(processed.characters());
                    case PAGES -> quantity(processed.pages());
                    case AUDIO_MILLIS -> quantity(processed.audioMillis());
                    default -> actual;
                };
            }
            store.apply(ticket, item, actual);
        }
        store.state(ticket, "CLOSED");
    }

    private static void requireWithin(Map<Metric, BigDecimal> reserved, Metric metric, long value) {
        if (quantity(value).compareTo(reserved.getOrDefault(metric, ZERO)) > 0) {
            throw new QuotaException(INVALID_RESERVATION);
        }
    }

    @Transactional
    public void markUncertain(Ticket ticket) {
        store.lock(ticket).filter(row -> row.state().equals("IN_FLIGHT"))
                .ifPresent(row -> store.state(ticket, "RECONCILE"));
    }

    @Transactional
    public void finishDispatch(Ticket ticket, Usage usage) {
        var row = lock(ticket, "DISPATCH");
        if (!row.state().equals("CLOSED") && !store.logged(ticket)) {
            settle(row, usage, false);
        }
    }

    /** Supply independently reconciled usage/estimate after an ambiguous dispatch. Replays after closure do nothing. */
    @Transactional
    public void reconcileDispatch(Ticket ticket, Usage usage) {
        var row = lock(ticket, "DISPATCH");
        if (row.state().equals("CLOSED")) {
            return;
        }
        if (!row.state().equals("RECONCILE")) {
            throw new QuotaException(INVALID_RESERVATION);
        }
        settle(row, usage, true);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Balance> usage(UUID userId) {
        var period = bounds(Instant.now(), config.userPeriod());
        return Arrays.stream(Metric.values()).filter(metric -> metric != Metric.COST_VND)
                .map(metric -> balance(userId, metric, period)).toList();
    }

    @Transactional(readOnly = true)
    public Balance budget() {
        return balance(null, Metric.COST_VND, bounds(Instant.now(), config.budgetPeriod()));
    }

    @Transactional(readOnly = true)
    public List<ProviderTotals> providerTotals(Instant from, Instant to) {
        if (!to.isAfter(from)) {
            throw new IllegalArgumentException("Invalid usage period");
        }
        return store.providers(from, to);
    }

    public void recoverExpired() {
        for (int i = 0; i < 100; i++) {
            Boolean found = transactions.execute(transaction -> store.lockExpired(Instant.now()).map(row -> {
                if (row.state().equals("HELD")) {
                    store.items(row.ticket()).forEach(item -> store.apply(row.ticket(), item, ZERO));
                    store.state(row.ticket(), "CLOSED");
                } else {
                    store.state(row.ticket(), "RECONCILE");
                }
                return true;
            }).orElse(false));
            if (!Boolean.TRUE.equals(found)) {
                return;
            }
        }
    }

    private void settle(QuotaStore.Reservation row, Usage usage, boolean reconciliation) {
        var input = usage.inputTokens() == null ? null : quantity(usage.inputTokens().amount());
        var output = usage.outputTokens() == null ? null : quantity(usage.outputTokens().amount());
        if (reconciliation && (input == null || output == null)) {
            // The reservation is locked. Use earlier evidence for the counter as well as the ledger.
            var previous = store.knownTokens(row.ticket());
            input = input == null ? previous.input() : input;
            output = output == null ? previous.output() : output;
        }
        var estimate = usage.providerEstimateVnd();
        String source = estimate == null ? (row.mayBill() ? "UNKNOWN" : "NOT_BILLABLE") : "PROVIDER_ESTIMATE";
        if (estimate == null && row.mayBill() && usage.status() == Status.SUCCEEDED && !reconciliation) {
            estimate = price(row.provider(), input, output, quantity(usage.characters()), quantity(usage.pages()),
                    quantity(usage.audioMillis()));
            if (estimate != null) {
                source = "TARIFF_ESTIMATE";
            }
        }
        if (estimate != null) {
            estimate = money(estimate);
        }
        boolean unresolved = false;
        for (var item : store.items(row.ticket())) {
            BigDecimal actual;
            if (item.window().metric() == Metric.COST_VND) {
                actual = estimate;
            } else if ((input == null || output == null) && item.held().signum() > 0) {
                actual = null;
            } else {
                actual = knownOrZero(input).add(knownOrZero(output));
            }
            if (actual == null) {
                unresolved = true;
            } else {
                store.apply(row.ticket(), item, actual);
            }
        }
        store.usage(row.ticket(), usage, estimate, source);
        store.state(row.ticket(), unresolved ? "RECONCILE" : "CLOSED");
    }

    private void open(Ticket ticket, UUID requestId, String kind, String state, Provider provider,
            Map<Metric, BigDecimal> amounts) {
        var now = Instant.now();
        if (!store.insert(ticket, requestId, kind, state, provider, now.plus(config.reservationTtl()))) {
            throw new QuotaException(DUPLICATE_OPERATION);
        }
        amounts.entrySet().stream().sorted(Comparator.comparing(entry -> entry.getKey().name())).forEach(entry -> {
            var metric = entry.getKey();
            boolean budget = metric == Metric.COST_VND;
            UUID user = budget ? null : ticket.userId();
            var window = store.ensureWindow(user, metric, bounds(now, budget ? config.budgetPeriod() : config.userPeriod()));
            if (!store.hold(ticket, window, entry.getValue(), limit(user, metric))) {
                throw new QuotaException(budget ? BUDGET_EXCEEDED : QUOTA_EXCEEDED);
            }
        });
    }

    private QuotaStore.Reservation lock(Ticket ticket, String kind) {
        return store.lock(ticket).filter(row -> row.kind().equals(kind))
                .orElseThrow(() -> new QuotaException(INVALID_RESERVATION));
    }

    private BigDecimal limit(UUID user, Metric metric) {
        if (metric == Metric.COST_VND) {
            return config.budgetVnd();
        }
        return quantity(config.userLimits().getOrDefault(user, Map.of()).getOrDefault(metric, config.limits().get(metric)));
    }

    private Balance balance(UUID user, Metric metric, Bounds period) {
        var window = store.window(user, metric, period);
        var used = window.map(QuotaStore.Window::used).orElse(ZERO);
        var held = window.map(QuotaStore.Window::held).orElse(ZERO);
        var limit = limit(user, metric);
        var total = used.add(held);
        boolean warning = limit != null && total.signum() > 0 &&
                total.multiply(BigDecimal.valueOf(100)).compareTo(limit.multiply(BigDecimal.valueOf(config.warningPercent()))) >= 0;
        return new Balance(metric, period.start(), period.end(), used, held, limit,
                limit == null ? null : limit.subtract(total).max(ZERO), warning);
    }

    private BigDecimal price(Provider provider, BigDecimal input, BigDecimal output, BigDecimal characters,
            BigDecimal pages, BigDecimal audioMillis) {
        var tariff = config.tariffs().stream().filter(rate -> rate.provider().equals(provider.id())
                && rate.model().equals(provider.model()) && rate.capability().equals(provider.capability()))
                .findFirst().orElse(null);
        if (tariff == null) {
            return null;
        }
        BigDecimal[] rates = {tariff.inputTokenVnd(), tariff.outputTokenVnd(), tariff.characterVnd(),
                tariff.pageVnd(), tariff.audioMillisVnd()};
        BigDecimal[] usage = {input, output, characters, pages, audioMillis};
        BigDecimal total = tariff.requestVnd();
        for (int i = 0; i < rates.length; i++) {
            if (rates[i].signum() != 0) {
                if (usage[i] == null) {
                    return null;
                }
                total = total.add(rates[i].multiply(usage[i]));
            }
        }
        return money(total);
    }

    static Bounds bounds(Instant now, QuotaProperties.Period period) {
        var date = now.atZone(ZoneOffset.UTC).toLocalDate();
        if (period == QuotaProperties.Period.MONTH) {
            var first = date.withDayOfMonth(1);
            return new Bounds(first.atStartOfDay().toInstant(ZoneOffset.UTC),
                    first.plusMonths(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        }
        var start = now.truncatedTo(ChronoUnit.DAYS);
        return new Bounds(start, start.plus(1, ChronoUnit.DAYS));
    }

    private static BigDecimal money(BigDecimal amount) {
        var rounded = amount.setScale(6, RoundingMode.CEILING);
        if (rounded.precision() > 30) {
            throw new IllegalArgumentException("Cost exceeds accounting range");
        }
        return rounded;
    }

    private static BigDecimal quantity(Long amount) {
        return amount == null ? null : BigDecimal.valueOf(amount);
    }

    private static BigDecimal knownOrZero(BigDecimal amount) {
        return amount == null ? ZERO : amount;
    }

    private static void requireNonnegative(Long... values) {
        if (Arrays.stream(values).anyMatch(value -> value != null && value < 0)) {
            throw new IllegalArgumentException("Usage cannot be negative");
        }
    }
}
