package com.redkross.sentinel.engine;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FlapCircuitBreakerTest {

    private FlapCircuitBreaker circuitBreaker;
    private UUID serviceId;

    @BeforeEach
    void setUp() {
        circuitBreaker = new FlapCircuitBreaker();
        serviceId = UUID.randomUUID();
    }

    @Test
    @DisplayName("Should allow recovery attempts up to maxAttempts and trip circuit breaker afterward")
    void testCircuitBreakerTripsAtLimit() {
        int maxAttempts = 3;
        int windowMinutes = 15;

        assertTrue(circuitBreaker.tryAcquireAttempt(serviceId, maxAttempts, windowMinutes));
        assertTrue(circuitBreaker.tryAcquireAttempt(serviceId, maxAttempts, windowMinutes));
        assertTrue(circuitBreaker.tryAcquireAttempt(serviceId, maxAttempts, windowMinutes));

        // 4th attempt within window must be blocked
        assertFalse(circuitBreaker.tryAcquireAttempt(serviceId, maxAttempts, windowMinutes));
        assertEquals(3, circuitBreaker.getRecentAttemptCount(serviceId, windowMinutes));
    }

    @Test
    @DisplayName("Should allow recovery again after circuit breaker is manually reset")
    void testCircuitBreakerReset() {
        assertTrue(circuitBreaker.tryAcquireAttempt(serviceId, 1, 15));
        assertFalse(circuitBreaker.tryAcquireAttempt(serviceId, 1, 15));

        circuitBreaker.reset(serviceId);

        assertEquals(0, circuitBreaker.getRecentAttemptCount(serviceId, 15));
        assertTrue(circuitBreaker.tryAcquireAttempt(serviceId, 1, 15));
    }
}
