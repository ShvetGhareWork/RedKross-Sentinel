package com.redkross.sentinel.dto;

import com.redkross.sentinel.entity.ServiceStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ServiceResponse {
    private UUID id;
    private String name;
    private String description;
    private String healthEndpoint;
    private int monitoringIntervalSeconds;
    private int expectedResponseTimeMs;
    private int failureThreshold;
    private int consecutiveFailures;
    private ServiceStatus status;
    private List<UUID> dependencies;
    private boolean active;
    private RecoveryPolicyDto recoveryPolicy;
    private Instant createdAt;
    private Instant updatedAt;
}
