package com.transio.user;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Service
public class AccountDirectory {
    public enum Role { USER, OWNER }
    public enum Status { ACTIVE, LOCKED }

    public record Account(UUID id, String email, String fullName, Role role, Status status) {
        public String authorityRole() {
            return role == Role.OWNER ? "ADMIN" : "USER";
        }
    }

    public static class AccountConflict extends RuntimeException {}

    private final UserAccounts accounts;
    private final EntityManager entities;

    AccountDirectory(UserAccounts accounts, EntityManager entities) {
        this.accounts = accounts;
        this.entities = entities;
    }

    @Transactional
    public Account createUser(String email, String name, Instant now) {
        return create(email, name, Role.USER, now);
    }

    @Transactional
    public Account createOwner(String email, Instant now) {
        return create(email, "Transio Owner", Role.OWNER, now);
    }

    private Account create(String email, String name, Role role, Instant now) {
        var id = UUID.randomUUID();
        if (accounts.insert(id, email.strip(), emailKey(email), name.strip(), role.name(), now) == 0) {
            throw new AccountConflict();
        }
        entities.persist(new UserSettings(id, now));
        return new Account(id, email.strip(), name.strip(), role, Status.ACTIVE);
    }

    public Optional<Account> findByEmail(String email) {
        return accounts.findByEmailKey(emailKey(email))
                .map(row -> new Account(row.getId(), row.getEmail(), row.getFullName(), row.getRole(), row.getStatus()));
    }

    public Optional<Account> findById(UUID id) {
        return accounts.findById(id).map(UserAccount::snapshot);
    }

    public Optional<Account> findOwner() {
        return accounts.findByRole(Role.OWNER).map(UserAccount::snapshot);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Account> lockById(UUID id) {
        return accounts.lockById(id).map(UserAccount::snapshot);
    }

    private static String emailKey(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }
}
