package com.redkross.sentinel.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditLogDto {
    private Long id;
    private UUID userId;
    private String username;
    private String action;
    private String resourceType;
    private String resourceId;
    private Instant timestamp;
    private String ipAddress;
    private String details;
}
