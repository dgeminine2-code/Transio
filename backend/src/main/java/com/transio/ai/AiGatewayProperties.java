package com.transio.ai;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("transio.ai")
record AiGatewayProperties(List<Route> routes,
                           @DefaultValue("2s") Duration connectTimeout,
                           @DefaultValue("10s") Duration requestTimeout,
                           @DefaultValue("1") int maxRetries,
                           @DefaultValue("200ms") Duration retryBackoff,
                           @DefaultValue("2s") Duration maxBackoff,
                           @DefaultValue("3") int circuitFailureThreshold,
                           @DefaultValue("30s") Duration circuitCooldown,
                           @DefaultValue("TRANSIENT") Fallback fallback,
                           @DefaultValue("http://127.0.0.1:8081") String llamaBaseUrl) {
    enum Fallback { NONE, TRANSIENT, TRANSIENT_OR_INVALID_RESPONSE }

    record Route(String provider, AiCapability capability, String model, @DefaultValue("100") int priority,
                 @DefaultValue("false") boolean enabled) {}

    AiGatewayProperties {
        routes = routes == null ? List.of() : List.copyOf(routes);
        requireDuration(connectTimeout, Duration.ofSeconds(30));
        requireDuration(requestTimeout, Duration.ofMinutes(2));
        requireDuration(retryBackoff, Duration.ofSeconds(30));
        requireDuration(maxBackoff, Duration.ofSeconds(30));
        requireDuration(circuitCooldown, Duration.ofMinutes(10));
        if (maxRetries < 0 || maxRetries > 3 || circuitFailureThreshold < 1 || circuitFailureThreshold > 20
                || retryBackoff.compareTo(maxBackoff) > 0 || fallback == null) {
            throw new IllegalArgumentException("Invalid AI retry, circuit or fallback settings");
        }
    }

    private static void requireDuration(Duration value, Duration limit) {
        if (value == null || value.compareTo(Duration.ofMillis(1)) < 0 || value.compareTo(limit) > 0) {
            throw new IllegalArgumentException("AI timeouts and delays must be positive and bounded");
        }
    }
}
