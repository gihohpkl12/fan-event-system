package com.fanevent.admission.service;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.fanevent.redis.RedisStore.Result.*;

class AdmissionServiceTest {
    @Test void timeoutTripsCircuitWithoutRetry() {
        var guard = new AdmissionService(100, 1, 1, 10000, true);
        assertEquals(UNKNOWN, guard.execute(() -> UNKNOWN));
        assertThrows(AdmissionService.CircuitOpen.class, () -> guard.execute(() -> fail("unexpected write")));
    }

    @Test void excessRequestsAreNotExecuted() {
        var guard = new AdmissionService(1, 1, 3, 100, true);
        guard.admit();
        assertThrows(AdmissionService.RateLimitExceeded.class, guard::admit);
        guard.execute(() -> {
            assertThrows(AdmissionService.BulkheadFull.class, () -> guard.execute(() -> fail("unexpected write")));
            return EXISTING_WINNER;
        });
        assertEquals(SOLD_OUT, guard.execute(() -> SOLD_OUT));
    }

    @Test void disabledBypassesAllThreeLimits() {
        var guard = new AdmissionService(1, 1, 1, 10000, false);
        guard.admit();
        guard.admit();
        assertEquals(UNKNOWN, guard.execute(() -> UNKNOWN));
        assertEquals(SOLD_OUT, guard.execute(() -> guard.execute(() -> SOLD_OUT)));
    }
}
