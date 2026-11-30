package com.redkross.sentinel.controller;

import com.redkross.sentinel.dto.IncidentResponse;
import com.redkross.sentinel.entity.IncidentStatus;
import com.redkross.sentinel.entity.UserEntity;
import com.redkross.sentinel.service.IncidentService;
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
@RequestMapping("/api/v1/incidents")
@RequiredArgsConstructor
public class IncidentController {

    private final IncidentService incidentService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR', 'VIEWER')")
    public ResponseEntity<Page<IncidentResponse>> getIncidents(
            @RequestParam(required = false) IncidentStatus status,
            @PageableDefault(size = 20, sort = "detectionTime", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(incidentService.getIncidents(status, pageable));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR', 'VIEWER')")
    public ResponseEntity<IncidentResponse> getIncidentById(@PathVariable UUID id) {
        return ResponseEntity.ok(incidentService.getIncidentById(id));
    }

    @PostMapping("/{id}/acknowledge")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<IncidentResponse> acknowledgeIncident(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserEntity user,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(incidentService.acknowledgeIncident(id, user, httpRequest));
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<IncidentResponse> resolveIncident(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserEntity user,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(incidentService.resolveIncidentManually(id, user, httpRequest));
    }
}
