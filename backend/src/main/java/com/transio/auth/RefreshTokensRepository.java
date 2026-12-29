package com.transio.auth;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface RefreshTokensRepository extends JpaRepository<RefreshToken, UUID> {
    interface SessionReference {
        UUID getSessionId();
        UUID getUserId();
    }

    @Query("""
            select s.id as sessionId, s.userId as userId
            from RefreshToken t join AuthSession s on t.sessionId = s.id
            where t.tokenHash = :hash
            """)
    Optional<SessionReference> findSessionReference(byte[] hash);

    Optional<RefreshToken> findByTokenHash(byte[] hash);
}
