package com.redkross.sentinel.engine;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.redkross.sentinel.dto.RecoveryLogResponse;
import com.redkross.sentinel.entity.*;
import com.redkross.sentinel.event.ServiceUnavailableEvent;
import com.redkross.sentinel.event.StatusChangeEvent;
import com.redkross.sentinel.repository.IncidentRepository;
import com.redkross.sentinel.repository.RecoveryLogRepository;
import com.redkross.sentinel.repository.ServiceRepository;
import com.redkross.sentinel.service.AuditService;
import com.redkross.sentinel.service.EventPublisherService;
import com.redkross.sentinel.service.IncidentService;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Controlled Self-Healing Engine.
 * Enforces dependency cascade prevention, distributed mutual exclusion (Redisson RLock),
 * sliding-window anti-flapping circuit breaking, configurable backoff, and post-restart health verification.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SelfHealingEngine {

    private final ServiceRepository serviceRepository;
    private final IncidentRepository incidentRepository;
    private final RecoveryLogRepository recoveryLogRepository;
    private final DockerRestartClient dockerRestartClient;
    private final FlapCircuitBreaker flapCircuitBreaker;
    private final HealthProber healthProber;
    private final IncidentService incidentService;
    private final AuditService auditService;
    private final EventPublisherService eventPublisher;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private RedissonClient redissonClient;

    @Value("${sentinel.recovery.verification-delay-ms:3000}")
    private long verificationDelayMs = 3000L;

    @Value("${sentinel.recovery.base-backoff-ms:1000}")
    private long baseBackoffMs = 1000L;

    @Value("${sentinel.recovery.max-backoff-ms:10000}")
    private long maxBackoffMs = 10000L;

    private final ExecutorService recoveryExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<UUID, ReentrantLock> localLocks = new ConcurrentHashMap<>();

    @PreDestroy
    public void shutdown() {
        recoveryExecutor.shutdownNow();
    }

    @EventListener
    public void onServiceUnavailable(ServiceUnavailableEvent event) {
        recoveryExecutor.submit(() -> {
            try {
                executeRecovery(event.serviceId(), null, null);
            } catch (Exception e) {
                log.error("Async self-healing failed for service '{}': {}", event.serviceName(), e.getMessage());
            }
        });
    }

    public RecoveryLogResponse triggerManualRecovery(UUID serviceId, UserEntity user, HttpServletRequest request) {
        RecoveryLogEntity logEntity = executeRecovery(serviceId, user, request);
        return mapToResponse(logEntity);
    }

    public RecoveryLogEntity executeRecovery(UUID serviceId, UserEntity triggeredBy, HttpServletRequest httpRequest) {
        ServiceEntity service = serviceRepository.findById(serviceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found: " + serviceId));

        RecoveryPolicyEntity policy = service.getRecoveryPolicy();
        if (policy == null || !policy.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Automated recovery is not enabled for service '" + service.getName() + "'");
        }

        if (service.getStatus() == ServiceStatus.MAINTENANCE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Service '" + service.getName() + "' is in MAINTENANCE mode; recovery is disabled.");
        }

        IncidentEntity openIncident = incidentRepository
                .findFirstByServiceAndStatusNotOrderByDetectionTimeDesc(service, IncidentStatus.RESOLVED)
                .orElse(null);

        String targetId = policy.getTargetContainerName() != null
                ? policy.getTargetContainerName()
                : service.getName();

        // 1. Dependency Cascade Check
        Optional<ServiceEntity> failedParent = findUnavailableDependency(service);
        if (failedParent.isPresent()) {
            String reason = String.format("Aborted recovery: upstream dependency '%s' is %s",
                    failedParent.get().getName(), failedParent.get().getStatus());
            log.warn("DEPENDENCY_ABORT for '{}': {}", service.getName(), reason);

            RecoveryLogEntity aborted = saveRecoveryLog(
                    openIncident, service, policy.getActionType().name(), targetId,
                    0, RecoveryStatus.DEPENDENCY_ABORT, reason, Instant.now()
            );
            auditService.logAction(triggeredBy, "RECOVERY_DEPENDENCY_ABORT", "SERVICE", service.getId().toString(),
                    reason, httpRequest);
            return aborted;
        }

        // 2. Distributed Recovery Mutex (prevent duplicate concurrent recovery)
        String lockKey = "lock:recovery:" + service.getId();
        RLock rLock = (redissonClient != null) ? redissonClient.getLock(lockKey) : null;
        ReentrantLock localLock = (rLock == null) ? localLocks.computeIfAbsent(service.getId(), k -> new ReentrantLock()) : null;
        boolean lockAcquired = false;

        try {
            if (rLock != null) {
                lockAcquired = rLock.tryLock(0, 60, TimeUnit.SECONDS);
            } else {
                lockAcquired = localLock.tryLock();
            }

            if (!lockAcquired) {
                String reason = "Duplicate recovery suppressed: another recovery is already active for " + service.getName();
                log.warn("DUPLICATE_RECOVERY_SUPPRESSED for '{}'", service.getName());

                RecoveryLogEntity suppressed = saveRecoveryLog(
                        openIncident, service, policy.getActionType().name(), targetId,
                        0, RecoveryStatus.SUPPRESSED, reason, Instant.now()
                );
                auditService.logAction(triggeredBy, "RECOVERY_SUPPRESSED", "SERVICE", service.getId().toString(),
                        reason, httpRequest);
                return suppressed;
            }

            // 3. Anti-Flapping Circuit Breaker Check
            boolean allowed = flapCircuitBreaker.tryAcquireAttempt(
                    service.getId(), policy.getMaxAttemptsPerWindow(), policy.getWindowMinutes()
            );

            if (!allowed) {
                String reason = String.format("Circuit breaker open: exceeded %d recovery attempts in %d minutes. Service escalated.",
                        policy.getMaxAttemptsPerWindow(), policy.getWindowMinutes());
                log.error("ESCALATED '{}': {}", service.getName(), reason);

                ServiceStatus prev = service.getStatus();
                service.setStatus(ServiceStatus.ESCALATED);
                service.setUpdatedAt(Instant.now());
                serviceRepository.save(service);

                publishStatusTransition(service, prev, ServiceStatus.ESCALATED, 0.0, reason);

                RecoveryLogEntity escalatedLog = saveRecoveryLog(
                        openIncident, service, policy.getActionType().name(), targetId,
                        policy.getMaxAttemptsPerWindow(), RecoveryStatus.FAILED, reason, Instant.now()
                );
                auditService.logAction(triggeredBy, "RECOVERY_ESCALATED", "SERVICE", service.getId().toString(),
                        reason, httpRequest);
                return escalatedLog;
            }

            // 4. Initiate Controlled Recovery
            int attemptNumber = openIncident != null ? openIncident.getRecoveryAttempts() + 1 : 1;
            ServiceStatus previousStatus = service.getStatus();
            service.setStatus(ServiceStatus.RECOVERING);
            service.setUpdatedAt(Instant.now());
            serviceRepository.save(service);
            publishStatusTransition(service, previousStatus, ServiceStatus.RECOVERING, 0.0,
                    "Controlled recovery attempt #" + attemptNumber + " initiated");

            RecoveryLogEntity recoveryLog = RecoveryLogEntity.builder()
                    .id(UUID.randomUUID())
                    .incident(openIncident)
                    .service(service)
                    .actionType(policy.getActionType().name())
                    .targetIdentifier(targetId)
                    .attemptNumber(attemptNumber)
                    .status(RecoveryStatus.INITIATED)
                    .initiatedAt(Instant.now())
                    .details("{\"triggeredBy\":\"" + (triggeredBy != null ? triggeredBy.getUsername() : "SYSTEM_AUTO") + "\"}")
                    .build();
            recoveryLog = recoveryLogRepository.save(recoveryLog);

            // Apply Backoff Delay on retries
            if (attemptNumber > 1) {
                long delayMs = calculateBackoffMs(policy.getBackoffStrategy(), attemptNumber);
                if (delayMs > 0) {
                    Thread.sleep(delayMs);
                }
            }

            // 5. Execute Whitelisted Action
            try {
                if (policy.getActionType() == ActionType.RESTART_CONTAINER) {
                    dockerRestartClient.restartContainer(policy.getTargetContainerName());
                } else {
                    log.info("Executing {} recovery for '{}'", policy.getActionType(), service.getName());
                }
            } catch (Exception actionEx) {
                recoveryLog.setStatus(RecoveryStatus.FAILED);
                recoveryLog.setFailureReason("Action execution failed: " + actionEx.getMessage());
                recoveryLog.setCompletedAt(Instant.now());
                recoveryLogRepository.save(recoveryLog);

                service.setStatus(ServiceStatus.UNAVAILABLE);
                service.setUpdatedAt(Instant.now());
                serviceRepository.save(service);

                incrementIncidentAttempts(openIncident);
                auditService.logAction(triggeredBy, "RECOVERY_FAILED", "SERVICE", service.getId().toString(),
                        recoveryLog.getFailureReason(), httpRequest);
                return recoveryLog;
            }

            // 6. Wait Stabilization Grace Period & Verify Health
            if (verificationDelayMs > 0) {
                Thread.sleep(verificationDelayMs);
            }

            ProbeResult verification = healthProber.probe(service);
            if (verification.success()) {
                recoveryLog.setStatus(RecoveryStatus.SUCCESS);
                recoveryLog.setCompletedAt(Instant.now());
                recoveryLogRepository.save(recoveryLog);

                service.setStatus(ServiceStatus.HEALTHY);
                service.setConsecutiveFailures(0);
                service.setUpdatedAt(Instant.now());
                serviceRepository.save(service);

                incrementIncidentAttempts(openIncident);
                incidentService.resolveIncidentOnRecovery(service);
                publishStatusTransition(service, ServiceStatus.RECOVERING, ServiceStatus.HEALTHY,
                        verification.latencyMs(), "Recovery verified healthy");

                auditService.logAction(triggeredBy, "RECOVERY_SUCCESS", "SERVICE", service.getId().toString(),
                        "Container recovered and verified healthy in " + String.format("%.1fms", verification.latencyMs()), httpRequest);
            } else {
                String failReason = "Post-recovery verification failed: " +
                        (verification.errorMessage() != null ? verification.errorMessage() : "HTTP " + verification.statusCode());
                recoveryLog.setStatus(RecoveryStatus.FAILED);
                recoveryLog.setFailureReason(failReason);
                recoveryLog.setCompletedAt(Instant.now());
                recoveryLogRepository.save(recoveryLog);

                service.setStatus(ServiceStatus.UNAVAILABLE);
                service.setUpdatedAt(Instant.now());
                serviceRepository.save(service);

                incrementIncidentAttempts(openIncident);
                publishStatusTransition(service, ServiceStatus.RECOVERING, ServiceStatus.UNAVAILABLE,
                        verification.latencyMs(), failReason);

                auditService.logAction(triggeredBy, "RECOVERY_VERIFICATION_FAILED", "SERVICE", service.getId().toString(),
                        failReason, httpRequest);
            }

            return recoveryLog;

        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Recovery interrupted", ie);
        } finally {
            if (lockAcquired) {
                if (rLock != null && rLock.isHeldByCurrentThread()) {
                    try {
                        rLock.unlock();
                    } catch (Exception ignored) {
                    }
                } else if (localLock != null && localLock.isHeldByCurrentThread()) {
                    localLock.unlock();
                }
            }
        }
    }

    @Transactional(readOnly = true)
    public Page<RecoveryLogResponse> getRecoveryLogs(UUID serviceId, Pageable pageable) {
        if (serviceId != null) {
            ServiceEntity service = serviceRepository.findById(serviceId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found: " + serviceId));
            return recoveryLogRepository.findByServiceOrderByInitiatedAtDesc(service, pageable)
                    .map(this::mapToResponse);
        }
        return recoveryLogRepository.findAllByOrderByInitiatedAtDesc(pageable)
                .map(this::mapToResponse);
    }

    private Optional<ServiceEntity> findUnavailableDependency(ServiceEntity service) {
        List<UUID> depIds = parseDependencies(service.getDependencies());
        for (UUID depId : depIds) {
            Optional<ServiceEntity> parent = serviceRepository.findById(depId);
            if (parent.isPresent()) {
                ServiceStatus st = parent.get().getStatus();
                if (st == ServiceStatus.UNAVAILABLE || st == ServiceStatus.ESCALATED) {
                    return parent;
                }
            }
        }
        return Optional.empty();
    }

    private List<UUID> parseDependencies(String json) {
        if (json == null || json.trim().isEmpty() || json.equals("[]")) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<UUID>>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private long calculateBackoffMs(BackoffStrategy strategy, int attemptNumber) {
        if (strategy == BackoffStrategy.FIXED) {
            return Math.min(baseBackoffMs, maxBackoffMs);
        }
        long exp = baseBackoffMs * (1L << Math.min(attemptNumber - 2, 10));
        return Math.min(exp, maxBackoffMs);
    }

    private void incrementIncidentAttempts(IncidentEntity incident) {
        if (incident != null) {
            incident.setRecoveryAttempts(incident.getRecoveryAttempts() + 1);
            incidentRepository.save(incident);
        }
    }

    private RecoveryLogEntity saveRecoveryLog(
            IncidentEntity incident, ServiceEntity service, String actionType, String targetId,
            int attemptNumber, RecoveryStatus status, String failureReason, Instant completedAt
    ) {
        RecoveryLogEntity entity = RecoveryLogEntity.builder()
                .id(UUID.randomUUID())
                .incident(incident)
                .service(service)
                .actionType(actionType)
                .targetIdentifier(targetId)
                .attemptNumber(attemptNumber)
                .status(status)
                .failureReason(failureReason)
                .initiatedAt(Instant.now())
                .completedAt(completedAt)
                .build();
        return recoveryLogRepository.save(entity);
    }

    private void publishStatusTransition(ServiceEntity svc, ServiceStatus prev, ServiceStatus curr, double latencyMs, String reason) {
        eventPublisher.publishStatusChange(StatusChangeEvent.builder()
                .serviceId(svc.getId())
                .serviceName(svc.getName())
                .previousStatus(prev)
                .currentStatus(curr)
                .consecutiveFailures(svc.getConsecutiveFailures())
                .lastLatencyMs(latencyMs)
                .reason(reason)
                .timestamp(Instant.now())
                .build());
    }

    private RecoveryLogResponse mapToResponse(RecoveryLogEntity entity) {
        return RecoveryLogResponse.builder()
                .id(entity.getId())
                .incidentId(entity.getIncident() != null ? entity.getIncident().getId() : null)
                .serviceId(entity.getService().getId())
                .serviceName(entity.getService().getName())
                .actionType(entity.getActionType())
                .targetIdentifier(entity.getTargetIdentifier())
                .attemptNumber(entity.getAttemptNumber())
                .status(entity.getStatus())
                .failureReason(entity.getFailureReason())
                .initiatedAt(entity.getInitiatedAt())
                .completedAt(entity.getCompletedAt())
                .details(entity.getDetails())
                .build();
    }
}
