package com.redkross.sentinel.repository;

import com.redkross.sentinel.entity.RecoveryPolicyEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface RecoveryPolicyRepository extends JpaRepository<RecoveryPolicyEntity, UUID> {
}
