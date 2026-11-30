package com.redkross.sentinel.engine;

import java.time.Instant;
import java.util.UUID;

public record ProbeResult(
        UUID serviceId,
        Instant timestamp,
        boolean success,
        Integer statusCode,
        double latencyMs,
        Double cpuPercent,
        Double memoryPercent,
        String errorMessage,
        boolean timedOut
) {}
