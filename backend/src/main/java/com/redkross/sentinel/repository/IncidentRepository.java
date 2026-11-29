package com.redkross.sentinel.repository;

import com.redkross.sentinel.entity.IncidentEntity;
import com.redkross.sentinel.entity.IncidentStatus;
import com.redkross.sentinel.entity.ServiceEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface IncidentRepository extends JpaRepository<IncidentEntity, UUID> {
    Optional<IncidentEntity> findFirstByServiceAndStatusNotOrderByDetectionTimeDesc(
            ServiceEntity service, IncidentStatus resolvedStatus);
    List<IncidentEntity> findByStatusNotOrderByDetectionTimeDesc(IncidentStatus resolvedStatus);
    Page<IncidentEntity> findAllByOrderByDetectionTimeDesc(Pageable pageable);
    Page<IncidentEntity> findByStatusOrderByDetectionTimeDesc(IncidentStatus status, Pageable pageable);
    long countByStatusNot(IncidentStatus status);
}
