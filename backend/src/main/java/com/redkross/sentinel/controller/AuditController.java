package com.redkross.sentinel.controller;

import com.redkross.sentinel.dto.AuditLogDto;
import com.redkross.sentinel.entity.AuditLogEntity;
import com.redkross.sentinel.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/audit")
@RequiredArgsConstructor
public class AuditController {

    private final AuditLogRepository auditLogRepository;

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public ResponseEntity<Page<AuditLogDto>> getAuditLogs(
            @PageableDefault(size = 50, sort = "timestamp", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        Page<AuditLogDto> page = auditLogRepository.findAllByOrderByTimestampDesc(pageable)
                .map(this::mapToDto);
        return ResponseEntity.ok(page);
    }

    private AuditLogDto mapToDto(AuditLogEntity entity) {
        return AuditLogDto.builder()
                .id(entity.getId())
                .userId(entity.getUser() != null ? entity.getUser().getId() : null)
                .username(entity.getUsername())
                .action(entity.getAction())
                .resourceType(entity.getResourceType())
                .resourceId(entity.getResourceId())
                .timestamp(entity.getTimestamp())
                .ipAddress(entity.getIpAddress())
                .details(entity.getDetails())
                .build();
    }
}
