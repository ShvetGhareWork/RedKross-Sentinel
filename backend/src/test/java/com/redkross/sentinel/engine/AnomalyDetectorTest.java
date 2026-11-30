package com.redkross.sentinel.engine;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AnomalyDetectorTest {

    private AnomalyDetector detector;
    private UUID serviceId;

    @BeforeEach
    void setUp() {
        detector = new AnomalyDetector();
        serviceId = UUID.randomUUID();
    }

    @Test
    @DisplayName("Should not flag anomalies during initial burn-in phase (<10 samples)")
    void testBurnInPhase() {
        for (int i = 0; i < 9; i++) {
            AnomalyDetector.AnomalyResult result = detector.evaluateLatency(serviceId, 50.0);
            assertFalse(result.anomalous());
            assertTrue(result.reason().contains("Burn-in phase"));
        }
    }

    @Test
    @DisplayName("Should not flag anomalies for normal stable latency")
    void testNormalLatencyDistribution() {
        // Feed 15 stable baseline samples (~50ms)
        for (int i = 0; i < 15; i++) {
            detector.evaluateLatency(serviceId, 48.0 + (i % 5));
        }

        AnomalyDetector.AnomalyResult result = detector.evaluateLatency(serviceId, 52.0);
        assertFalse(result.anomalous());
        assertEquals("Latency within normal distribution", result.reason());
    }

    @Test
    @DisplayName("Should suppress single isolated spike and only flag on persistent consecutive anomalies")
    void testConsecutiveAnomaliesFilter() {
        // Feed baseline (~50ms)
        for (int i = 0; i < 20; i++) {
            detector.evaluateLatency(serviceId, 50.0);
        }

        // Single isolated extreme spike (300ms)
        AnomalyDetector.AnomalyResult spike1 = detector.evaluateLatency(serviceId, 300.0);
        // Single spike is not actionable yet (false-positive suppression)
        assertFalse(spike1.anomalous());
        assertTrue(spike1.reason().contains("Transient latency spike"));

        // Second consecutive extreme spike (320ms)
        AnomalyDetector.AnomalyResult spike2 = detector.evaluateLatency(serviceId, 320.0);
        // Now it becomes an actionable anomaly!
        assertTrue(spike2.anomalous());
        assertTrue(spike2.reason().contains("Persistent latency anomaly"));
    }
}
