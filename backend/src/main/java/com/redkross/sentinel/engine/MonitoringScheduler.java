package com.redkross.sentinel.engine;

import com.redkross.sentinel.entity.ServiceEntity;
import com.redkross.sentinel.entity.ServiceStatus;
import com.redkross.sentinel.repository.ServiceRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class MonitoringScheduler {

    private final ServiceRepository serviceRepository;
    private final HealthProber healthProber;
    private final StatusClassifier statusClassifier;

    @Autowired(required = false)
    private RedissonClient redissonClient;

    @Value("${sentinel.scheduler.enabled:true}")
    private boolean schedulerEnabled;

    private final ExecutorService virtualThreadExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor();
    private final Map<UUID, Instant> lastCheckTimes = new ConcurrentHashMap<>();

    @PostConstruct
    public void start() {
        if (!schedulerEnabled) {
            log.info("Monitoring scheduler is disabled via configuration.");
            return;
        }

        log.info("Starting RedKross Sentinel Virtual-Threaded Monitoring Scheduler (1s ticker)...");
        ticker.scheduleAtFixedRate(this::scheduleDueChecks, 2, 1, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void shutdown() {
        log.info("Shutting down Monitoring Scheduler...");
        ticker.shutdownNow();
        virtualThreadExecutor.shutdown();
        try {
            if (!virtualThreadExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                virtualThreadExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            virtualThreadExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public void scheduleDueChecks() {
        try {
            List<ServiceEntity> activeServices = serviceRepository.findByActiveTrue();
            Instant now = Instant.now();

            for (ServiceEntity service : activeServices) {
                if (service.getStatus() == ServiceStatus.MAINTENANCE) {
                    continue;
                }

                Instant lastCheck = lastCheckTimes.get(service.getId());
                long intervalSeconds = service.getMonitoringIntervalSeconds() > 0 ? service.getMonitoringIntervalSeconds() : 10;

                if (lastCheck == null || lastCheck.plusSeconds(intervalSeconds).isBefore(now)) {
                    lastCheckTimes.put(service.getId(), now);
                    // Dispatch health probe on a lightweight Java 21 Virtual Thread
                    virtualThreadExecutor.submit(() -> executeGuardedProbe(service));
                }
            }
        } catch (Exception ex) {
            log.error("Error during monitoring scheduler tick: {}", ex.getMessage(), ex);
        }
    }

    public void executeGuardedProbe(ServiceEntity service) {
        String lockKey = "lock:monitor:" + service.getId();
        RLock lock = (redissonClient != null) ? redissonClient.getLock(lockKey) : null;
        boolean acquired = false;

        try {
            if (lock != null) {
                // Non-blocking tryLock: 0 wait time, lease time = monitoring interval * 900ms
                long leaseMs = Math.max(service.getMonitoringIntervalSeconds() * 900L, 2000L);
                acquired = lock.tryLock(0, leaseMs, TimeUnit.MILLISECONDS);
                if (!acquired) {
                    log.debug("DUPLICATE_PROBE_SUPPRESSED: Service '{}' is already being checked by another worker instance", service.getName());
                    return;
                }
            }

            // Execute probe and state transition
            ProbeResult result = healthProber.probe(service);
            statusClassifier.classifyAndTransition(service, result);

        } catch (Exception e) {
            log.error("Unhandled exception during health probe for '{}': {}", service.getName(), e.getMessage(), e);
        } finally {
            if (lock != null && acquired && lock.isHeldByCurrentThread()) {
                try {
                    lock.unlock();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
