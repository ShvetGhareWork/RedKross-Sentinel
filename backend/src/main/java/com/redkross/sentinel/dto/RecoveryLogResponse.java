package com.redkross.sentinel.dto;

import com.redkross.sentinel.entity.RecoveryStatus;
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
public class RecoveryLogResponse {
    private UUID id;
    private UUID incidentId;
    private UUID serviceId;
    private String serviceName;
    private String actionType;
    private String targetIdentifier;
    private int attemptNumber;
    private RecoveryStatus status;
    private String failureReason;
    private Instant initiatedAt;
    private Instant completedAt;
    private String details;
}
