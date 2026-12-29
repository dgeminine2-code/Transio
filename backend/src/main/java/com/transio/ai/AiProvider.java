package com.transio.ai;

import reactor.core.publisher.Mono;

interface AiProvider<Q extends AiRequest, R extends AiResponse> {
    String id();

    Mono<Boolean> available(String model);

    Mono<Reply<R>> invoke(String model, Q request);

    /** Chargeability is opt-out only for adapters with a known non-billable transport. */
    default boolean mayBill() {
        return true;
    }

    /** Adapter-enforced upper bounds, including prompt/template overhead. Unknown bounds are left absent. */
    default TokenBounds tokenBounds(String model, Q request) {
        return new TokenBounds(null, null);
    }

    /** Explicit opt-in only for operations with no risk of duplicating provider charges. */
    default boolean safeToRepeat() {
        return false;
    }

    record TokenBounds(Long input, Long output) {}

    record Reply<R extends AiResponse>(R response, AiUsage.Count inputTokens,
                                      AiUsage.Count outputTokens, AiUsage.EstimatedCost estimatedCost) {
        Reply(R response) {
            this(response, null, null, null);
        }
    }
}
