package com.transio.storage;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("transio.storage")
record StorageProperties(String bucket, @DefaultValue("20000000") long maxBytes,
        @DefaultValue("24h") Duration retention, @DefaultValue("15m") Duration pendingTtl,
        @DefaultValue("1m") Duration retryDelay) {
    StorageProperties {
        if (bucket == null || bucket.isBlank() || maxBytes < 1 || maxBytes > 100_000_000
                || retention.isNegative() || retention.isZero()
                || pendingTtl.compareTo(Duration.ofMinutes(1)) < 0
                || retryDelay.isNegative() || retryDelay.isZero()) {
            throw new IllegalArgumentException("Invalid storage configuration");
        }
    }
}
