package com.redkross.sentinel.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.redkross.sentinel.entity.*;
import com.redkross.sentinel.repository.IncidentRepository;
import com.redkross.sentinel.repository.RecoveryLogRepository;
import com.redkross.sentinel.repository.ServiceRepository;
import com.redkross.sentinel.service.AuditService;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SelfHealingEngineTest {

    @Mock
    private ServiceRepository serviceRepository;
    @Mock
    private IncidentRepository incidentRepository;
    @Mock
    private RecoveryLogRepository recoveryLogRepository;
    @Mock
    private DockerRestartClient dockerRestartClient;
    @Mock
    private HealthProber healthProber;
    @Mock
    private IncidentService incidentService;
    @Mock
    private AuditService auditService;
    @Mock
    private EventPublisherService eventPublisher;

    private FlapCircuitBreaker flapCircuitBreaker;
    private SelfHealingEngine engine;
    private ServiceEntity crashService;

    @BeforeEach
    void setUp() {
        flapCircuitBreaker = new FlapCircuitBreaker();
        engine = new SelfHealingEngine(
                serviceRepository, incidentRepository, recoveryLogRepository,
                dockerRestartClient, flapCircuitBreaker, healthProber,
                incidentService, auditService, eventPublisher, new ObjectMapper()
        );
        // Fast delays for unit testing
        ReflectionTestUtils.setField(engine, "verificationDelayMs", 10L);
        ReflectionTestUtils.setField(engine, "baseBackoffMs", 5L);
        ReflectionTestUtils.setField(engine, "maxBackoffMs", 20L);

        UUID svcId = UUID.randomUUID();
        RecoveryPolicyEntity policy = RecoveryPolicyEntity.builder()
                .serviceId(svcId)
                .enabled(true)
                .actionType(ActionType.RESTART_CONTAINER)
                .targetContainerName("demo-crash")
                .maxAttemptsPerWindow(3)
                .windowMinutes(15)
                .cooldownSeconds(60)
                .backoffStrategy(BackoffStrategy.EXPONENTIAL)
                .build();

        crashService = ServiceEntity.builder()
                .id(svcId)
                .name("Demo Crash Service")
                .healthEndpoint("http://172.28.0.5:8083/health")
                .status(ServiceStatus.UNAVAILABLE)
                .consecutiveFailures(3)
                .failureThreshold(3)
                .dependencies("[]")
                .recoveryPolicy(policy)
                .build();
        policy.setService(crashService);

        when(serviceRepository.findById(svcId)).thenReturn(Optional.of(crashService));
        when(serviceRepository.save(any(ServiceEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(recoveryLogRepository.save(any(RecoveryLogEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(incidentRepository.findFirstByServiceAndStatusNotOrderByDetectionTimeDesc(any(), any()))
                .thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("Should restart container, verify health, and resolve incident on successful recovery")
    void testSuccessfulAutoRecovery() {
        when(healthProber.probe(crashService)).thenReturn(
                new ProbeResult(crashService.getId(), Instant.now(), true, 200, 15.0, 20.0, 30.0, null, false)
        );

        RecoveryLogEntity result = engine.executeRecovery(crashService.getId(), null, null);

        assertEquals(RecoveryStatus.SUCCESS, result.getStatus());
        assertEquals(ServiceStatus.HEALTHY, crashService.getStatus());
        assertEquals(0, crashService.getConsecutiveFailures());
        verify(dockerRestartClient, times(1)).restartContainer("demo-crash");
        verify(incidentService, times(1)).resolveIncidentOnRecovery(crashService);
    }

    @Test
    @DisplayName("Should escalate service when repeated recovery failures exhaust circuit breaker")
    void testRepeatedRecoveryExhaustionEscalates() {
        when(healthProber.probe(crashService)).thenReturn(
                new ProbeResult(crashService.getId(), Instant.now(), false, 500, 10.0, null, null, "Still down", false)
        );

        // 3 allowed attempts fail
        assertEquals(RecoveryStatus.FAILED, engine.executeRecovery(crashService.getId(), null, null).getStatus());
        assertEquals(RecoveryStatus.FAILED, engine.executeRecovery(crashService.getId(), null, null).getStatus());
        assertEquals(RecoveryStatus.FAILED, engine.executeRecovery(crashService.getId(), null, null).getStatus());

        // 4th attempt trips circuit breaker -> ESCALATED
        RecoveryLogEntity fourth = engine.executeRecovery(crashService.getId(), null, null);
        assertEquals(RecoveryStatus.FAILED, fourth.getStatus());
        assertTrue(fourth.getFailureReason().contains("Circuit breaker open"));
        assertEquals(ServiceStatus.ESCALATED, crashService.getStatus());
        verify(dockerRestartClient, times(3)).restartContainer("demo-crash");
    }

    @Test
    @DisplayName("Should abort recovery when upstream dependency is UNAVAILABLE")
    void testDependencyFailureAbortsCascade() {
        UUID parentId = UUID.randomUUID();
        ServiceEntity parentDb = ServiceEntity.builder()
                .id(parentId)
                .name("Core Database")
                .status(ServiceStatus.UNAVAILABLE)
                .build();

        crashService.setDependencies("[\"" + parentId + "\"]");
        when(serviceRepository.findById(parentId)).thenReturn(Optional.of(parentDb));

        RecoveryLogEntity result = engine.executeRecovery(crashService.getId(), null, null);

        assertEquals(RecoveryStatus.DEPENDENCY_ABORT, result.getStatus());
        assertTrue(result.getFailureReason().contains("Core Database"));
        verifyNoInteractions(dockerRestartClient);
    }

    @Test
    @DisplayName("Should suppress duplicate concurrent recovery requests via mutual exclusion lock")
    void testConcurrentRecoverySuppressed() throws Exception {
        CountDownLatch restartStarted = new CountDownLatch(1);
        CountDownLatch allowRestartFinish = new CountDownLatch(1);

        doAnswer(inv -> {
            restartStarted.countDown();
            allowRestartFinish.await(3, TimeUnit.SECONDS);
            return null;
        }).when(dockerRestartClient).restartContainer("demo-crash");

        when(healthProber.probe(crashService)).thenReturn(
                new ProbeResult(crashService.getId(), Instant.now(), true, 200, 12.0, null, null, null, false)
        );

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<RecoveryLogEntity> f1 = pool.submit(() -> engine.executeRecovery(crashService.getId(), null, null));
            assertTrue(restartStarted.await(2, TimeUnit.SECONDS));

            // Second concurrent request while first is still restarting
            Future<RecoveryLogEntity> f2 = pool.submit(() -> engine.executeRecovery(crashService.getId(), null, null));
            RecoveryLogEntity secondResult = f2.get(2, TimeUnit.SECONDS);

            allowRestartFinish.countDown();
            RecoveryLogEntity firstResult = f1.get(3, TimeUnit.SECONDS);

            List<RecoveryStatus> statuses = List.of(firstResult.getStatus(), secondResult.getStatus());
            assertTrue(statuses.contains(RecoveryStatus.SUCCESS));
            assertTrue(statuses.contains(RecoveryStatus.SUPPRESSED));
            verify(dockerRestartClient, times(1)).restartContainer("demo-crash");
        }
    }
}
