package com.transio.quota;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
class QuotaRecovery {
    private final QuotaService quota;

    QuotaRecovery(QuotaService quota) {
        this.quota = quota;
    }

    @Scheduled(fixedDelayString = "${transio.quota.recovery-interval:PT1M}")
    void recover() {
        quota.recoverExpired();
    }
}
