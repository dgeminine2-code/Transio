package com.transio.user;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(schema = "usr", name = "accounts")
class UserAccount {
    @Id private UUID id;
    private String email;
    private String emailKey;
    private String fullName;
    @Enumerated(EnumType.STRING) private AccountDirectory.Role role;
    @Enumerated(EnumType.STRING) private AccountDirectory.Status status;
    @Version private Long version;
    private Instant createdAt;
    private Instant updatedAt;

    protected UserAccount() {}

    boolean active() {
        return status == AccountDirectory.Status.ACTIVE;
    }

    void rename(String name, Instant now) {
        if (!fullName.equals(name)) {
            fullName = name;
            updatedAt = now;
        }
    }

    boolean changeStatus(AccountDirectory.Status newStatus, Instant now) {
        if (status == newStatus) {
            return false;
        }
        status = newStatus;
        updatedAt = now;
        return true;
    }

    AccountDirectory.Account snapshot() {
        return new AccountDirectory.Account(id, email, fullName, role, status);
    }
}
