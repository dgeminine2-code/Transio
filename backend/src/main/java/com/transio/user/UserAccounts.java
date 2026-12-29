package com.transio.user;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface UserAccounts extends JpaRepository<UserAccount, UUID> {
    interface AccountLookup {
        UUID getId();
        String getEmail();
        String getFullName();
        AccountDirectory.Role getRole();
        AccountDirectory.Status getStatus();
    }

    @Modifying
    @Query(value = """
            insert into usr.accounts (id, email, email_key, full_name, role, status, created_at, updated_at)
            values (:id, :email, :emailKey, :fullName, :role, 'ACTIVE', :now, :now)
            on conflict do nothing
            """, nativeQuery = true)
    int insert(UUID id, String email, String emailKey, String fullName, String role, Instant now);

    Optional<AccountLookup> findByEmailKey(String emailKey);

    Optional<UserAccount> findByRole(AccountDirectory.Role role);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from UserAccount a where a.id = :id")
    Optional<UserAccount> lockById(UUID id);
}
