package com.redkross.sentinel.repository;

import com.redkross.sentinel.entity.ServiceEntity;
import com.redkross.sentinel.entity.ServiceStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ServiceRepository extends JpaRepository<ServiceEntity, UUID> {
    Optional<ServiceEntity> findByName(String name);
    boolean existsByName(String name);
    List<ServiceEntity> findByActiveTrue();
    Page<ServiceEntity> findByActiveTrue(Pageable pageable);
    Page<ServiceEntity> findByActiveTrueAndStatus(ServiceStatus status, Pageable pageable);
    long countByStatusAndActiveTrue(ServiceStatus status);
}
