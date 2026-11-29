package com.redkross.sentinel.controller;

import com.redkross.sentinel.dto.CreateServiceRequest;
import com.redkross.sentinel.dto.ServiceResponse;
import com.redkross.sentinel.dto.UpdateServiceRequest;
import com.redkross.sentinel.entity.ServiceStatus;
import com.redkross.sentinel.entity.UserEntity;
import com.redkross.sentinel.service.ServiceManagementService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/services")
@RequiredArgsConstructor
public class ServiceController {

    private final ServiceManagementService serviceManagementService;

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ServiceResponse> createService(
            @Valid @RequestBody CreateServiceRequest request,
            @AuthenticationPrincipal UserEntity user,
            HttpServletRequest httpRequest
    ) {
        ServiceResponse response = serviceManagementService.createService(request, user, httpRequest);
        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR', 'VIEWER')")
    public ResponseEntity<Page<ServiceResponse>> getAllServices(
            @RequestParam(required = false) ServiceStatus status,
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        Page<ServiceResponse> page = serviceManagementService.getAllServices(status, pageable);
        return ResponseEntity.ok(page);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR', 'VIEWER')")
    public ResponseEntity<ServiceResponse> getServiceById(@PathVariable UUID id) {
        return ResponseEntity.ok(serviceManagementService.getServiceById(id));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<ServiceResponse> updateService(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateServiceRequest request,
            @AuthenticationPrincipal UserEntity user,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(serviceManagementService.updateService(id, request, user, httpRequest));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> deleteService(
            @PathVariable UUID id,
            @AuthenticationPrincipal UserEntity user,
            HttpServletRequest httpRequest
    ) {
        serviceManagementService.deleteService(id, user, httpRequest);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/maintenance")
    @PreAuthorize("hasAnyRole('ADMIN', 'OPERATOR')")
    public ResponseEntity<ServiceResponse> toggleMaintenance(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "true") boolean enabled,
            @AuthenticationPrincipal UserEntity user,
            HttpServletRequest httpRequest
    ) {
        return ResponseEntity.ok(serviceManagementService.setMaintenanceMode(id, enabled, user, httpRequest));
    }
}
