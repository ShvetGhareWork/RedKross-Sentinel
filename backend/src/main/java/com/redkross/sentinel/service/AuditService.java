package com.redkross.sentinel.service;

import com.redkross.sentinel.entity.AuditLogEntity;
import com.redkross.sentinel.entity.UserEntity;
import com.redkross.sentinel.repository.AuditLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogRepository auditLogRepository;

    public void logAction(UserEntity user, String action, String resourceType, String resourceId, String details, HttpServletRequest request) {
        try {
            String ipAddress = null;
            if (request != null) {
                ipAddress = request.getHeader("X-Forwarded-For");
                if (ipAddress == null || ipAddress.isEmpty()) {
                    ipAddress = request.getRemoteAddr();
                }
            }

            AuditLogEntity auditLog = AuditLogEntity.builder()
                    .user(user)
                    .username(user != null ? user.getUsername() : "ANONYMOUS")
                    .action(action)
                    .resourceType(resourceType)
                    .resourceId(resourceId)
                    .ipAddress(ipAddress)
                    .details(details != null ? details : "{}")
                    .timestamp(Instant.now())
                    .build();

            auditLogRepository.save(auditLog);
        } catch (Exception e) {
            log.error("Failed to record audit log: {}", e.getMessage(), e);
        }
    }
}
