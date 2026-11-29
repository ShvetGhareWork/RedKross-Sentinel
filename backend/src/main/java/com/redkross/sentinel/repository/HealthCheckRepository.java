package com.redkross.sentinel.repository;

import com.redkross.sentinel.entity.HealthCheckEntity;
import com.redkross.sentinel.entity.ServiceEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

@Repository
public interface HealthCheckRepository extends JpaRepository<HealthCheckEntity, Long> {
    List<HealthCheckEntity> findTop50ByServiceOrderByTimestampDesc(ServiceEntity service);
    Page<HealthCheckEntity> findByServiceOrderByTimestampDesc(ServiceEntity service, Pageable pageable);
    Page<HealthCheckEntity> findByServiceAndTimestampBetweenOrderByTimestampDesc(
            ServiceEntity service, Instant start, Instant end, Pageable pageable);
}
