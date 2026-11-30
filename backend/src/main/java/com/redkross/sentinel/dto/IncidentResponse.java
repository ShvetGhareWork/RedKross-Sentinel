package com.redkross.sentinel.dto;

import com.redkross.sentinel.entity.IncidentSeverity;
import com.redkross.sentinel.entity.IncidentStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IncidentResponse {
    private UUID id;
    private UUID serviceId;
    private String serviceName;
    private IncidentSeverity severity;
    private IncidentStatus status;
    private String description;
    private int consecutiveFailuresAtTrigger;
    private Instant detectionTime;
    private String acknowledgedByUsername;
    private Instant acknowledgedAt;
    private Instant resolutionTime;
    private Long downtimeSeconds;
    private int recoveryAttempts;
}
