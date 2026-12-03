package com.redkross.sentinel;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.redkross.sentinel.dto.CreateServiceRequest;
import com.redkross.sentinel.dto.RecoveryPolicyDto;
import com.redkross.sentinel.engine.*;
import com.redkross.sentinel.entity.*;
import com.redkross.sentinel.repository.*;
import com.redkross.sentinel.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end integration test suite covering all 12 Mandatory Assessment Scenarios (Section 11).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MandatoryScenariosTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ServiceRepository serviceRepository;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private RecoveryLogRepository recoveryLogRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private StatusClassifier statusClassifier;

    @Autowired
    private SelfHealingEngine selfHealingEngine;

    @Autowired
    private FlapCircuitBreaker flapCircuitBreaker;

    @MockBean
    private HealthProber healthProber;

    @MockBean
    private DockerRestartClient dockerRestartClient;

    private String adminToken;
    private String viewerToken;

    @BeforeEach
    void setUp() {
        recoveryLogRepository.deleteAll();
        incidentRepository.deleteAll();
        serviceRepository.deleteAll();
        auditLogRepository.deleteAll();
        userRepository.deleteAll();

        UserEntity admin = userRepository.save(UserEntity.builder()
                .id(UUID.randomUUID())
                .username("admin")
                .passwordHash(passwordEncoder.encode("password123"))
                .role(UserRole.ADMIN)
                .active(true)
                .build());

        UserEntity viewer = userRepository.save(UserEntity.builder()
                .id(UUID.randomUUID())
                .username("viewer")
                .passwordHash(passwordEncoder.encode("password123"))
                .role(UserRole.VIEWER)
                .active(true)
                .build());

        adminToken = jwtService.generateToken(admin);
        viewerToken = jwtService.generateToken(viewer);
    }

    private ServiceEntity createTestService(String name, String containerName, int threshold, List<UUID> deps) {
        ServiceEntity svc = ServiceEntity.builder()
                .id(UUID.randomUUID())
                .name(name)
                .healthEndpoint("http://172.28.0.10:8081/health")
                .monitoringIntervalSeconds(10)
                .expectedResponseTimeMs(500)
                .failureThreshold(threshold)
                .consecutiveFailures(0)
                .status(ServiceStatus.HEALTHY)
                .dependencies(deps != null ? "[\"" + deps.getFirst() + "\"]" : "[]")
                .active(true)
                .build();

        RecoveryPolicyEntity policy = RecoveryPolicyEntity.builder()
                .service(svc)
                .enabled(true)
                .actionType(ActionType.RESTART_CONTAINER)
                .targetContainerName(containerName)
                .maxAttemptsPerWindow(3)
                .windowMinutes(15)
                .cooldownSeconds(60)
                .backoffStrategy(BackoffStrategy.EXPONENTIAL)
                .build();
        svc.setRecoveryPolicy(policy);
        return serviceRepository.save(svc);
    }

    @Test
    @DisplayName("Scenario 1: Healthy service -> Correct status (HEALTHY), zero incidents")
    void test01_HealthyService() {
        ServiceEntity svc = createTestService("demo-healthy-svc", "demo-healthy", 3, null);
        ProbeResult ok = new ProbeResult(svc.getId(), Instant.now(), true, 200, 22.5, 15.0, 30.0, null, false);

        ServiceEntity updated = statusClassifier.classifyAndTransition(svc, ok);

        assertEquals(ServiceStatus.HEALTHY, updated.getStatus());
        assertEquals(0, updated.getConsecutiveFailures());
        assertEquals(0, incidentRepository.count());
    }

    @Test
    @DisplayName("Scenario 2: Temporary failure -> Retry without unnecessary restart")
    void test02_TemporaryFailureNoRestart() {
        ServiceEntity svc = createTestService("demo-flaky-svc", "demo-flaky", 3, null);
        ProbeResult failOnce = new ProbeResult(svc.getId(), Instant.now(), false, 500, 40.0, null, null, "HTTP 500", false);

        ServiceEntity degraded = statusClassifier.classifyAndTransition(svc, failOnce);

        assertEquals(ServiceStatus.DEGRADED, degraded.getStatus());
        assertEquals(1, degraded.getConsecutiveFailures());
        assertEquals(0, incidentRepository.count());
        verifyNoInteractions(dockerRestartClient);
    }

    @Test
    @DisplayName("Scenario 3: Persistent failure -> Incident generated")
    void test03_PersistentFailureCreatesIncident() {
        ServiceEntity svc = createTestService("demo-flaky-outage", "demo-flaky", 3, null);
        svc.getRecoveryPolicy().setEnabled(false);
        svc = serviceRepository.save(svc);
        ProbeResult fail = new ProbeResult(svc.getId(), Instant.now(), false, 500, 40.0, null, null, "HTTP 500", false);

        svc = statusClassifier.classifyAndTransition(svc, fail);
        svc = statusClassifier.classifyAndTransition(svc, fail);
        svc = statusClassifier.classifyAndTransition(svc, fail);

        assertEquals(ServiceStatus.UNAVAILABLE, svc.getStatus());
        assertEquals(3, svc.getConsecutiveFailures());
        assertEquals(1, incidentRepository.countByStatusNot(IncidentStatus.RESOLVED));
    }

    @Test
    @DisplayName("Scenario 4 & 5: Failed demo container -> Controlled recovery initiated & status updated")
    void test04_05_FailedContainerAndSuccessfulRecovery() throws Exception {
        ServiceEntity svc = createTestService("demo-crash-svc", "demo-crash", 2, null);
        when(healthProber.probe(any())).thenReturn(
                new ProbeResult(svc.getId(), Instant.now(), true, 200, 18.0, 20.0, 35.0, null, false)
        );

        ProbeResult timeout = new ProbeResult(svc.getId(), Instant.now(), false, null, 3000.0, null, null, "Timeout", true);
        svc = statusClassifier.classifyAndTransition(svc, timeout);
        svc = statusClassifier.classifyAndTransition(svc, timeout);
        assertEquals(ServiceStatus.UNAVAILABLE, svc.getStatus());

        // StatusClassifier publishes ServiceUnavailableEvent, triggering SelfHealingEngine asynchronously
        long deadline = System.currentTimeMillis() + 5000;
        ServiceEntity reloaded = svc;
        while (System.currentTimeMillis() < deadline) {
            reloaded = serviceRepository.findById(svc.getId()).orElseThrow();
            if (reloaded.getStatus() == ServiceStatus.HEALTHY
                    && incidentRepository.countByStatusNot(IncidentStatus.RESOLVED) == 0) {
                break;
            }
            Thread.sleep(25);
        }

        assertEquals(ServiceStatus.HEALTHY, reloaded.getStatus());
        verify(dockerRestartClient, times(1)).restartContainer("demo-crash");
        assertEquals(0, incidentRepository.countByStatusNot(IncidentStatus.RESOLVED));
        assertTrue(recoveryLogRepository.findAll().stream()
                .anyMatch(l -> l.getStatus() == RecoveryStatus.SUCCESS));
    }

    @Test
    @DisplayName("Scenario 6: Repeated recovery failure -> Attempts restricted & service ESCALATED")
    void test06_RepeatedRecoveryFailureEscalates() {
        ServiceEntity svc = createTestService("demo-crash-loop", "demo-crash", 1, null);
        when(healthProber.probe(any())).thenReturn(
                new ProbeResult(svc.getId(), Instant.now(), false, 500, 10.0, null, null, "Still crashing", false)
        );

        for (int i = 0; i < 3; i++) {
            assertEquals(RecoveryStatus.FAILED, selfHealingEngine.executeRecovery(svc.getId(), null, null).getStatus());
        }

        RecoveryLogEntity fourth = selfHealingEngine.executeRecovery(svc.getId(), null, null);
        assertEquals(RecoveryStatus.FAILED, fourth.getStatus());
        assertTrue(fourth.getFailureReason().contains("Circuit breaker open"));
        assertEquals(ServiceStatus.ESCALATED, serviceRepository.findById(svc.getId()).orElseThrow().getStatus());
        verify(dockerRestartClient, times(3)).restartContainer("demo-crash");
    }

    @Test
    @DisplayName("Scenario 7: Concurrent recovery requests -> Duplicate recovery prevented")
    void test07_ConcurrentRecoveryRequestsSuppressed() throws Exception {
        ServiceEntity svc = createTestService("demo-concurrent", "demo-crash", 1, null);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        doAnswer(inv -> {
            started.countDown();
            release.await(3, TimeUnit.SECONDS);
            return null;
        }).when(dockerRestartClient).restartContainer("demo-crash");

        when(healthProber.probe(any())).thenReturn(
                new ProbeResult(svc.getId(), Instant.now(), true, 200, 15.0, null, null, null, false)
        );

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<RecoveryLogEntity> f1 = pool.submit(() -> selfHealingEngine.executeRecovery(svc.getId(), null, null));
            assertTrue(started.await(2, TimeUnit.SECONDS));

            Future<RecoveryLogEntity> f2 = pool.submit(() -> selfHealingEngine.executeRecovery(svc.getId(), null, null));
            RecoveryLogEntity second = f2.get(2, TimeUnit.SECONDS);

            release.countDown();
            RecoveryLogEntity first = f1.get(3, TimeUnit.SECONDS);

            List<RecoveryStatus> statuses = List.of(first.getStatus(), second.getStatus());
            assertTrue(statuses.contains(RecoveryStatus.SUCCESS));
            assertTrue(statuses.contains(RecoveryStatus.SUPPRESSED));
            verify(dockerRestartClient, times(1)).restartContainer("demo-crash");
        }
    }

    @Test
    @DisplayName("Scenario 8: Unauthorised recovery -> VIEWER receives 403 Forbidden")
    void test08_UnauthorisedRecoveryDenied() throws Exception {
        ServiceEntity svc = createTestService("demo-rbac", "demo-crash", 1, null);

        mockMvc.perform(post("/api/v1/services/" + svc.getId() + "/recover")
                        .header("Authorization", "Bearer " + viewerToken))
                .andExpect(status().isForbidden());

        verifyNoInteractions(dockerRestartClient);
    }

    @Test
    @DisplayName("Scenario 9: Dependency failure -> Appropriate incident/abort recorded without cascade")
    void test09_DependencyFailureAbortsCascade() {
        ServiceEntity parentDb = createTestService("core-db", "demo-healthy", 1, null);
        parentDb.setStatus(ServiceStatus.UNAVAILABLE);
        serviceRepository.save(parentDb);

        ServiceEntity childApi = createTestService("child-api", "demo-flaky", 1, List.of(parentDb.getId()));
        childApi.setStatus(ServiceStatus.UNAVAILABLE);
        serviceRepository.save(childApi);

        RecoveryLogEntity result = selfHealingEngine.executeRecovery(childApi.getId(), null, null);

        assertEquals(RecoveryStatus.DEPENDENCY_ABORT, result.getStatus());
        verifyNoInteractions(dockerRestartClient);
    }

    @Test
    @DisplayName("Scenario 10: Platform state persistence -> Historical records preserved in DB")
    void test10_HistoricalRecordsPreserved() throws Exception {
        ServiceEntity svc = createTestService("persistent-svc", "demo-healthy", 2, null);
        svc.getRecoveryPolicy().setEnabled(false);
        svc = serviceRepository.save(svc);
        ProbeResult fail = new ProbeResult(svc.getId(), Instant.now(), false, 503, 50.0, null, null, "Down", false);
        svc = statusClassifier.classifyAndTransition(svc, fail);
        statusClassifier.classifyAndTransition(svc, fail);

        // Query via REST API as ADMIN to verify persisted service & incident records
        mockMvc.perform(get("/api/v1/services/" + svc.getId())
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/incidents")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        assertEquals(1, serviceRepository.count());
        assertEquals(1, incidentRepository.count());
    }

    @Test
    @DisplayName("Scenario 11: Invalid monitoring destination (SSRF) -> Request rejected with 422")
    void test11_InvalidMonitoringDestinationRejected() throws Exception {
        CreateServiceRequest malicious = CreateServiceRequest.builder()
                .name("SSRF Probe")
                .healthEndpoint("http://169.254.169.254/latest/meta-data/")
                .recoveryPolicy(RecoveryPolicyDto.builder().enabled(false).build())
                .build();

        mockMvc.perform(post("/api/v1/services")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(malicious)))
                .andExpect(status().isUnprocessableEntity());

        assertEquals(0, serviceRepository.count());
    }

    @Test
    @DisplayName("Scenario 12: Worker interruption -> Lock release allows surviving worker to resume safely")
    void test12_WorkerInterruptionResumesSafely() throws Exception {
        ServiceEntity svc = createTestService("worker-failover-svc", "demo-healthy", 3, null);
        RedissonClient mockRedisson = mock(RedissonClient.class);
        RLock mockLock = mock(RLock.class);

        MonitoringScheduler scheduler = new MonitoringScheduler(serviceRepository, healthProber, statusClassifier);
        ReflectionTestUtils.setField(scheduler, "redissonClient", mockRedisson);

        when(mockRedisson.getLock("lock:monitor:" + svc.getId())).thenReturn(mockLock);
        // Simulate first worker holding lock (interrupted), then lease expires and second worker acquires it
        when(mockLock.tryLock(anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(false, true);
        when(mockLock.isHeldByCurrentThread()).thenReturn(true);
        when(healthProber.probe(svc)).thenReturn(
                new ProbeResult(svc.getId(), Instant.now(), true, 200, 14.0, null, null, null, false)
        );

        // Interrupted worker cycle suppressed
        scheduler.executeGuardedProbe(svc);
        verify(healthProber, never()).probe(svc);

        // Surviving worker resumes after lease expiry
        scheduler.executeGuardedProbe(svc);
        verify(healthProber, times(1)).probe(svc);
        verify(mockLock, times(1)).unlock();
    }
}
