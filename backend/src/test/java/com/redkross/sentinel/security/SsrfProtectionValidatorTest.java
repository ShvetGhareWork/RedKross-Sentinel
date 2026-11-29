package com.redkross.sentinel.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SsrfProtectionValidatorTest {

    private SsrfProtectionValidator validator;

    @BeforeEach
    void setUp() {
        // Allow Docker internal subnet 172.28.0.0/16
        validator = new SsrfProtectionValidator("172.28.0.0/16");
    }

    @Test
    @DisplayName("Should block AWS/Cloud metadata IP 169.254.169.254")
    void testBlockCloudMetadata() {
        SsrfException exception = assertThrows(SsrfException.class, () ->
                validator.validateEndpoint("http://169.254.169.254/latest/meta-data/")
        );
        assertTrue(exception.getMessage().contains("prohibited"));
    }

    @Test
    @DisplayName("Should block loopback address 127.0.0.1")
    void testBlockLoopbackIp() {
        SsrfException exception = assertThrows(SsrfException.class, () ->
                validator.validateEndpoint("http://127.0.0.1:8080/health")
        );
        assertTrue(exception.getMessage().contains("loopback"));
    }

    @Test
    @DisplayName("Should block loopback hostname localhost")
    void testBlockLocalhost() {
        SsrfException exception = assertThrows(SsrfException.class, () ->
                validator.validateEndpoint("http://localhost:8080/actuator/health")
        );
        assertTrue(exception.getMessage().contains("loopback"));
    }

    @Test
    @DisplayName("Should block non-whitelisted private IP 10.0.0.5")
    void testBlockPrivateIpClassA() {
        SsrfException exception = assertThrows(SsrfException.class, () ->
                validator.validateEndpoint("http://10.0.0.5:8080/health")
        );
        assertTrue(exception.getMessage().contains("internal/private network IP"));
    }

    @Test
    @DisplayName("Should block non-whitelisted private IP 192.168.1.100")
    void testBlockPrivateIpClassC() {
        SsrfException exception = assertThrows(SsrfException.class, () ->
                validator.validateEndpoint("http://192.168.1.100:3000/status")
        );
        assertTrue(exception.getMessage().contains("internal/private network IP"));
    }

    @Test
    @DisplayName("Should block non-whitelisted IP in other 172.x subnets (e.g. 172.16.0.5)")
    void testBlockOther172Subnet() {
        SsrfException exception = assertThrows(SsrfException.class, () ->
                validator.validateEndpoint("http://172.16.0.5:8080/health")
        );
        assertTrue(exception.getMessage().contains("internal/private network IP"));
    }

    @Test
    @DisplayName("Should block disallowed schemes like file:// and ftp://")
    void testBlockDisallowedSchemes() {
        assertThrows(SsrfException.class, () ->
                validator.validateEndpoint("file:///etc/passwd")
        );
        assertThrows(SsrfException.class, () ->
                validator.validateEndpoint("ftp://172.28.0.5/health")
        );
    }

    @Test
    @DisplayName("Should permit explicitly whitelisted Docker demo subnet 172.28.0.5")
    void testAllowWhitelistedSubnet() {
        assertDoesNotThrow(() ->
                validator.validateEndpoint("http://172.28.0.5:8080/health")
        );
    }
}
