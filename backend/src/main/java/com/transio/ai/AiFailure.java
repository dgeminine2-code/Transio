package com.transio.ai;

import java.time.Duration;
import java.util.List;

/** Sanitized gateway failure. Raw provider responses and request content never belong here. */
public final class AiFailure extends RuntimeException {
    public enum Code {
        NO_PROVIDER, UNAVAILABLE, TIMEOUT, RATE_LIMITED, INVALID_RESPONSE, REJECTED, AUTHENTICATION_FAILED, INTERNAL,
        QUOTA_EXCEEDED, BUDGET_EXCEEDED, PAID_DISABLED, UNKNOWN_PRICING, UNKNOWN_USAGE, DUPLICATE_OPERATION,
        ACCOUNTING_UNAVAILABLE
    }

    private final Code code;
    private final Duration retryAfter;
    private final List<AiUsage> attempts;

    AiFailure(Code code) {
        this(code, null, List.of());
    }

    AiFailure(Code code, Duration retryAfter) {
        this(code, retryAfter, List.of());
    }

    AiFailure(Code code, Duration retryAfter, List<AiUsage> attempts) {
        super("AI gateway: " + code);
        this.code = code;
        this.retryAfter = retryAfter;
        this.attempts = List.copyOf(attempts);
    }

    public Code code() {
        return code;
    }

    public Duration retryAfter() {
        return retryAfter;
    }

    public List<AiUsage> attempts() {
        return attempts;
    }

    boolean transientFailure() {
        return code == Code.TIMEOUT || code == Code.RATE_LIMITED || code == Code.UNAVAILABLE;
    }
}
