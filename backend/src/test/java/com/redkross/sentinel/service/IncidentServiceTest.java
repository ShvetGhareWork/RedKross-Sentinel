package com.redkross.sentinel.service;

import com.redkross.sentinel.dto.IncidentResponse;
import com.redkross.sentinel.engine.ProbeResult;
import com.redkross.sentinel.entity.*;
import com.redkross.sentinel.repository.IncidentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IncidentServiceTest {

    @Mock
    private IncidentRepository incidentRepository;

    @Mock
    private AuditService auditService;

    private IncidentService incidentService;
    private ServiceEntity service;
    private UserEntity operatorUser;

    @BeforeEach
    void setUp() {
        incidentService = new IncidentService(incidentRepository, auditService);
        service = ServiceEntity.builder()
                .id(UUID.randomUUID())
                .name("Inventory Service")
                .failureThreshold(3)
                .consecutiveFailures(3)
                .build();

        operatorUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .username("operator")
                .role(UserRole.OPERATOR)
                .build();
    }

    @Test
    @DisplayName("Should create high severity incident on failure when no open incident exists")
    void testTriggerIncidentNew() {
        ProbeResult failedProbe = new ProbeResult(
                service.getId(), Instant.now(), false, 500, 100.0, null, null, "Internal Server Error", false
        );

        when(incidentRepository.findFirstByServiceAndStatusNotOrderByDetectionTimeDesc(service, IncidentStatus.RESOLVED))
                .thenReturn(Optional.empty());
        when(incidentRepository.save(any(IncidentEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        IncidentEntity created = incidentService.triggerIncidentForFailure(service, failedProbe);

        assertNotNull(created);
        assertEquals(IncidentStatus.TRIGGERED, created.getStatus());
        assertEquals(IncidentSeverity.HIGH, created.getSeverity());
        assertEquals(3, created.getConsecutiveFailuresAtTrigger());
        verify(incidentRepository).save(any(IncidentEntity.class));
    }

    @Test
    @DisplayName("Should return existing incident if one is already open (idempotent)")
    void testTriggerIncidentAlreadyOpen() {
        IncidentEntity existing = IncidentEntity.builder()
                .id(UUID.randomUUID())
                .service(service)
                .status(IncidentStatus.TRIGGERED)
                .build();

        ProbeResult failedProbe = new ProbeResult(
                service.getId(), Instant.now(), false, 500, 100.0, null, null, "Error", false
        );

        when(incidentRepository.findFirstByServiceAndStatusNotOrderByDetectionTimeDesc(service, IncidentStatus.RESOLVED))
                .thenReturn(Optional.of(existing));

        IncidentEntity result = incidentService.triggerIncidentForFailure(service, failedProbe);

        assertSame(existing, result);
        verify(incidentRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should successfully acknowledge incident and set operator username")
    void testAcknowledgeIncident() {
        UUID incidentId = UUID.randomUUID();
        IncidentEntity incident = IncidentEntity.builder()
                .id(incidentId)
                .service(service)
                .status(IncidentStatus.TRIGGERED)
                .detectionTime(Instant.now().minusSeconds(120))
                .build();

        when(incidentRepository.findById(incidentId)).thenReturn(Optional.of(incident));
        when(incidentRepository.save(any(IncidentEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        IncidentResponse response = incidentService.acknowledgeIncident(incidentId, operatorUser, null);

        assertEquals(IncidentStatus.ACKNOWLEDGED, response.getStatus());
        assertEquals("operator", response.getAcknowledgedByUsername());
        assertNotNull(response.getAcknowledgedAt());
    }

    @Test
    @DisplayName("Should resolve incident and correctly calculate downtime seconds")
    void testResolveIncidentCalculatesDowntime() {
        UUID incidentId = UUID.randomUUID();
        Instant detectionTime = Instant.now().minusSeconds(185); // 185s ago
        IncidentEntity incident = IncidentEntity.builder()
                .id(incidentId)
                .service(service)
                .status(IncidentStatus.ACKNOWLEDGED)
                .detectionTime(detectionTime)
                .build();

        when(incidentRepository.findById(incidentId)).thenReturn(Optional.of(incident));
        when(incidentRepository.save(any(IncidentEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        IncidentResponse response = incidentService.resolveIncidentManually(incidentId, operatorUser, null);

        assertEquals(IncidentStatus.RESOLVED, response.getStatus());
        assertNotNull(response.getResolutionTime());
        assertTrue(response.getDowntimeSeconds() >= 180);
    }
}
