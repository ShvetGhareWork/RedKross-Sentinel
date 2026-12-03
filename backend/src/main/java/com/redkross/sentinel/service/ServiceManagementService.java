package com.redkross.sentinel.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.redkross.sentinel.dto.CreateServiceRequest;
import com.redkross.sentinel.dto.RecoveryPolicyDto;
import com.redkross.sentinel.dto.ServiceResponse;
import com.redkross.sentinel.dto.UpdateServiceRequest;
import com.redkross.sentinel.entity.*;
import com.redkross.sentinel.repository.ServiceRepository;
import com.redkross.sentinel.security.SsrfProtectionValidator;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class ServiceManagementService {

    private final ServiceRepository serviceRepository;
    private final SsrfProtectionValidator ssrfValidator;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;

    @Transactional
    public ServiceResponse createService(CreateServiceRequest request, UserEntity user, HttpServletRequest httpRequest) {
        if (serviceRepository.existsByName(request.getName())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A service with name '" + request.getName() + "' already exists");
        }

        // 1. SSRF Pre-flight Validation
        ssrfValidator.validateEndpoint(request.getHealthEndpoint());

        // 2. Validate target container naming pattern if container restart recovery enabled
        if (request.getRecoveryPolicy() != null
                && request.getRecoveryPolicy().isEnabled()
                && (request.getRecoveryPolicy().getActionType() == null
                    || request.getRecoveryPolicy().getActionType() == ActionType.RESTART_CONTAINER)) {
            validateTargetContainer(request.getRecoveryPolicy().getTargetContainerName());
        }

        // 3. Build Service Entity
        ServiceEntity service = ServiceEntity.builder()
                .id(UUID.randomUUID())
                .name(request.getName().trim())
                .description(request.getDescription())
                .healthEndpoint(request.getHealthEndpoint().trim())
                .monitoringIntervalSeconds(request.getMonitoringIntervalSeconds())
                .expectedResponseTimeMs(request.getExpectedResponseTimeMs())
                .failureThreshold(request.getFailureThreshold())
                .consecutiveFailures(0)
                .status(ServiceStatus.HEALTHY)
                .dependencies(serializeDependencies(request.getDependencies()))
                .active(true)
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();

        // 4. Attach Recovery Policy
        RecoveryPolicyEntity policy = buildRecoveryPolicy(request.getRecoveryPolicy(), service);
        service.setRecoveryPolicy(policy);

        ServiceEntity saved = serviceRepository.save(service);

        auditService.logAction(user, "SERVICE_CREATED", "SERVICE", saved.getId().toString(),
                "Registered service: " + saved.getName(), httpRequest);

        return mapToResponse(saved);
    }

    @Transactional(readOnly = true)
    public Page<ServiceResponse> getAllServices(ServiceStatus statusFilter, Pageable pageable) {
        Page<ServiceEntity> page;
        if (statusFilter != null) {
            page = serviceRepository.findByActiveTrueAndStatus(statusFilter, pageable);
        } else {
            page = serviceRepository.findByActiveTrue(pageable);
        }
        return page.map(this::mapToResponse);
    }

    @Transactional(readOnly = true)
    public ServiceResponse getServiceById(UUID id) {
        ServiceEntity service = serviceRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found with id: " + id));
        return mapToResponse(service);
    }

    @Transactional
    public ServiceResponse updateService(UUID id, UpdateServiceRequest request, UserEntity user, HttpServletRequest httpRequest) {
        ServiceEntity service = serviceRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found with id: " + id));

        if (request.getName() != null && !request.getName().trim().equals(service.getName())) {
            if (serviceRepository.existsByName(request.getName().trim())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A service with name '" + request.getName() + "' already exists");
            }
            service.setName(request.getName().trim());
        }

        if (request.getDescription() != null) {
            service.setDescription(request.getDescription());
        }

        if (request.getHealthEndpoint() != null && !request.getHealthEndpoint().trim().equals(service.getHealthEndpoint())) {
            ssrfValidator.validateEndpoint(request.getHealthEndpoint());
            service.setHealthEndpoint(request.getHealthEndpoint().trim());
        }

        if (request.getMonitoringIntervalSeconds() != null) {
            service.setMonitoringIntervalSeconds(request.getMonitoringIntervalSeconds());
        }

        if (request.getExpectedResponseTimeMs() != null) {
            service.setExpectedResponseTimeMs(request.getExpectedResponseTimeMs());
        }

        if (request.getFailureThreshold() != null) {
            service.setFailureThreshold(request.getFailureThreshold());
        }

        if (request.getStatus() != null) {
            service.setStatus(request.getStatus());
        }

        if (request.getActive() != null) {
            service.setActive(request.getActive());
        }

        if (request.getDependencies() != null) {
            service.setDependencies(serializeDependencies(request.getDependencies()));
        }

        if (request.getRecoveryPolicy() != null) {
            RecoveryPolicyDto pDto = request.getRecoveryPolicy();
            if (pDto.isEnabled() && (pDto.getActionType() == null || pDto.getActionType() == ActionType.RESTART_CONTAINER)) {
                validateTargetContainer(pDto.getTargetContainerName());
            }
            RecoveryPolicyEntity policy = service.getRecoveryPolicy();
            if (policy == null) {
                policy = buildRecoveryPolicy(pDto, service);
                service.setRecoveryPolicy(policy);
            } else {
                policy.setEnabled(pDto.isEnabled());
                if (pDto.getActionType() != null) policy.setActionType(pDto.getActionType());
                if (pDto.getTargetContainerName() != null) policy.setTargetContainerName(pDto.getTargetContainerName());
                policy.setMaxAttemptsPerWindow(pDto.getMaxAttemptsPerWindow());
                policy.setWindowMinutes(pDto.getWindowMinutes());
                policy.setCooldownSeconds(pDto.getCooldownSeconds());
                if (pDto.getBackoffStrategy() != null) policy.setBackoffStrategy(pDto.getBackoffStrategy());
            }
        }

        service.setUpdatedAt(Instant.now());
        ServiceEntity updated = serviceRepository.save(service);

        auditService.logAction(user, "SERVICE_UPDATED", "SERVICE", updated.getId().toString(),
                "Updated configuration for: " + updated.getName(), httpRequest);

        return mapToResponse(updated);
    }

    @Transactional
    public void deleteService(UUID id, UserEntity user, HttpServletRequest httpRequest) {
        ServiceEntity service = serviceRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found with id: " + id));

        String name = service.getName();
        serviceRepository.delete(service);

        auditService.logAction(user, "SERVICE_DELETED", "SERVICE", id.toString(),
                "Deregistered service: " + name, httpRequest);
    }

    @Transactional
    public ServiceResponse setMaintenanceMode(UUID id, boolean enableMaintenance, UserEntity user, HttpServletRequest httpRequest) {
        ServiceEntity service = serviceRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Service not found with id: " + id));

        ServiceStatus oldStatus = service.getStatus();
        if (enableMaintenance) {
            service.setStatus(ServiceStatus.MAINTENANCE);
        } else {
            service.setStatus(ServiceStatus.HEALTHY);
            service.setConsecutiveFailures(0);
        }
        service.setUpdatedAt(Instant.now());
        ServiceEntity saved = serviceRepository.save(service);

        auditService.logAction(user, "SERVICE_MAINTENANCE_TOGGLED", "SERVICE", id.toString(),
                "Maintenance mode changed from " + oldStatus + " to " + service.getStatus(), httpRequest);

        return mapToResponse(saved);
    }

    private void validateTargetContainer(String containerName) {
        if (containerName == null || !containerName.matches("^demo-[a-z0-9_-]+$")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Target container name must follow the strictly authorized pattern: ^demo-[a-z0-9_-]+$");
        }
    }

    private RecoveryPolicyEntity buildRecoveryPolicy(RecoveryPolicyDto dto, ServiceEntity service) {
        if (dto == null) {
            dto = RecoveryPolicyDto.builder().build();
        }
        return RecoveryPolicyEntity.builder()
                .service(service)
                .serviceId(service.getId())
                .enabled(dto.isEnabled())
                .actionType(dto.getActionType() != null ? dto.getActionType() : ActionType.RESTART_CONTAINER)
                .targetContainerName(dto.getTargetContainerName())
                .maxAttemptsPerWindow(dto.getMaxAttemptsPerWindow() > 0 ? dto.getMaxAttemptsPerWindow() : 3)
                .windowMinutes(dto.getWindowMinutes() > 0 ? dto.getWindowMinutes() : 15)
                .cooldownSeconds(dto.getCooldownSeconds() > 0 ? dto.getCooldownSeconds() : 60)
                .backoffStrategy(dto.getBackoffStrategy() != null ? dto.getBackoffStrategy() : BackoffStrategy.EXPONENTIAL)
                .build();
    }

    public ServiceResponse mapToResponse(ServiceEntity entity) {
        RecoveryPolicyDto policyDto = null;
        if (entity.getRecoveryPolicy() != null) {
            RecoveryPolicyEntity p = entity.getRecoveryPolicy();
            policyDto = RecoveryPolicyDto.builder()
                    .enabled(p.isEnabled())
                    .actionType(p.getActionType())
                    .targetContainerName(p.getTargetContainerName())
                    .maxAttemptsPerWindow(p.getMaxAttemptsPerWindow())
                    .windowMinutes(p.getWindowMinutes())
                    .cooldownSeconds(p.getCooldownSeconds())
                    .backoffStrategy(p.getBackoffStrategy())
                    .build();
        }

        return ServiceResponse.builder()
                .id(entity.getId())
                .name(entity.getName())
                .description(entity.getDescription())
                .healthEndpoint(entity.getHealthEndpoint())
                .monitoringIntervalSeconds(entity.getMonitoringIntervalSeconds())
                .expectedResponseTimeMs(entity.getExpectedResponseTimeMs())
                .failureThreshold(entity.getFailureThreshold())
                .consecutiveFailures(entity.getConsecutiveFailures())
                .status(entity.getStatus())
                .dependencies(deserializeDependencies(entity.getDependencies()))
                .active(entity.isActive())
                .recoveryPolicy(policyDto)
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private String serializeDependencies(List<UUID> deps) {
        if (deps == null || deps.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(deps);
        } catch (Exception e) {
            log.error("Failed to serialize dependencies", e);
            return "[]";
        }
    }

    private List<UUID> deserializeDependencies(String json) {
        if (json == null || json.trim().isEmpty() || json.equals("[]")) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<UUID>>() {});
        } catch (Exception e) {
            log.error("Failed to deserialize dependencies", e);
            return Collections.emptyList();
        }
    }
}
