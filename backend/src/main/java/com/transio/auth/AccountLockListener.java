package com.transio.auth;

import com.transio.user.AccountLocked;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
class AccountLockListener {
    private final SessionsRepository sessions;

    AccountLockListener(SessionsRepository sessions) {
        this.sessions = sessions;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeSessions(AccountLocked event) {
        sessions.revokeActiveByUser(event.userId(), event.occurredAt());
    }
}
