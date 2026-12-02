package com.redkross.sentinel.engine;

import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RScoredSortedSet;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding-window anti-flapping circuit breaker.
 * Caps automated recovery attempts within a configurable time window to prevent
 * infinite restart loops and host resource exhaustion.
 */
@Slf4j
@Service
public class FlapCircuitBreaker {

    @Autowired(required = false)
    private RedissonClient redissonClient;

    // Fallback in-memory sliding window when Redis is unavailable (e.g., standalone unit tests)
    private final Map<UUID, Deque<Long>> localWindows = new ConcurrentHashMap<>();

    public boolean tryAcquireAttempt(UUID serviceId, int maxAttempts, int windowMinutes) {
        long now = System.currentTimeMillis();
        long cutoff = now - (windowMinutes * 60_000L);

        if (redissonClient != null) {
            RScoredSortedSet<String> set = redissonClient.getScoredSortedSet("flap:" + serviceId);
            set.removeRangeByScore(Double.NEGATIVE_INFINITY, true, (double) cutoff, false);
            int recentCount = set.count((double) cutoff, true, (double) now, true);

            if (recentCount >= maxAttempts) {
                log.warn("CIRCUIT BREAKER OPEN for service {}: {}/{} attempts in last {} minutes",
                        serviceId, recentCount, maxAttempts, windowMinutes);
                return false;
            }

            set.add((double) now, UUID.randomUUID().toString());
            set.expire(Duration.ofMinutes(windowMinutes + 5L));
            return true;
        }

        Deque<Long> window = localWindows.computeIfAbsent(serviceId, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < cutoff) {
                window.pollFirst();
            }
            if (window.size() >= maxAttempts) {
                log.warn("CIRCUIT BREAKER OPEN (local) for service {}: {}/{} attempts in last {} minutes",
                        serviceId, window.size(), maxAttempts, windowMinutes);
                return false;
            }
            window.addLast(now);
            return true;
        }
    }

    public int getRecentAttemptCount(UUID serviceId, int windowMinutes) {
        long now = System.currentTimeMillis();
        long cutoff = now - (windowMinutes * 60_000L);

        if (redissonClient != null) {
            RScoredSortedSet<String> set = redissonClient.getScoredSortedSet("flap:" + serviceId);
            set.removeRangeByScore(Double.NEGATIVE_INFINITY, true, (double) cutoff, false);
            return set.count((double) cutoff, true, (double) now, true);
        }

        Deque<Long> window = localWindows.get(serviceId);
        if (window == null) {
            return 0;
        }
        synchronized (window) {
            while (!window.isEmpty() && window.peekFirst() < cutoff) {
                window.pollFirst();
            }
            return window.size();
        }
    }

    public void reset(UUID serviceId) {
        if (redissonClient != null) {
            redissonClient.getScoredSortedSet("flap:" + serviceId).delete();
        }
        localWindows.remove(serviceId);
    }
}
