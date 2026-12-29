package com.transio.auth;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(schema = "auth", name = "sessions")
class AuthSession {
    @Id private UUID id;
    private UUID userId;
    private Instant expiresAt;
    private Instant revokedAt;
    private Instant createdAt;
    private Instant updatedAt;

    protected AuthSession() {}

    AuthSession(UUID userId, Instant now, Instant expiresAt) {
        id = UUID.randomUUID();
        this.userId = userId;
        this.expiresAt = expiresAt;
        createdAt = now;
        updatedAt = now;
    }

    UUID id() {
        return id;
    }

    UUID userId() {
        return userId;
    }

    Instant expiresAt() {
        return expiresAt;
    }

    boolean activeAt(Instant now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }

    void revoke(Instant now) {
        if (revokedAt == null) {
            revokedAt = now;
            updatedAt = now;
        }
    }
}
