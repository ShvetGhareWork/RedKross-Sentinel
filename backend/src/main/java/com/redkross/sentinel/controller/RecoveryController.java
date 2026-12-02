package com.redkross.sentinel.controller;

import com.redkross.sentinel.dto.RecoveryLogResponse;
import com.redkross.sentinel.engine.SelfHealingEngine;
import com.redkross.sentinel.entity.UserEntity;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class RecoveryController {

    private final SelfHealingEngine selfHealingEngine;

    @PostMapping("/services/{id}/recover")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<RecoveryLogResponse> triggerManualRecovery(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserEntity user,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(selfHealingEngine.triggerManualRecovery(id, user, httpRequest));
    }

    @GetMapping("/recovery-logs")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR', 'VIEWER')")
    public ResponseEntity<Page<RecoveryLogResponse>> getRecoveryLogs(
            @RequestParam(required = false) UUID serviceId,
            @PageableDefault(size = 20, sort = "initiatedAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(selfHealingEngine.getRecoveryLogs(serviceId, pageable));
    }
}
