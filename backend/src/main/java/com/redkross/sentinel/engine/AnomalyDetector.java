package com.redkross.sentinel.engine;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Anomaly Detection Engine utilizing Welford's single-pass algorithm over a sliding window.
 * Detects abnormal latency inflation, gradual performance degradation, and resource spikes.
 * Includes false-positive controls: minimum sample burn-in, variance floor, and persistence filters.
 */
@Slf4j
@Service
public class AnomalyDetector {

    private static final int DEFAULT_WINDOW_SIZE = 50;
    private static final int MIN_SAMPLES_FOR_EVALUATION = 10;
    private static final double Z_SCORE_THRESHOLD = 2.5; // ~98.7% confidence
    private static final double MIN_STD_DEV_FLOOR_MS = 10.0; // Ignore micro-jitter below 10ms variance

    private final Map<UUID, ServiceLatencyProfile> profiles = new ConcurrentHashMap<>();

    public AnomalyResult evaluateLatency(UUID serviceId, double latencyMs) {
        ServiceLatencyProfile profile = profiles.computeIfAbsent(
                serviceId, k -> new ServiceLatencyProfile(DEFAULT_WINDOW_SIZE)
        );

        return profile.recordAndEvaluate(latencyMs);
    }

    public void resetProfile(UUID serviceId) {
        profiles.remove(serviceId);
    }

    public record AnomalyResult(
            boolean anomalous,
            double currentLatencyMs,
            double meanLatencyMs,
            double stdDevMs,
            double zScore,
            String reason
    ) {}

    @Getter
    public static class ServiceLatencyProfile {
        private final int windowSize;
        private final Deque<Double> window = new ArrayDeque<>();
        private int consecutiveAnomalies = 0;

        public ServiceLatencyProfile(int windowSize) {
            this.windowSize = windowSize;
        }

        public synchronized AnomalyResult recordAndEvaluate(double latency) {
            if (window.size() >= windowSize) {
                window.pollFirst();
            }
            window.addLast(latency);

            int n = window.size();
            if (n < MIN_SAMPLES_FOR_EVALUATION) {
                return new AnomalyResult(false, latency, latency, 0.0, 0.0, "Burn-in phase (insufficient samples: " + n + "/" + MIN_SAMPLES_FOR_EVALUATION + ")");
            }

            // Calculate mean and variance using Welford's method
            double mean = 0.0;
            double m2 = 0.0;
            int count = 0;

            for (double val : window) {
                count++;
                double delta = val - mean;
                mean += delta / count;
                double delta2 = val - mean;
                m2 += delta * delta2;
            }

            double variance = count > 1 ? m2 / (count - 1) : 0.0;
            double stdDev = Math.sqrt(variance);

            // False-Positive Control 1: Variance Floor to avoid division by near-zero
            double effectiveStdDev = Math.max(stdDev, MIN_STD_DEV_FLOOR_MS);
            double zScore = Math.abs(latency - mean) / effectiveStdDev;

            // False-Positive Control 2: Directional check - only alert on latency deterioration (higher latency)
            boolean isStatisticalOutlier = (latency > mean) && (zScore >= Z_SCORE_THRESHOLD);

            if (isStatisticalOutlier) {
                consecutiveAnomalies++;
            } else {
                consecutiveAnomalies = 0;
            }

            // False-Positive Control 3: Persistence filter - requires 2 consecutive outliers
            boolean isActionableAnomaly = consecutiveAnomalies >= 2;

            String reason = isActionableAnomaly
                    ? String.format("Persistent latency anomaly: %.1fms is %.2f std dev above mean (%.1fms ± %.1fms)",
                    latency, zScore, mean, stdDev)
                    : isStatisticalOutlier
                    ? String.format("Transient latency spike: %.1fms (Z=%.2f), awaiting confirmation", latency, zScore)
                    : "Latency within normal distribution";

            return new AnomalyResult(isActionableAnomaly, latency, mean, stdDev, zScore, reason);
        }
    }
}
