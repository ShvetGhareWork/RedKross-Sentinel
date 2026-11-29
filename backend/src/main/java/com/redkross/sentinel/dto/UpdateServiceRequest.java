package com.redkross.sentinel.dto;

import com.redkross.sentinel.entity.ServiceStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateServiceRequest {

    @Size(min = 2, max = 100, message = "Service name must be between 2 and 100 characters")
    private String name;

    private String description;

    private String healthEndpoint;

    @Min(value = 1, message = "Monitoring interval must be at least 1 second")
    @Max(value = 300, message = "Monitoring interval cannot exceed 300 seconds")
    private Integer monitoringIntervalSeconds;

    @Min(value = 50, message = "Expected response time must be at least 50 ms")
    @Max(value = 10000, message = "Expected response time cannot exceed 10000 ms")
    private Integer expectedResponseTimeMs;

    @Min(value = 1, message = "Failure threshold must be at least 1")
    @Max(value = 20, message = "Failure threshold cannot exceed 20")
    private Integer failureThreshold;

    private ServiceStatus status;

    private Boolean active;

    private List<UUID> dependencies;

    @Valid
    private RecoveryPolicyDto recoveryPolicy;
}
