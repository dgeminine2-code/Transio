package com.transio.auth;

import com.transio.user.AccountDirectory;
import com.transio.user.AccountDirectory.Account;
import com.transio.user.AccountDirectory.Status;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AuthenticationService {
    record Tokens(String accessToken, String refreshToken, String tokenType,
                  Instant accessExpiresAt, Instant refreshExpiresAt) {
        @Override
        public String toString() {
            return "Tokens[redacted]";
        }
    }

    private final AccountDirectory accounts;
    private final CredentialsRepository credentials;
    private final SessionsRepository sessions;
    private final RefreshTokensRepository refreshTokens;
    private final EntityManager entities;
    private final PasswordEncoder passwords;
    private final AuthProperties properties;
    private final AccessTokens accessTokens;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash;

    AuthenticationService(AccountDirectory accounts, CredentialsRepository credentials, SessionsRepository sessions,
            RefreshTokensRepository refreshTokens, EntityManager entities, PasswordEncoder passwords,
            AuthProperties properties, AccessTokens accessTokens, Clock clock) {
        this.accounts = accounts;
        this.credentials = credentials;
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.entities = entities;
        this.passwords = passwords;
        this.properties = properties;
        this.accessTokens = accessTokens;
        this.clock = clock;
        dummyHash = passwords.encode(randomRefreshToken());
    }

    @Transactional
    public Account register(String email, String name, String password) {
        var now = now();
        var hash = passwords.encode(password);
        var account = accounts.createUser(email, name, now);
        entities.persist(new PasswordCredential(account.id(), hash, now));
        return account;
    }

    @Transactional
    public void initializeOwner(String email, String password) {
        var existing = accounts.findOwner();
        if (existing.isPresent()) {
            if (accounts.findByEmail(email).filter(account -> account.id().equals(existing.get().id())).isEmpty()) {
                throw new IllegalStateException("Owner initialization conflicts with the existing owner");
            }
            return;
        }
        var now = now();
        var hash = passwords.encode(password);
        var owner = accounts.createOwner(email, now);
        entities.persist(new PasswordCredential(owner.id(), hash, now));
    }

    @Transactional
    public Optional<Tokens> login(String email, String password) {
        var account = accounts.findByEmail(email);
        var credential = account.flatMap(found -> credentials.findById(found.id()));
        boolean matches = passwords.matches(password, credential.map(PasswordCredential::hash).orElse(dummyHash));
        if (!matches || credential.isEmpty()) {
            return Optional.empty();
        }
        var active = accounts.lockById(account.orElseThrow().id());
        if (active.filter(found -> found.status() == Status.ACTIVE).isEmpty()) {
            return Optional.empty();
        }
        var now = now();
        var expiresAt = now.truncatedTo(ChronoUnit.SECONDS).plus(properties.refreshTtl());
        var session = new AuthSession(active.orElseThrow().id(), now, expiresAt);
        entities.persist(session);
        return Optional.of(issue(session, null, now));
    }

    @Transactional
    public Optional<Tokens> refresh(String token) {
        var hash = hash(token);
        var reference = refreshTokens.findSessionReference(hash);
        if (reference.isEmpty()) {
            return Optional.empty();
        }
        var owner = reference.orElseThrow();
        var account = accounts.lockById(owner.getUserId());
        var session = sessions.lockById(owner.getSessionId()).orElse(null);
        var now = now();
        if (session == null || !session.activeAt(now) || !session.userId().equals(owner.getUserId())) {
            return Optional.empty();
        }
        if (account.filter(found -> found.status() == Status.ACTIVE).isEmpty()) {
            session.revoke(now);
            return Optional.empty();
        }
        var previous = refreshTokens.findByTokenHash(hash).orElse(null);
        if (previous == null || !previous.validAt(now)) {
            return Optional.empty();
        }
        if (previous.used()) {
            session.revoke(now);
            // The controller sends 401 after the transaction commits the revocation.
            return Optional.empty();
        }
        previous.consume(now);
        // Apply the update before the successor insert hits the partial unique index.
        refreshTokens.flush();
        return Optional.of(issue(session, previous.id(), now));
    }

    @Transactional
    public void logout(UUID accountId, UUID sessionId) {
        accounts.lockById(accountId);
        sessions.lockById(sessionId).filter(session -> session.userId().equals(accountId))
                .ifPresent(session -> session.revoke(now()));
    }

    private Tokens issue(AuthSession session, UUID previous, Instant now) {
        String token = randomRefreshToken();
        entities.persist(new RefreshToken(session.id(), hash(token), previous, now, session.expiresAt()));
        var jwt = accessTokens.issue(session, now);
        return new Tokens(jwt.getTokenValue(), token, "Bearer", jwt.getExpiresAt(), session.expiresAt());
    }

    private String randomRefreshToken() {
        var bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
