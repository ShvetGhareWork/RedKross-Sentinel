package com.redkross.sentinel.security;

import com.redkross.sentinel.entity.UserEntity;
import com.redkross.sentinel.entity.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class JwtServiceTest {

    private JwtService jwtService;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "secretKey", "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970");
        ReflectionTestUtils.setField(jwtService, "jwtExpiration", 3600000L);
    }

    @Test
    @DisplayName("Should generate valid JWT and correctly extract claims")
    void testTokenGenerationAndExtraction() {
        jwtService.validateConfiguration();
        UserEntity user = UserEntity.builder()
                .id(UUID.randomUUID())
                .username("admin")
                .role(UserRole.ADMIN)
                .active(true)
                .build();

        String token = jwtService.generateToken(user);

        assertNotNull(token);
        assertEquals("admin", jwtService.extractUsername(token));
        assertEquals("ADMIN", jwtService.extractRole(token));
        assertTrue(jwtService.isTokenValid(token, "admin"));
        assertFalse(jwtService.isTokenValid(token, "otheruser"));
    }

    @Test
    @DisplayName("Should fail fast on startup if JWT_SECRET is missing or too short")
    void testFailFastOnInsecureSecret() {
        JwtService insecureService = new JwtService();
        ReflectionTestUtils.setField(insecureService, "secretKey", "short_insecure_key");
        IllegalStateException ex = assertThrows(IllegalStateException.class, insecureService::validateConfiguration);
        assertTrue(ex.getMessage().contains("JWT_SECRET environment variable is missing or less than 256 bits"));
    }
}
