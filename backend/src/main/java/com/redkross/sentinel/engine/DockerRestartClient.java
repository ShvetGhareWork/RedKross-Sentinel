package com.redkross.sentinel.engine;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Communicates with the isolated docker-socket-proxy over HTTP to restart
 * strictly whitelisted demonstration containers. Never mounts /var/run/docker.sock directly
 * and prohibits arbitrary command execution.
 */
@Slf4j
@Service
public class DockerRestartClient {

    private static final Pattern AUTHORIZED_CONTAINER_PATTERN = Pattern.compile("^demo-[a-z0-9_-]+$");

    private final WebClient webClient;
    private final String dockerProxyUrl;

    public DockerRestartClient(
            WebClient.Builder webClientBuilder,
            @Value("${sentinel.docker.proxy-url:http://localhost:2375}") String dockerProxyUrl
    ) {
        this.dockerProxyUrl = dockerProxyUrl.endsWith("/")
                ? dockerProxyUrl.substring(0, dockerProxyUrl.length() - 1)
                : dockerProxyUrl;
        this.webClient = webClientBuilder.baseUrl(this.dockerProxyUrl).build();
    }

    public void validateContainerName(String containerName) {
        if (containerName == null || !AUTHORIZED_CONTAINER_PATTERN.matcher(containerName).matches()) {
            throw new IllegalArgumentException(
                    "Unauthorized container target '" + containerName + "'. Only containers matching ^demo-[a-z0-9_-]+$ are permitted."
            );
        }
    }

    public void restartContainer(String containerName) {
        validateContainerName(containerName);

        log.info("Dispatching controlled restart to docker-socket-proxy ({}) for container '{}'", dockerProxyUrl, containerName);

        try {
            webClient.post()
                    .uri("/containers/{name}/restart?t=2", containerName)
                    .retrieve()
                    .toBodilessEntity()
                    .timeout(Duration.ofSeconds(15))
                    .block();

            log.info("Successfully restarted container '{}'", containerName);
        } catch (WebClientResponseException ex) {
            String msg = String.format("Docker proxy rejected restart for '%s': HTTP %d %s",
                    containerName, ex.getStatusCode().value(), ex.getResponseBodyAsString());
            log.error(msg);
            throw new IllegalStateException(msg, ex);
        } catch (Exception ex) {
            String msg = String.format("Failed to restart container '%s' via docker proxy: %s",
                    containerName, ex.getMessage());
            log.error(msg, ex);
            throw new IllegalStateException(msg, ex);
        }
    }
}
