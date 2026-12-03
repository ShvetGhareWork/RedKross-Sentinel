package com.redkross.sentinel;

import com.redkross.sentinel.engine.*;
import com.redkross.sentinel.entity.*;
import com.redkross.sentinel.repository.HealthCheckRepository;
import com.redkross.sentinel.repository.IncidentRepository;
import com.redkross.sentinel.repository.RecoveryLogRepository;
import com.redkross.sentinel.repository.ServiceRepository;
import com.redkross.sentinel.security.SsrfProtectionValidator;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Reproducible Performance Assessment Suite (Section 12).
 * Benchmarks 10, 50, and 100 concurrent registered services against the real
 * MonitoringScheduler, HealthProber (WebClient), StatusClassifier, and SelfHealingEngine.
 */
@SpringBootTest
@ActiveProfiles("test")
class PerformanceBenchmarkTest {

    private static HttpServer mockCluster;
    private static String bindIp;
    private static int mockPort;

    @Autowired
    private ServiceRepository serviceRepository;
    @Autowired
    private HealthCheckRepository healthCheckRepository;
    @Autowired
    private IncidentRepository incidentRepository;
    @Autowired
    private RecoveryLogRepository recoveryLogRepository;
    @Autowired
    private HealthProber healthProber;
    @Autowired
    private StatusClassifier statusClassifier;
    @Autowired
    private SelfHealingEngine selfHealingEngine;
    @Autowired
    private SsrfProtectionValidator ssrfValidator;

    @MockBean
    private DockerRestartClient dockerRestartClient;

    @BeforeAll
    static void startMockCluster() throws Exception {
        // Bind to local non-loopback IPv4 or fallback to 127.0.0.1 if offline
        String candidate = InetAddress.getLocalHost().getHostAddress();
        bindIp = candidate;
        mockCluster = HttpServer.create(new InetSocketAddress(bindIp, 0), 0);
        mockPort = mockCluster.getAddress().getPort();
        mockCluster.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        mockCluster.createContext("/health", exchange -> {
            byte[] body = "{\"status\":\"UP\",\"cpu\":21.5,\"memory\":38.0}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        mockCluster.start();
    }

    @AfterAll
    static void stopMockCluster() {
        if (mockCluster != null) {
            mockCluster.stop(0);
        }
    }

    @Test
    @DisplayName("Benchmark 10, 50, and 100 services: execution time, latency, heap, throughput, failure rate, recovery time")
    void runScalingBenchmarks() throws Exception {
        // Whitelist the benchmark bindIp in SSRF validator for this test
        List<SsrfProtectionValidator.CidrRange> allowed = new ArrayList<>();
        allowed.add(new SsrfProtectionValidator.CidrRange(bindIp + "/32"));
        ReflectionTestUtils.setField(ssrfValidator, "allowedCidrs", allowed);

        int[] tiers = {10, 50, 100};
        System.out.println("\n=== REDKROSS SENTINEL PERFORMANCE BENCHMARK REPORT ===");
        System.out.printf("Environment: Java %s | Available CPUs: %d | Max JVM Heap: %d MB%n",
                System.getProperty("java.version"),
                Runtime.getRuntime().availableProcessors(),
                Runtime.getRuntime().maxMemory() / (1024 * 1024));

        for (int n : tiers) {
            recoveryLogRepository.deleteAll();
            incidentRepository.deleteAll();
            healthCheckRepository.deleteAll();
            serviceRepository.deleteAll();

            List<ServiceEntity> services = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                ServiceEntity svc = ServiceEntity.builder()
                        .id(UUID.randomUUID())
                        .name("bench-svc-" + n + "-" + i)
                        .healthEndpoint("http://" + bindIp + ":" + mockPort + "/health?i=" + i)
                        .monitoringIntervalSeconds(5)
                        .expectedResponseTimeMs(500)
                        .failureThreshold(3)
                        .status(ServiceStatus.HEALTHY)
                        .dependencies("[]")
                        .active(true)
                        .build();
                RecoveryPolicyEntity policy = RecoveryPolicyEntity.builder()
                        .service(svc)
                        .enabled(true)
                        .actionType(ActionType.RESTART_CONTAINER)
                        .targetContainerName("demo-healthy")
                        .maxAttemptsPerWindow(3)
                        .windowMinutes(15)
                        .cooldownSeconds(60)
                        .backoffStrategy(BackoffStrategy.EXPONENTIAL)
                        .build();
                svc.setRecoveryPolicy(policy);
                services.add(serviceRepository.save(svc));
            }

            long usedMemBefore = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);
            long cycleStartNs = System.nanoTime();

            List<Future<ProbeResult>> futures = new ArrayList<>(n);
            try (ExecutorService vPool = Executors.newVirtualThreadPerTaskExecutor()) {
                for (ServiceEntity svc : services) {
                    futures.add(vPool.submit(() -> {
                        ProbeResult res = healthProber.probe(svc);
                        statusClassifier.classifyAndTransition(svc, res);
                        return res;
                    }));
                }
                List<Double> latencies = new ArrayList<>(n);
                int failures = 0;
                for (Future<ProbeResult> f : futures) {
                    ProbeResult res = f.get(15, TimeUnit.SECONDS);
                    latencies.add(res.latencyMs());
                    if (!res.success()) failures++;
                }

                long cycleElapsedMs = (System.nanoTime() - cycleStartNs) / 1_000_000;
                long usedMemAfter = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);
                double avgLatency = latencies.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
                latencies.sort(Double::compareTo);
                double p95Latency = latencies.get((int) Math.ceil(0.95 * latencies.size()) - 1);
                double throughput = (n * 1000.0) / Math.max(cycleElapsedMs, 1);
                double failureRate = (failures * 100.0) / n;

                // Measure controlled recovery time on 1 service
                long recStartNs = System.nanoTime();
                RecoveryLogEntity recLog = selfHealingEngine.executeRecovery(services.getFirst().getId(), null, null);
                long recElapsedMs = (System.nanoTime() - recStartNs) / 1_000_000;

                System.out.printf(
                        "TIER=%3d | CycleTime=%4dms | AvgLat=%.2fms | P95Lat=%.2fms | Throughput=%.1f probes/s | FailRate=%.1f%% | HeapUsed=%dMB (delta %+dMB) | RecoveryTime=%dms (%s)%n",
                        n, cycleElapsedMs, avgLatency, p95Latency, throughput, failureRate,
                        usedMemAfter, (usedMemAfter - usedMemBefore), recElapsedMs, recLog.getStatus()
                );

                assertEquals(0, failures, "Expected 0 probe failures in benchmark tier " + n);
                assertEquals(RecoveryStatus.SUCCESS, recLog.getStatus());
            }
        }
        System.out.println("======================================================\n");
    }
}
