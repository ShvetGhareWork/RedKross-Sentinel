package com.redkross.sentinel.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.redkross.sentinel.dto.CreateServiceRequest;
import com.redkross.sentinel.dto.RecoveryPolicyDto;
import com.redkross.sentinel.dto.ServiceResponse;
import com.redkross.sentinel.entity.*;
import com.redkross.sentinel.repository.ServiceRepository;
import com.redkross.sentinel.security.SsrfException;
import com.redkross.sentinel.security.SsrfProtectionValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ServiceManagementServiceTest {

    @Mock
    private ServiceRepository serviceRepository;

    @Mock
    private SsrfProtectionValidator ssrfValidator;

    @Mock
    private AuditService auditService;

    private ServiceManagementService service;
    private UserEntity adminUser;

    @BeforeEach
    void setUp() {
        service = new ServiceManagementService(serviceRepository, ssrfValidator, auditService, new ObjectMapper());
        adminUser = UserEntity.builder()
                .id(UUID.randomUUID())
                .username("admin")
                .role(UserRole.ADMIN)
                .build();
    }

    @Test
    @DisplayName("Should successfully create a service with valid recovery configuration")
    void testCreateServiceSuccess() {
        CreateServiceRequest request = CreateServiceRequest.builder()
                .name("Order Service")
                .description("Handles payment & checkout")
                .healthEndpoint("http://172.28.0.5:8080/health")
                .monitoringIntervalSeconds(10)
                .expectedResponseTimeMs(300)
                .failureThreshold(3)
                .recoveryPolicy(RecoveryPolicyDto.builder()
                        .enabled(true)
                        .targetContainerName("demo-order-service")
                        .maxAttemptsPerWindow(3)
                        .windowMinutes(15)
                        .cooldownSeconds(60)
                        .build())
                .build();

        when(serviceRepository.existsByName("Order Service")).thenReturn(false);
        when(serviceRepository.save(any(ServiceEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ServiceResponse response = service.createService(request, adminUser, null);

        assertNotNull(response);
        assertEquals("Order Service", response.getName());
        assertEquals(ServiceStatus.HEALTHY, response.getStatus());
        assertNotNull(response.getRecoveryPolicy());
        assertEquals("demo-order-service", response.getRecoveryPolicy().getTargetContainerName());
        verify(ssrfValidator).validateEndpoint("http://172.28.0.5:8080/health");
        verify(auditService).logAction(eq(adminUser), eq("SERVICE_CREATED"), eq("SERVICE"), anyString(), anyString(), isNull());
    }

    @Test
    @DisplayName("Should reject service creation when SSRF validator fails")
    void testCreateServiceSsrfRejection() {
        CreateServiceRequest request = CreateServiceRequest.builder()
                .name("Malicious Probe")
                .healthEndpoint("http://169.254.169.254/latest/meta-data/")
                .build();

        when(serviceRepository.existsByName("Malicious Probe")).thenReturn(false);
        doThrow(new SsrfException("Cloud metadata prohibited")).when(ssrfValidator).validateEndpoint(anyString());

        assertThrows(SsrfException.class, () -> service.createService(request, adminUser, null));
        verify(serviceRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should reject service creation when target container violates authorized naming pattern")
    void testCreateServiceInvalidContainerName() {
        CreateServiceRequest request = CreateServiceRequest.builder()
                .name("Invalid Target Service")
                .healthEndpoint("http://172.28.0.5:8080/health")
                .recoveryPolicy(RecoveryPolicyDto.builder()
                        .enabled(true)
                        .targetContainerName("unauthorized-container-root")
                        .build())
                .build();

        when(serviceRepository.existsByName("Invalid Target Service")).thenReturn(false);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () ->
                service.createService(request, adminUser, null)
        );
        assertTrue(ex.getReason().contains("strictly authorized pattern"));
    }
}
