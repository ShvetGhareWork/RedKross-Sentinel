package com.redkross.sentinel.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.redkross.sentinel.entity.HealthCheckEntity;
import com.redkross.sentinel.entity.ServiceEntity;
import com.redkross.sentinel.repository.HealthCheckRepository;
import com.redkross.sentinel.security.SsrfProtectionValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeoutException;

@Slf4j
@Service
@RequiredArgsConstructor
public class HealthProber {

    private final WebClient webClient;
    private final HealthCheckRepository healthCheckRepository;
    private final SsrfProtectionValidator ssrfValidator;
    private final ObjectMapper objectMapper;

    public ProbeResult probe(ServiceEntity service) {
        Instant startTime = Instant.now();
        long startNanos = System.nanoTime();
        String endpoint = service.getHealthEndpoint();

        // 1. Pre-flight anti-DNS rebinding verification
        try {
            ssrfValidator.validateEndpoint(endpoint);
        } catch (Exception e) {
            log.warn("Probe blocked by SSRF defense for service '{}' ({}): {}", service.getName(), endpoint, e.getMessage());
            HealthCheckEntity failureRecord = HealthCheckEntity.builder()
                    .service(service)
                    .timestamp(startTime)
                    .statusCode(null)
                    .latencyMs(0.0)
                    .available(false)
                    .errorMessage("SSRF Blocked: " + e.getMessage())
                    .build();
            healthCheckRepository.save(failureRecord);

            return new ProbeResult(service.getId(), startTime, false, null, 0.0, null, null, "SSRF Blocked: " + e.getMessage(), false);
        }

        // 2. Perform non-blocking HTTP request with timeout
        int timeoutMs = Math.max(service.getExpectedResponseTimeMs() * 2, 3000);
        try {
            String responseBody = webClient.get()
                    .uri(endpoint)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(Duration.ofMillis(timeoutMs))
                    .block();

            long elapsedNanos = System.nanoTime() - startNanos;
            double latencyMs = elapsedNanos / 1_000_000.0;

            Double cpuPercent = null;
            Double memoryPercent = null;
            if (responseBody != null && !responseBody.trim().isEmpty()) {
                try {
                    JsonNode root = objectMapper.readTree(responseBody);
                    if (root.has("cpu")) cpuPercent = root.get("cpu").asDouble();
                    else if (root.has("cpu_percent")) cpuPercent = root.get("cpu_percent").asDouble();
                    else if (root.has("cpuUsage")) cpuPercent = root.get("cpuUsage").asDouble();

                    if (root.has("memory")) memoryPercent = root.get("memory").asDouble();
                    else if (root.has("memory_percent")) memoryPercent = root.get("memory_percent").asDouble();
                    else if (root.has("memoryUsage")) memoryPercent = root.get("memoryUsage").asDouble();
                } catch (Exception ignored) {
                    // Response is non-JSON or doesn't include metrics
                }
            }

            HealthCheckEntity check = HealthCheckEntity.builder()
                    .service(service)
                    .timestamp(startTime)
                    .statusCode(200)
                    .latencyMs(latencyMs)
                    .available(true)
                    .cpuUsagePercent(cpuPercent)
                    .memoryUsagePercent(memoryPercent)
                    .build();
            healthCheckRepository.save(check);

            return new ProbeResult(service.getId(), startTime, true, 200, latencyMs, cpuPercent, memoryPercent, null, false);

        } catch (Exception ex) {
            long elapsedNanos = System.nanoTime() - startNanos;
            double latencyMs = elapsedNanos / 1_000_000.0;
            Integer statusCode = null;
            boolean isTimeout = false;
            String errorMsg = ex.getMessage();

            Throwable root = ex;
            while (root.getCause() != null) {
                root = root.getCause();
            }

            if (ex instanceof WebClientResponseException wce) {
                statusCode = wce.getStatusCode().value();
                errorMsg = "HTTP " + statusCode + ": " + wce.getStatusText();
            } else if (root instanceof TimeoutException || ex.getMessage() != null && ex.getMessage().toLowerCase().contains("timeout")) {
                isTimeout = true;
                errorMsg = "Probe timed out after " + timeoutMs + "ms";
            }

            HealthCheckEntity check = HealthCheckEntity.builder()
                    .service(service)
                    .timestamp(startTime)
                    .statusCode(statusCode)
                    .latencyMs(latencyMs)
                    .available(false)
                    .errorMessage(errorMsg)
                    .build();
            healthCheckRepository.save(check);

            return new ProbeResult(service.getId(), startTime, false, statusCode, latencyMs, null, null, errorMsg, isTimeout);
        }
    }
}
