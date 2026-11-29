package com.redkross.sentinel.entity;

import jakarta.persistence.*;
import lombok.*;

import java.util.UUID;

@Entity
@Table(name = "recovery_policies")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RecoveryPolicyEntity {

    @Id
    @Column(name = "service_id")
    private UUID serviceId;

    @OneToOne(fetch = FetchType.LAZY)
    @MapsId
    @JoinColumn(name = "service_id")
    private ServiceEntity service;

    @Column(nullable = false)
    @Builder.Default
    private boolean enabled = true;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 50)
    @Builder.Default
    private ActionType actionType = ActionType.RESTART_CONTAINER;

    @Column(name = "target_container_name", length = 100)
    private String targetContainerName;

    @Column(name = "max_attempts_per_window", nullable = false)
    @Builder.Default
    private int maxAttemptsPerWindow = 3;

    @Column(name = "window_minutes", nullable = false)
    @Builder.Default
    private int windowMinutes = 15;

    @Column(name = "cooldown_seconds", nullable = false)
    @Builder.Default
    private int cooldownSeconds = 60;

    @Enumerated(EnumType.STRING)
    @Column(name = "backoff_strategy", nullable = false, length = 20)
    @Builder.Default
    private BackoffStrategy backoffStrategy = BackoffStrategy.EXPONENTIAL;
}
