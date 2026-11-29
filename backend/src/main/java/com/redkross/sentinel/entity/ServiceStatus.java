package com.redkross.sentinel.entity;

public enum ServiceStatus {
    HEALTHY,
    DEGRADED,
    UNAVAILABLE,
    RECOVERING,
    MAINTENANCE,
    ESCALATED
}
