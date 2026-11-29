-- V1__initial_schema.sql: Initial Core Tables for RedKross Sentinel

-- 1. Users & RBAC
CREATE TABLE IF NOT EXISTS users (
    id UUID PRIMARY KEY,
    username VARCHAR(50) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('ADMIN', 'OPERATOR', 'VIEWER')),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 2. Services Registry
CREATE TABLE IF NOT EXISTS services (
    id UUID PRIMARY KEY,
    name VARCHAR(100) UNIQUE NOT NULL,
    description TEXT,
    health_endpoint VARCHAR(512) NOT NULL,
    monitoring_interval_seconds INT NOT NULL DEFAULT 10 CHECK (monitoring_interval_seconds BETWEEN 1 AND 300),
    expected_response_time_ms INT NOT NULL DEFAULT 500,
    failure_threshold INT NOT NULL DEFAULT 3 CHECK (failure_threshold > 0),
    consecutive_failures INT NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL DEFAULT 'HEALTHY'
        CHECK (status IN ('HEALTHY', 'DEGRADED', 'UNAVAILABLE', 'RECOVERING', 'MAINTENANCE', 'ESCALATED')),
    dependencies TEXT DEFAULT '[]',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 3. Recovery Policies (1-to-1 with Services)
CREATE TABLE IF NOT EXISTS recovery_policies (
    service_id UUID PRIMARY KEY REFERENCES services(id) ON DELETE CASCADE,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    action_type VARCHAR(50) NOT NULL DEFAULT 'RESTART_CONTAINER'
        CHECK (action_type IN ('RESTART_CONTAINER', 'HTTP_RETRY', 'WEBHOOK')),
    target_container_name VARCHAR(100),
    max_attempts_per_window INT NOT NULL DEFAULT 3,
    window_minutes INT NOT NULL DEFAULT 15,
    cooldown_seconds INT NOT NULL DEFAULT 60,
    backoff_strategy VARCHAR(20) NOT NULL DEFAULT 'EXPONENTIAL'
        CHECK (backoff_strategy IN ('FIXED', 'EXPONENTIAL'))
);

-- 4. Health Check Timeseries Logs
CREATE TABLE IF NOT EXISTS health_checks (
    id BIGSERIAL PRIMARY KEY,
    service_id UUID NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    timestamp TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    status_code INT,
    latency_ms DOUBLE PRECISION NOT NULL,
    is_available BOOLEAN NOT NULL,
    cpu_usage_percent DOUBLE PRECISION,
    memory_usage_percent DOUBLE PRECISION,
    error_message TEXT
);
CREATE INDEX IF NOT EXISTS idx_health_checks_service_time ON health_checks(service_id, timestamp DESC);

-- 5. Incidents
CREATE TABLE IF NOT EXISTS incidents (
    id UUID PRIMARY KEY,
    service_id UUID NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    severity VARCHAR(20) NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    status VARCHAR(20) NOT NULL DEFAULT 'TRIGGERED'
        CHECK (status IN ('TRIGGERED', 'INVESTIGATING', 'ACKNOWLEDGED', 'RESOLVED')),
    description TEXT NOT NULL,
    consecutive_failures_at_trigger INT NOT NULL DEFAULT 0,
    detection_time TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    acknowledged_by UUID REFERENCES users(id),
    acknowledged_at TIMESTAMPTZ,
    resolution_time TIMESTAMPTZ,
    downtime_seconds BIGINT DEFAULT 0,
    recovery_attempts INT NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_incidents_active ON incidents(service_id, status) WHERE status <> 'RESOLVED';

-- 6. Recovery Logs
CREATE TABLE IF NOT EXISTS recovery_logs (
    id UUID PRIMARY KEY,
    incident_id UUID REFERENCES incidents(id) ON DELETE SET NULL,
    service_id UUID NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    action_type VARCHAR(50) NOT NULL,
    target_identifier VARCHAR(100) NOT NULL,
    attempt_number INT NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('INITIATED', 'SUCCESS', 'FAILED', 'SUPPRESSED', 'DEPENDENCY_ABORT')),
    failure_reason TEXT,
    initiated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    details TEXT DEFAULT '{}'
);

-- 7. Audit Trail
CREATE TABLE IF NOT EXISTS audit_logs (
    id BIGSERIAL PRIMARY KEY,
    user_id UUID REFERENCES users(id) ON DELETE SET NULL,
    username VARCHAR(50),
    action VARCHAR(100) NOT NULL,
    resource_type VARCHAR(50) NOT NULL,
    resource_id VARCHAR(100),
    timestamp TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    ip_address VARCHAR(45),
    details TEXT DEFAULT '{}'
);
