package com.transio.ai;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

/** A completed dispatch's metadata. Numbers absent from the provider are null, not zero. */
public record AiUsage(UUID requestId, UUID dispatchId, String provider, String model, AiCapability capability,
                      int attempt, Count inputTokens, Count outputTokens, Duration audioDuration,
                      Count processedCharacters, Count processedPages, Duration latency,
                      Status status, AiFailure.Code failure, EstimatedCost estimatedCost) {
    public enum Source { MEASURED, PROVIDER_REPORTED, ESTIMATED }
    public enum Status { SUCCEEDED, FAILED, CANCELLED }

    public record Count(long value, Source source) {
        public Count {
            if (value < 0) {
                throw new IllegalArgumentException("Usage cannot be negative");
            }
            Objects.requireNonNull(source);
        }
    }

    public record EstimatedCost(BigDecimal amount, Currency currency) {
        public EstimatedCost {
            if (Objects.requireNonNull(amount).signum() < 0) {
                throw new IllegalArgumentException("Cost cannot be negative");
            }
            Objects.requireNonNull(currency);
        }
    }
}
