package com.transio.ai;

import com.transio.quota.QuotaService;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class TestQuota {
    static final UUID USER = UUID.randomUUID();

    static QuotaService stub() {
        var quota = mock(QuotaService.class);
        when(quota.startRequest(any(), any(), any())).thenAnswer(call ->
                new QuotaService.Ticket(call.getArgument(0), call.getArgument(1)));
        when(quota.startDispatch(any(), any(), any(), any())).thenAnswer(call -> {
            QuotaService.Ticket request = call.getArgument(0);
            return new QuotaService.Ticket(request.userId(), call.getArgument(1));
        });
        return quota;
    }
}
