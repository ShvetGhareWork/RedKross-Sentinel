package com.redkross.sentinel.engine;

import com.redkross.sentinel.entity.ServiceEntity;
import com.redkross.sentinel.entity.ServiceStatus;
import com.redkross.sentinel.repository.ServiceRepository;
import com.redkross.sentinel.service.EventPublisherService;
import com.redkross.sentinel.service.IncidentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StatusClassifierTest {

    @Mock
    private ServiceRepository serviceRepository;

    @Mock
    private IncidentService incidentService;

    @Mock
    private AnomalyDetector anomalyDetector;

    @Mock
    private EventPublisherService eventPublisher;

    @Mock
    private org.springframework.context.ApplicationEventPublisher applicationEventPublisher;

    private StatusClassifier classifier;
    private ServiceEntity testService;

    @BeforeEach
    void setUp() {
        classifier = new StatusClassifier(serviceRepository, incidentService, anomalyDetector, eventPublisher, applicationEventPublisher);
        testService = ServiceEntity.builder()
                .id(UUID.randomUUID())
                .name("Order Service")
                .healthEndpoint("http://172.28.0.5:8080/health")
                .expectedResponseTimeMs(200)
                .failureThreshold(3)
                .consecutiveFailures(0)
                .status(ServiceStatus.HEALTHY)
                .active(true)
                .build();

        when(serviceRepository.save(any(ServiceEntity.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("Should treat single failure as transient: marks DEGRADED, does NOT trigger incident")
    void testTransientFailureNoIncident() {
        ProbeResult failedProbe = new ProbeResult(
                testService.getId(), Instant.now(), false, 500, 45.0, null, null, "Internal Server Error", false
        );

        ServiceEntity result = classifier.classifyAndTransition(testService, failedProbe);

        assertEquals(1, result.getConsecutiveFailures());
        assertEquals(ServiceStatus.DEGRADED, result.getStatus());
        // Verify incident was NOT triggered
        verify(incidentService, never()).triggerIncidentForFailure(any(), any());
    }

    @Test
    @DisplayName("Should treat persistent failure as outage: marks UNAVAILABLE and triggers incident")
    void testPersistentFailureTriggersIncident() {
        testService.setConsecutiveFailures(2); // One check away from failureThreshold = 3

        ProbeResult failedProbe = new ProbeResult(
                testService.getId(), Instant.now(), false, 503, 50.0, null, null, "Service Unavailable", false
        );

        ServiceEntity result = classifier.classifyAndTransition(testService, failedProbe);

        assertEquals(3, result.getConsecutiveFailures());
        assertEquals(ServiceStatus.UNAVAILABLE, result.getStatus());
        // Verify incident WAS triggered
        verify(incidentService).triggerIncidentForFailure(eq(testService), eq(failedProbe));
    }

    @Test
    @DisplayName("Should mark DEGRADED when 200 OK but latency breaches expected SLA")
    void testLatencySlaBreachMarksDegraded() {
        ProbeResult slowProbe = new ProbeResult(
                testService.getId(), Instant.now(), true, 200, 350.0, null, null, null, false
        );

        ServiceEntity result = classifier.classifyAndTransition(testService, slowProbe);

        assertEquals(0, result.getConsecutiveFailures());
        assertEquals(ServiceStatus.DEGRADED, result.getStatus());
    }

    @Test
    @DisplayName("Should mark DEGRADED when within SLA but statistical anomaly is detected")
    void testStatisticalAnomalyMarksDegraded() {
        // Latency is 150ms (within SLA 200ms), but anomaly detector flags it as anomalous
        when(anomalyDetector.evaluateLatency(eq(testService.getId()), eq(150.0)))
                .thenReturn(new AnomalyDetector.AnomalyResult(true, 150.0, 40.0, 10.0, 11.0, "Z-Score > 2.5"));

        ProbeResult probe = new ProbeResult(
                testService.getId(), Instant.now(), true, 200, 150.0, null, null, null, false
        );

        ServiceEntity result = classifier.classifyAndTransition(testService, probe);

        assertEquals(0, result.getConsecutiveFailures());
        assertEquals(ServiceStatus.DEGRADED, result.getStatus());
    }

    @Test
    @DisplayName("Should auto-resolve incident and mark HEALTHY when recovered from outage")
    void testRecoveryAutoResolvesIncident() {
        testService.setStatus(ServiceStatus.UNAVAILABLE);
        testService.setConsecutiveFailures(4);

        when(anomalyDetector.evaluateLatency(any(), anyDouble()))
                .thenReturn(new AnomalyDetector.AnomalyResult(false, 50.0, 50.0, 5.0, 0.0, "normal"));

        ProbeResult healthyProbe = new ProbeResult(
                testService.getId(), Instant.now(), true, 200, 50.0, null, null, null, false
        );

        ServiceEntity result = classifier.classifyAndTransition(testService, healthyProbe);

        assertEquals(0, result.getConsecutiveFailures());
        assertEquals(ServiceStatus.HEALTHY, result.getStatus());
        verify(incidentService).resolveIncidentOnRecovery(testService);
    }

    @Test
    @DisplayName("Should skip state transitions when service is in MAINTENANCE mode")
    void testMaintenanceModeSkipsTransitions() {
        testService.setStatus(ServiceStatus.MAINTENANCE);

        ProbeResult failedProbe = new ProbeResult(
                testService.getId(), Instant.now(), false, 500, 10.0, null, null, "Down", false
        );

        ServiceEntity result = classifier.classifyAndTransition(testService, failedProbe);

        assertEquals(ServiceStatus.MAINTENANCE, result.getStatus());
        assertEquals(0, result.getConsecutiveFailures());
        verifyNoInteractions(incidentService);
        verifyNoInteractions(serviceRepository);
    }
}
