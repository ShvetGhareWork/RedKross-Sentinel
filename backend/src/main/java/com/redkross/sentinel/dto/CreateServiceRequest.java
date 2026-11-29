package com.redkross.sentinel.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
public class CreateServiceRequest {

    @NotBlank(message = "Service name is required")
    @Size(min = 2, max = 100, message = "Service name must be between 2 and 100 characters")
    private String name;

    private String description;

    @NotBlank(message = "Health endpoint URL is required")
    private String healthEndpoint;

    @Min(value = 1, message = "Monitoring interval must be at least 1 second")
    @Max(value = 300, message = "Monitoring interval cannot exceed 300 seconds")
    @Builder.Default
    private int monitoringIntervalSeconds = 10;

    @Min(value = 50, message = "Expected response time must be at least 50 ms")
    @Max(value = 10000, message = "Expected response time cannot exceed 10000 ms")
    @Builder.Default
    private int expectedResponseTimeMs = 500;

    @Min(value = 1, message = "Failure threshold must be at least 1")
    @Max(value = 20, message = "Failure threshold cannot exceed 20")
    @Builder.Default
    private int failureThreshold = 3;

    private List<UUID> dependencies;

    @Valid
    private RecoveryPolicyDto recoveryPolicy;
}
