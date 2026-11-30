package com.redkross.sentinel.controller;

import com.redkross.sentinel.dto.HealthCheckDto;
import com.redkross.sentinel.dto.MetricStatsDto;
import com.redkross.sentinel.entity.HealthCheckEntity;
import com.redkross.sentinel.entity.ServiceEntity;
import com.redkross.sentinel.repository.HealthCheckRepository;
import com.redkross.sentinel.repository.ServiceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/metrics")
@RequiredArgsConstructor
public class MetricController {

    private final HealthCheckRepository healthCheckRepository;
    private final ServiceRepository serviceRepository;

    @GetMapping("/{serviceId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR', 'VIEWER')")
    public ResponseEntity<Page<HealthCheckDto>> getHistoricalChecks(
            @PathVariable UUID serviceId,
            @PageableDefault(size = 50, sort = "timestamp", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        ServiceEntity service = serviceRepository.findById(serviceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found: " + serviceId));

        Page<HealthCheckEntity> page = healthCheckRepository.findByServiceOrderByTimestampDesc(service, pageable);
        Page<HealthCheckDto> dtoPage = page.map(this::mapToDto);

        return ResponseEntity.ok(dtoPage);
    }

    @GetMapping("/{serviceId}/stats")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR', 'VIEWER')")
    public ResponseEntity<MetricStatsDto> getServiceStats(@PathVariable UUID serviceId) {
        ServiceEntity service = serviceRepository.findById(serviceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found: " + serviceId));

        List<HealthCheckEntity> recent = healthCheckRepository.findTop50ByServiceOrderByTimestampDesc(service);

        if (recent.isEmpty()) {
            return ResponseEntity.ok(MetricStatsDto.builder()
                    .serviceId(service.getId())
                    .serviceName(service.getName())
                    .totalSamples(0)
                    .avgLatencyMs(0)
                    .minLatencyMs(0)
                    .maxLatencyMs(0)
                    .p95LatencyMs(0)
                    .uptimePercentage(100.0)
                    .build());
        }

        List<Double> latencies = recent.stream()
                .map(HealthCheckEntity::getLatencyMs)
                .sorted()
                .toList();

        long successfulChecks = recent.stream().filter(HealthCheckEntity::isAvailable).count();
        double uptimePct = (double) successfulChecks / recent.size() * 100.0;
        double avgLatency = latencies.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double minLatency = latencies.getFirst();
        double maxLatency = latencies.getLast();

        int p95Index = (int) Math.ceil(0.95 * latencies.size()) - 1;
        double p95Latency = latencies.get(Math.max(0, Math.min(p95Index, latencies.size() - 1)));

        MetricStatsDto stats = MetricStatsDto.builder()
                .serviceId(service.getId())
                .serviceName(service.getName())
                .totalSamples(recent.size())
                .avgLatencyMs(Math.round(avgLatency * 10.0) / 10.0)
                .minLatencyMs(Math.round(minLatency * 10.0) / 10.0)
                .maxLatencyMs(Math.round(maxLatency * 10.0) / 10.0)
                .p95LatencyMs(Math.round(p95Latency * 10.0) / 10.0)
                .uptimePercentage(Math.round(uptimePct * 10.0) / 10.0)
                .build();

        return ResponseEntity.ok(stats);
    }

    private HealthCheckDto mapToDto(HealthCheckEntity entity) {
        return HealthCheckDto.builder()
                .id(entity.getId())
                .timestamp(entity.getTimestamp())
                .statusCode(entity.getStatusCode())
                .latencyMs(entity.getLatencyMs())
                .available(entity.isAvailable())
                .cpuUsagePercent(entity.getCpuUsagePercent())
                .memoryUsagePercent(entity.getMemoryUsagePercent())
                .errorMessage(entity.getErrorMessage())
                .build();
    }
}
