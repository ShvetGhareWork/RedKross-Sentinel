package com.redkross.sentinel.repository;

import com.redkross.sentinel.entity.RecoveryLogEntity;
import com.redkross.sentinel.entity.ServiceEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface RecoveryLogRepository extends JpaRepository<RecoveryLogEntity, UUID> {
    Page<RecoveryLogEntity> findAllByOrderByInitiatedAtDesc(Pageable pageable);
    Page<RecoveryLogEntity> findByServiceOrderByInitiatedAtDesc(ServiceEntity service, Pageable pageable);
}
