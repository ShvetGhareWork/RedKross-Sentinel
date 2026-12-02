package com.redkross.sentinel.engine;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import static org.junit.jupiter.api.Assertions.*;

class DockerRestartClientTest {

    private DockerRestartClient client;

    @BeforeEach
    void setUp() {
        client = new DockerRestartClient(WebClient.builder(), "http://localhost:2375");
    }

    @Test
    @DisplayName("Should allow strictly whitelisted demo-* container names")
    void testValidDemoContainerNames() {
        assertDoesNotThrow(() -> client.validateContainerName("demo-healthy"));
        assertDoesNotThrow(() -> client.validateContainerName("demo-flaky"));
        assertDoesNotThrow(() -> client.validateContainerName("demo-crash"));
        assertDoesNotThrow(() -> client.validateContainerName("demo-payment_v2"));
    }

    @Test
    @DisplayName("Should reject unauthorized or system container names")
    void testRejectUnauthorizedContainerNames() {
        assertThrows(IllegalArgumentException.class, () -> client.validateContainerName("sentinel-backend"));
        assertThrows(IllegalArgumentException.class, () -> client.validateContainerName("sentinel-postgres"));
        assertThrows(IllegalArgumentException.class, () -> client.validateContainerName("../etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> client.validateContainerName("demo-app; rm -rf /"));
        assertThrows(IllegalArgumentException.class, () -> client.validateContainerName(""));
        assertThrows(IllegalArgumentException.class, () -> client.validateContainerName(null));
    }
}
