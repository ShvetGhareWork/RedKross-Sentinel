package com.redkross.sentinel.engine;

import com.redkross.sentinel.entity.ServiceEntity;
import com.redkross.sentinel.entity.ServiceStatus;
import com.redkross.sentinel.repository.ServiceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MonitoringSchedulerConcurrencyTest {

    @Mock
    private ServiceRepository serviceRepository;

    @Mock
    private HealthProber healthProber;

    @Mock
    private StatusClassifier statusClassifier;

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock rLock;

    private MonitoringScheduler scheduler;
    private ServiceEntity service;

    @BeforeEach
    void setUp() {
        scheduler = new MonitoringScheduler(serviceRepository, healthProber, statusClassifier);
        org.springframework.test.util.ReflectionTestUtils.setField(scheduler, "redissonClient", redissonClient);

        service = ServiceEntity.builder()
                .id(UUID.randomUUID())
                .name("Demo Microservice")
                .monitoringIntervalSeconds(10)
                .status(ServiceStatus.HEALTHY)
                .build();
    }

    @Test
    @DisplayName("Should execute probe when Redisson distributed lock is successfully acquired")
    void testExecuteProbeWithLockAcquired() throws InterruptedException {
        when(redissonClient.getLock("lock:monitor:" + service.getId())).thenReturn(rLock);
        when(rLock.tryLock(anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        scheduler.executeGuardedProbe(service);

        verify(healthProber).probe(service);
        verify(statusClassifier).classifyAndTransition(eq(service), any());
        verify(rLock).unlock();
    }

    @Test
    @DisplayName("Should suppress probe when lock is held by another worker instance (DUPLICATE_PROBE_SUPPRESSED)")
    void testSuppressProbeWhenLockBusy() throws InterruptedException {
        when(redissonClient.getLock("lock:monitor:" + service.getId())).thenReturn(rLock);
        // Another worker instance holds the lock
        when(rLock.tryLock(anyLong(), anyLong(), any(TimeUnit.class))).thenReturn(false);

        scheduler.executeGuardedProbe(service);

        // Verification: Prober and Classifier must NOT be called
        verifyNoInteractions(healthProber);
        verifyNoInteractions(statusClassifier);
        verify(rLock, never()).unlock();
    }
}
