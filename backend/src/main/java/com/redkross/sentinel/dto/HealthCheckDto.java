package com.redkross.sentinel.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HealthCheckDto {
    private Long id;
    private Instant timestamp;
    private Integer statusCode;
    private Double latencyMs;
    private boolean available;
    private Double cpuUsagePercent;
    private Double memoryUsagePercent;
    private String errorMessage;
}
