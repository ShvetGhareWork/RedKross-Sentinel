package com.redkross.sentinel.dto;

import com.redkross.sentinel.entity.ActionType;
import com.redkross.sentinel.entity.BackoffStrategy;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RecoveryPolicyDto {

    @Builder.Default
    private boolean enabled = true;

    @Builder.Default
    private ActionType actionType = ActionType.RESTART_CONTAINER;

    private String targetContainerName;

    @Min(value = 1, message = "Max attempts must be at least 1")
    @Max(value = 10, message = "Max attempts cannot exceed 10")
    @Builder.Default
    private int maxAttemptsPerWindow = 3;

    @Min(value = 1, message = "Window minutes must be at least 1")
    @Max(value = 60, message = "Window minutes cannot exceed 60")
    @Builder.Default
    private int windowMinutes = 15;

    @Min(value = 5, message = "Cooldown seconds must be at least 5")
    @Max(value = 600, message = "Cooldown seconds cannot exceed 600")
    @Builder.Default
    private int cooldownSeconds = 60;

    @Builder.Default
    private BackoffStrategy backoffStrategy = BackoffStrategy.EXPONENTIAL;
}
