package com.transio.user;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserManagement {
    public static class OwnerStatusProtected extends RuntimeException {}

    private final UserAccounts accounts;
    private final UserSettingsRepository settings;
    private final EntityManager entities;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;

    UserManagement(UserAccounts accounts, UserSettingsRepository settings, EntityManager entities, ObjectMapper json,
            ApplicationEventPublisher events) {
        this.accounts = accounts;
        this.settings = settings;
        this.entities = entities;
        this.json = json;
        this.events = events;
    }

    @Transactional(readOnly = true)
    Optional<AccountDirectory.Account> profile(UUID id) {
        return accounts.findById(id).filter(UserAccount::active).map(UserAccount::snapshot);
    }

    @Transactional
    Optional<AccountDirectory.Account> rename(UUID id, String name) {
        return accounts.lockById(id).filter(UserAccount::active).map(account -> {
            account.rename(name, Instant.now());
            return account.snapshot();
        });
    }

    /** Returns effective preferences for an active account. Missing settings use defaults. */
    @Transactional(readOnly = true)
    public Optional<UserPreferences> findPreferences(UUID id) {
        return accounts.findById(id).filter(UserAccount::active).map(account -> settings.findById(id)
                .map(row -> json.convertValue(row.values(), UserPreferences.class))
                .orElseGet(UserPreferences::defaults));
    }

    @Transactional
    Optional<UserPreferences> replacePreferences(UUID id, UserPreferences preferences) {
        // Lock the owner even when its optional settings row does not exist yet.
        return accounts.lockById(id).filter(UserAccount::active).map(account -> {
            var now = Instant.now();
            var row = settings.findById(id).orElseGet(() -> {
                var created = new UserSettings(id, now);
                entities.persist(created);
                return created;
            });
            var values = json.convertValue(preferences, new TypeReference<Map<String, Object>>() {});
            row.replace(values, now);
            return preferences;
        });
    }

    /** Lifecycle command for the owner-authorized administration boundary. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public Optional<AccountDirectory.Status> changeStatus(UUID id, AccountDirectory.Status status) {
        return accounts.lockById(id).map(account -> {
            if (account.snapshot().role() == AccountDirectory.Role.OWNER) {
                throw new OwnerStatusProtected();
            }
            var now = Instant.now();
            if (account.changeStatus(status, now) && status == AccountDirectory.Status.LOCKED) {
                events.publishEvent(new AccountLocked(id, now));
            }
            return status;
        });
    }
}
