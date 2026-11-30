package com.redkross.sentinel.event;

import com.redkross.sentinel.entity.ServiceStatus;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.UUID;

@Data
@Builder
public class StatusChangeEvent {
    private UUID serviceId;
    private String serviceName;
    private ServiceStatus previousStatus;
    private ServiceStatus currentStatus;
    private int consecutiveFailures;
    private double lastLatencyMs;
    private String reason;
    private Instant timestamp;
}
