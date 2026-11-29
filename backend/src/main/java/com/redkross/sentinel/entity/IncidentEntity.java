package com.redkross.sentinel.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "incidents")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IncidentEntity {

    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "service_id", nullable = false)
    private ServiceEntity service;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private IncidentSeverity severity = IncidentSeverity.HIGH;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private IncidentStatus status = IncidentStatus.TRIGGERED;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;

    @Column(name = "consecutive_failures_at_trigger", nullable = false)
    @Builder.Default
    private int consecutiveFailuresAtTrigger = 0;

    @Column(name = "detection_time", nullable = false)
    @Builder.Default
    private Instant detectionTime = Instant.now();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "acknowledged_by")
    private UserEntity acknowledgedBy;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    @Column(name = "resolution_time")
    private Instant resolutionTime;

    @Column(name = "downtime_seconds")
    @Builder.Default
    private Long downtimeSeconds = 0L;

    @Column(name = "recovery_attempts", nullable = false)
    @Builder.Default
    private int recoveryAttempts = 0;

    @PrePersist
    public void prePersist() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (detectionTime == null) {
            detectionTime = Instant.now();
        }
    }
}
