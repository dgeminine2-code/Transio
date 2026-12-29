package com.transio.ai;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import reactor.core.publisher.Mono;

/** Reproducible fixture compiled only in the test source set. */
final class MockTranslationProvider implements TranslationProvider {
    enum Scenario { SUCCESS, TIMEOUT, RATE_LIMIT, UNAVAILABLE, INVALID_RESPONSE }

    private final String id;
    private final boolean replaySafe;
    private final List<Scenario> scenarios;
    final AtomicInteger calls = new AtomicInteger();

    MockTranslationProvider(String id, boolean replaySafe, Scenario... scenarios) {
        this.id = id;
        this.replaySafe = replaySafe;
        this.scenarios = List.of(scenarios);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public boolean safeToRepeat() {
        return replaySafe;
    }

    @Override
    public boolean mayBill() {
        return false;
    }

    @Override
    public Mono<Boolean> available(String model) {
        return Mono.just(scenarios.getFirst() != Scenario.UNAVAILABLE);
    }

    @Override
    public Mono<Reply<AiResponse.Translation>> invoke(String model, AiRequest.Translation request) {
        return switch (scenarios.get(Math.min(calls.getAndIncrement(), scenarios.size() - 1))) {
            case SUCCESS -> Mono.just(new Reply<>(new AiResponse.Translation(request.segments().stream()
                    .map(segment -> new AiSegment(segment.id(), "[MOCK " + request.targetLanguage() + "] " + segment.text()))
                    .toList())));
            case INVALID_RESPONSE -> Mono.just(new Reply<>(new AiResponse.Translation(List.of())));
            case TIMEOUT -> Mono.never();
            case RATE_LIMIT -> Mono.error(new AiFailure(AiFailure.Code.RATE_LIMITED, Duration.ofMillis(120)));
            case UNAVAILABLE -> Mono.error(new AiFailure(AiFailure.Code.UNAVAILABLE));
        };
    }
}
