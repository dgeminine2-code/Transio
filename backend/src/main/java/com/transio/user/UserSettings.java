package com.transio.user;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(schema = "usr", name = "settings")
class UserSettings {
    @Id private UUID userId;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> preferences;
    @Version private Long version;
    private Instant createdAt;
    private Instant updatedAt;

    protected UserSettings() {}

    UserSettings(UUID userId, Instant now) {
        this.userId = userId;
        preferences = Map.of();
        createdAt = now;
        updatedAt = now;
    }

    Map<String, Object> values() {
        return preferences;
    }

    void replace(Map<String, Object> values, Instant now) {
        if (!preferences.equals(values)) {
            preferences = Map.copyOf(values);
            updatedAt = now;
        }
    }
}
