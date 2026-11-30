package com.redkross.sentinel.service;

import com.redkross.sentinel.dto.IncidentResponse;
import com.redkross.sentinel.engine.ProbeResult;
import com.redkross.sentinel.entity.*;
import com.redkross.sentinel.repository.IncidentRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class IncidentService {

    private final IncidentRepository incidentRepository;
    private final AuditService auditService;

    @Transactional
    public IncidentEntity triggerIncidentForFailure(ServiceEntity service, ProbeResult probe) {
        Optional<IncidentEntity> existingOpen = incidentRepository
                .findFirstByServiceAndStatusNotOrderByDetectionTimeDesc(service, IncidentStatus.RESOLVED);

        if (existingOpen.isPresent()) {
            return existingOpen.get();
        }

        IncidentSeverity severity = service.getConsecutiveFailures() >= (service.getFailureThreshold() * 2)
                ? IncidentSeverity.CRITICAL
                : IncidentSeverity.HIGH;

        String description = String.format("Service '%s' has failed %d consecutive checks. Last error: %s",
                service.getName(),
                service.getConsecutiveFailures(),
                probe.errorMessage() != null ? probe.errorMessage() : "HTTP " + probe.statusCode());

        IncidentEntity incident = IncidentEntity.builder()
                .id(UUID.randomUUID())
                .service(service)
                .severity(severity)
                .status(IncidentStatus.TRIGGERED)
                .description(description)
                .consecutiveFailuresAtTrigger(service.getConsecutiveFailures())
                .detectionTime(Instant.now())
                .recoveryAttempts(0)
                .downtimeSeconds(0L)
                .build();

        IncidentEntity saved = incidentRepository.save(incident);
        log.warn("INCIDENT CREATED [{}]: {} for service {}", saved.getId(), saved.getSeverity(), service.getName());

        auditService.logAction(null, "INCIDENT_CREATED", "INCIDENT", saved.getId().toString(),
                "Auto-generated incident for " + service.getName(), null);

        return saved;
    }

    @Transactional
    public void resolveIncidentOnRecovery(ServiceEntity service) {
        Optional<IncidentEntity> existingOpen = incidentRepository
                .findFirstByServiceAndStatusNotOrderByDetectionTimeDesc(service, IncidentStatus.RESOLVED);

        if (existingOpen.isPresent()) {
            IncidentEntity incident = existingOpen.get();
            Instant now = Instant.now();
            long downtime = Duration.between(incident.getDetectionTime(), now).getSeconds();

            incident.setStatus(IncidentStatus.RESOLVED);
            incident.setResolutionTime(now);
            incident.setDowntimeSeconds(downtime);
            incidentRepository.save(incident);

            log.info("INCIDENT AUTO-RESOLVED [{}]: Service '{}' recovered. Downtime: {}s",
                    incident.getId(), service.getName(), downtime);

            auditService.logAction(null, "INCIDENT_AUTO_RESOLVED", "INCIDENT", incident.getId().toString(),
                    String.format("Service %s recovered. Total downtime: %d seconds", service.getName(), downtime), null);
        }
    }

    @Transactional
    public IncidentResponse acknowledgeIncident(UUID incidentId, UserEntity user, HttpServletRequest httpRequest) {
        IncidentEntity incident = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Incident not found: " + incidentId));

        if (incident.getStatus() == IncidentStatus.RESOLVED) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot acknowledge an already resolved incident");
        }

        incident.setStatus(IncidentStatus.ACKNOWLEDGED);
        incident.setAcknowledgedBy(user);
        incident.setAcknowledgedAt(Instant.now());
        IncidentEntity saved = incidentRepository.save(incident);

        auditService.logAction(user, "INCIDENT_ACKNOWLEDGED", "INCIDENT", saved.getId().toString(),
                "Incident acknowledged by " + user.getUsername(), httpRequest);

        return mapToResponse(saved);
    }

    @Transactional
    public IncidentResponse resolveIncidentManually(UUID incidentId, UserEntity user, HttpServletRequest httpRequest) {
        IncidentEntity incident = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Incident not found: " + incidentId));

        if (incident.getStatus() == IncidentStatus.RESOLVED) {
            return mapToResponse(incident);
        }

        Instant now = Instant.now();
        long downtime = Duration.between(incident.getDetectionTime(), now).getSeconds();

        incident.setStatus(IncidentStatus.RESOLVED);
        incident.setResolutionTime(now);
        incident.setDowntimeSeconds(downtime);
        IncidentEntity saved = incidentRepository.save(incident);

        auditService.logAction(user, "INCIDENT_MANUALLY_RESOLVED", "INCIDENT", saved.getId().toString(),
                "Incident resolved by " + user.getUsername() + ". Total downtime: " + downtime + "s", httpRequest);

        return mapToResponse(saved);
    }

    @Transactional(readOnly = true)
    public Page<IncidentResponse> getIncidents(IncidentStatus statusFilter, Pageable pageable) {
        Page<IncidentEntity> page = (statusFilter != null)
                ? incidentRepository.findByStatusOrderByDetectionTimeDesc(statusFilter, pageable)
                : incidentRepository.findAllByOrderByDetectionTimeDesc(pageable);

        return page.map(this::mapToResponse);
    }

    @Transactional(readOnly = true)
    public IncidentResponse getIncidentById(UUID id) {
        IncidentEntity incident = incidentRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Incident not found: " + id));
        return mapToResponse(incident);
    }

    public IncidentResponse mapToResponse(IncidentEntity entity) {
        return IncidentResponse.builder()
                .id(entity.getId())
                .serviceId(entity.getService().getId())
                .serviceName(entity.getService().getName())
                .severity(entity.getSeverity())
                .status(entity.getStatus())
                .description(entity.getDescription())
                .consecutiveFailuresAtTrigger(entity.getConsecutiveFailuresAtTrigger())
                .detectionTime(entity.getDetectionTime())
                .acknowledgedByUsername(entity.getAcknowledgedBy() != null ? entity.getAcknowledgedBy().getUsername() : null)
                .acknowledgedAt(entity.getAcknowledgedAt())
                .resolutionTime(entity.getResolutionTime())
                .downtimeSeconds(entity.getDowntimeSeconds())
                .recoveryAttempts(entity.getRecoveryAttempts())
                .build();
    }
}
