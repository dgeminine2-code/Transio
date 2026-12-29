package com.transio.auth;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(schema = "auth", name = "refresh_tokens")
class RefreshToken {
    @Id private UUID id;
    private UUID sessionId;
    private byte[] tokenHash;
    private UUID previousTokenId;
    private Instant expiresAt;
    private Instant usedAt;
    private Instant createdAt;

    protected RefreshToken() {}

    RefreshToken(UUID sessionId, byte[] tokenHash, UUID previousTokenId, Instant now, Instant expiresAt) {
        id = UUID.randomUUID();
        this.sessionId = sessionId;
        this.tokenHash = tokenHash;
        this.previousTokenId = previousTokenId;
        this.expiresAt = expiresAt;
        createdAt = now;
    }

    UUID id() {
        return id;
    }

    boolean used() {
        return usedAt != null;
    }

    boolean validAt(Instant now) {
        return expiresAt.isAfter(now);
    }

    void consume(Instant now) {
        usedAt = now;
    }
}
