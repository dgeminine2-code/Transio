package com.transio.auth;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(schema = "auth", name = "credentials")
class PasswordCredential {
    @Id private UUID userId;
    private String passwordHash;
    private Instant passwordChangedAt;
    private Instant createdAt;
    private Instant updatedAt;

    protected PasswordCredential() {}

    PasswordCredential(UUID userId, String passwordHash, Instant now) {
        this.userId = userId;
        this.passwordHash = passwordHash;
        passwordChangedAt = now;
        createdAt = now;
        updatedAt = now;
    }

    String hash() {
        return passwordHash;
    }
}
