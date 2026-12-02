package com.redkross.sentinel.engine;

import com.redkross.sentinel.entity.ServiceEntity;
import com.redkross.sentinel.entity.ServiceStatus;
import com.redkross.sentinel.event.ServiceUnavailableEvent;
import com.redkross.sentinel.event.StatusChangeEvent;
import com.redkross.sentinel.repository.ServiceRepository;
import com.redkross.sentinel.service.EventPublisherService;
import com.redkross.sentinel.service.IncidentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class StatusClassifier {

    private final ServiceRepository serviceRepository;
    private final IncidentService incidentService;
    private final AnomalyDetector anomalyDetector;
    private final EventPublisherService eventPublisher;
    private final ApplicationEventPublisher applicationEventPublisher;

    @Transactional
    public ServiceEntity classifyAndTransition(ServiceEntity service, ProbeResult probe) {
        if (service.getStatus() == ServiceStatus.MAINTENANCE || service.getStatus() == ServiceStatus.ESCALATED) {
            log.debug("Service '{}' is in {} mode; skipping automatic state transition.", service.getName(), service.getStatus());
            return service;
        }

        ServiceStatus previousStatus = service.getStatus();
        ServiceStatus newStatus;
        String reason;

        if (!probe.success()) {
            int failures = service.getConsecutiveFailures() + 1;
            service.setConsecutiveFailures(failures);

            if (failures >= service.getFailureThreshold()) {
                // Persistent failure
                newStatus = ServiceStatus.UNAVAILABLE;
                reason = String.format("Persistent failure (%d/%d consecutive errors): %s",
                        failures, service.getFailureThreshold(), probe.errorMessage());

                incidentService.triggerIncidentForFailure(service, probe);
            } else {
                // Temporary failure (retry without incident)
                newStatus = ServiceStatus.DEGRADED;
                reason = String.format("Transient failure (%d/%d): %s",
                        failures, service.getFailureThreshold(), probe.errorMessage());
            }
        } else {
            // Probe succeeded
            service.setConsecutiveFailures(0);

            // Check SLA latency threshold
            if (probe.latencyMs() > service.getExpectedResponseTimeMs()) {
                newStatus = ServiceStatus.DEGRADED;
                reason = String.format("SLA breached: latency %.1fms exceeds expected %dms",
                        probe.latencyMs(), service.getExpectedResponseTimeMs());
            } else {
                // Check Statistical Anomaly
                AnomalyDetector.AnomalyResult anomaly = anomalyDetector.evaluateLatency(service.getId(), probe.latencyMs());
                if (anomaly.anomalous()) {
                    newStatus = ServiceStatus.DEGRADED;
                    reason = anomaly.reason();
                } else {
                    newStatus = ServiceStatus.HEALTHY;
                    reason = String.format("Healthy: latency %.1fms within SLA (%dms)",
                            probe.latencyMs(), service.getExpectedResponseTimeMs());
                }
            }

            // If recovering from an outage, auto-resolve any open incident
            if (previousStatus == ServiceStatus.UNAVAILABLE || previousStatus == ServiceStatus.RECOVERING) {
                incidentService.resolveIncidentOnRecovery(service);
            }
        }

        service.setStatus(newStatus);
        service.setUpdatedAt(Instant.now());
        ServiceEntity saved = serviceRepository.save(service);

        // Publish event if status changed
        if (previousStatus != newStatus) {
            log.info("STATUS CHANGE for '{}': {} -> {} (Reason: {})",
                    saved.getName(), previousStatus, newStatus, reason);

            eventPublisher.publishStatusChange(StatusChangeEvent.builder()
                    .serviceId(saved.getId())
                    .serviceName(saved.getName())
                    .previousStatus(previousStatus)
                    .currentStatus(newStatus)
                    .consecutiveFailures(saved.getConsecutiveFailures())
                    .lastLatencyMs(probe.latencyMs())
                    .reason(reason)
                    .timestamp(Instant.now())
                    .build());
        }

        // Trigger controlled self-healing when service is UNAVAILABLE and policy is enabled
        if (newStatus == ServiceStatus.UNAVAILABLE
                && saved.getRecoveryPolicy() != null
                && saved.getRecoveryPolicy().isEnabled()
                && applicationEventPublisher != null) {
            applicationEventPublisher.publishEvent(
                    new ServiceUnavailableEvent(saved.getId(), saved.getName(), Instant.now())
            );
        }

        return saved;
    }
}
