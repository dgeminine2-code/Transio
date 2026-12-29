package com.transio.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("transio.auth")
record AuthProperties(String signingKey, Duration accessTtl, Duration refreshTtl, String ownerEmail,
                      String ownerPassword) {
    AuthProperties {
        if (!wholeSeconds(accessTtl) || !wholeSeconds(refreshTtl) || accessTtl.compareTo(refreshTtl) >= 0) {
            throw new IllegalArgumentException("Configure positive token lifetimes in whole seconds, with access shorter than refresh");
        }
    }

    private static boolean wholeSeconds(Duration duration) {
        return duration != null && duration.toSeconds() > 0 && duration.getNano() == 0;
    }

    @Override
    public String toString() {
        return "AuthProperties[accessTtl=" + accessTtl + ", refreshTtl=" + refreshTtl + "]";
    }
}
