package com.transio.quota;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QuotaPolicyTest {
    @Test
    void requiresExplicitAuthorizationBeforeAnyPaidHold() {
        var store = mock(QuotaStore.class);
        var config = new QuotaProperties(Map.of(), Map.of(), QuotaProperties.Period.DAY,
                QuotaProperties.Period.MONTH, BigDecimal.TEN, 80, false, Duration.ofMinutes(30), List.of());
        var service = new QuotaService(store, config, mock(TransactionTemplate.class));
        var request = new QuotaService.Ticket(UUID.randomUUID(), UUID.randomUUID());
        when(store.lock(request)).thenReturn(Optional.of(new QuotaStore.Reservation(request, request.operationId(),
                "REQUEST", "IN_FLIGHT", null, false, Instant.now().plusSeconds(30))));
        var error = assertThrows(QuotaException.class, () -> service.startDispatch(request, UUID.randomUUID(),
                new QuotaService.Provider("fixture", "model", "OCR", true),
                new QuotaService.Demand(0, 1, 0, 1L, 1L)));
        assertEquals(QuotaException.Code.PAID_DISABLED, error.code());
        verify(store).lock(request);
        verifyNoMoreInteractions(store);
    }

    @Test
    void monthlyAndDailyPeriodsHaveUtcBoundaries() {
        var instant = Instant.parse("2028-02-29T23:59:59Z");
        assertEquals(new QuotaService.Bounds(Instant.parse("2028-02-01T00:00:00Z"),
                Instant.parse("2028-03-01T00:00:00Z")), QuotaService.bounds(instant, QuotaProperties.Period.MONTH));
        assertEquals(new QuotaService.Bounds(Instant.parse("2028-02-29T00:00:00Z"),
                Instant.parse("2028-03-01T00:00:00Z")), QuotaService.bounds(instant, QuotaProperties.Period.DAY));
    }
}
