# RedKross Sentinel — System Architecture & Technical Justification

**Version:** 1.0.0  
**Target Infrastructure:** Shared Linux VM · 4 vCPU · 8 GB RAM · Docker Compose  

---

## 1. High-Level Architecture

RedKross Sentinel is a centralized monitoring, failure-detection, and controlled self-healing platform built on **Java 21 LTS** and **Spring Boot 3.3.5**, backed by **PostgreSQL 16**, **Redis 7 (Redisson)**, and a **React 18 + Vite** operational dashboard.

```mermaid
flowchart TB
    subgraph Client ["Client Layer"]
        UI["React 18 Operational Dashboard (:5173)"]
        Bench["BenchmarkRunner / Admin CLI"]
    end

    subgraph Edge ["Security & Ingress Boundary"]
        Nginx["Nginx Reverse Proxy (/api/*)"]
        JWT["Spring Security 6: Stateless JWT + RBAC"]
        SSRF["SsrfProtectionValidator (Pre-flight DNS + CIDR)"]
    end

    subgraph Backend ["Spring Boot 3.3.5 Backend (:8080)"]
        Controllers["REST Controllers\n(Auth, Service, Incident, Recovery, Metric, Audit, SSE)"]
        Scheduler["MonitoringScheduler\n(1s Ticker + Virtual Threads)"]
        Prober["HealthProber\n(WebClient Reactor Netty Pool)"]
        Classifier["StatusClassifier\n(6-State FSM)"]
        Anomaly["AnomalyDetector\n(Welford Z-Score)"]
        Healing["SelfHealingEngine\n(Dependency + Mutex + Circuit Breaker)"]
    end

    subgraph Data ["Persistence & Distributed Coordination"]
        PG[("PostgreSQL 16\n(Flyway V1-V3)")]
        Redis[("Redis 7\n(Redisson RLock & RScoredSortedSet)")]
    end

    subgraph Isolation ["Container Isolation Boundary"]
        Proxy["tecnativa/docker-socket-proxy\n(CONTAINERS=1, POST=1, EXEC=0)"]
    end

    subgraph Targets ["Monitored Demo Cluster"]
        DH["demo-healthy (:8081)"]
        DF["demo-flaky (:8082)"]
        DC["demo-crash (:8083)"]
    end

    UI --> Nginx --> JWT --> Controllers
    Bench --> JWT
    Controllers --> SSRF
    Controllers --> PG
    Scheduler -->|RLock lock:monitor:id| Redis
    Scheduler --> Prober
    Prober --> Targets
    Prober --> PG
    Prober --> Classifier
    Classifier --> Anomaly
    Classifier -->|ServiceUnavailableEvent| Healing
    Healing -->|RLock lock:recovery:id| Redis
    Healing -->|POST /containers/demo-*/restart| Proxy
    Proxy --> Targets
```

---

## 2. Database Relationship Diagram (PostgreSQL 16)

Schema is strictly versioned via Flyway (`V1__initial_schema.sql`, `V2__seed_demo_users.sql`, `V3__update_demo_passwords.sql`).

```mermaid
erDiagram
    USERS ||--o{ INCIDENTS : "acknowledges"
    USERS ||--o{ AUDIT_LOGS : "generates"
    SERVICES ||--|| RECOVERY_POLICIES : "configured with"
    SERVICES ||--o{ HEALTH_CHECKS : "records"
    SERVICES ||--o{ INCIDENTS : "triggers"
    SERVICES ||--o{ RECOVERY_LOGS : "executes"
    INCIDENTS ||--o{ RECOVERY_LOGS : "tracks"
```

---

## 3. Monitoring, Incident & Recovery Workflows

### 3.1 Monitoring & Failure Detection Workflow
1. `MonitoringScheduler` ticks every 1 second and identifies active services whose `monitoringIntervalSeconds` has elapsed (skipping `MAINTENANCE` and `ESCALATED` services).
2. Each due service is dispatched onto a **Java 21 Virtual Thread** (`Executors.newVirtualThreadPerTaskExecutor()`).
3. Before probing, the worker acquires a non-blocking **Redisson `RLock`** (`lock:monitor:<serviceId>`, lease = `90%` of monitoring interval). If already held by a peer replica, the duplicate probe is suppressed (`DUPLICATE_PROBE_SUPPRESSED`).
4. `HealthProber` re-validates the endpoint via `SsrfProtectionValidator` (anti-DNS-rebinding), executes a non-blocking `WebClient` GET with strict connect/read timeouts, and persists a `HealthCheckEntity` row.
5. `StatusClassifier` evaluates the `ProbeResult`:
   - **Single/transient failure** (`consecutiveFailures < failureThreshold`): transitions to `DEGRADED` without triggering an incident or restart.
   - **Persistent failure** (`consecutiveFailures >= failureThreshold`): transitions to `UNAVAILABLE`, calls `IncidentService.triggerIncidentForFailure()` (idempotent per open incident), and publishes `ServiceUnavailableEvent`.
   - **Latency SLA breach or Welford Z-score $\ge 2.5$**: transitions to `DEGRADED` even on HTTP `200 OK`.
   - **Recovery**: resets `consecutiveFailures = 0`, marks `HEALTHY`, and auto-resolves open incidents with computed `downtimeSeconds`.

### 3.2 Controlled Self-Healing Workflow
1. `SelfHealingEngine` listens to `ServiceUnavailableEvent` on a Virtual Thread (or accepts manual requests via `POST /api/v1/services/{id}/recover`).
2. **Dependency Cascade Check:** Inspects `service.dependencies`; if any parent is `UNAVAILABLE` or `ESCALATED`, aborts with `RecoveryStatus.DEPENDENCY_ABORT`.
3. **Distributed Recovery Mutex:** Acquires `lock:recovery:<serviceId>` via Redisson `RLock` (`tryLock(0, 60, SECONDS)`). Concurrent callers are logged as `RecoveryStatus.SUPPRESSED`.
4. **Anti-Flapping Circuit Breaker:** `FlapCircuitBreaker` checks `RScoredSortedSet` (`flap:<serviceId>`). If restarts in `windowMinutes` $\ge$ `maxAttemptsPerWindow`, transitions service to `ESCALATED` and halts auto-restarts.
5. **Execution & Verification:** Applies `FIXED` or `EXPONENTIAL` backoff, calls `DockerRestartClient.restartContainer()` (enforcing `^demo-[a-z0-9_-]+$`), waits `verificationDelayMs` (default 3000ms), and runs `HealthProber.probe()`. Only marks `SUCCESS` and resolves the incident if verification returns `200 OK`.

---

## 4. Infrastructure Constraint Justification (4 vCPU / 8 GB RAM)

| Design Choice | Justification Against Constraints |
| :--- | :--- |
| **Monolithic Modular Spring Boot + Virtual Threads** | Avoids Kafka/Kubernetes/microservices overhead (~3–4 GB RAM alone). Java 21 Virtual Threads handle 100+ concurrent I/O probes in ~64–76 MB heap. |
| **PostgreSQL 16 + Redis 7 (Single-Node Containers)** | Combined footprint ~300–600 MB RAM while providing full ACID persistence and distributed locking. |
| **Docker Socket Proxy (`tecnativa/docker-socket-proxy`)** | Lightweight (~16 MB RAM) security boundary replacing direct `/var/run/docker.sock` access. |
| **Welford Streaming Anomaly Detection** | $O(1)$ memory per probe over a 50-sample `ArrayDeque` — eliminates external Python ML/NumPy sidecars. |

---

## 5. Known Limitations & Future Scalability Recommendations

1. **In-Memory Scheduler Ticker (`lastCheckTimes`):** Currently tracks per-service next-check timestamps in a local `ConcurrentHashMap`, coordinated across replicas via Redisson `RLock`. For 1,000+ services across many workers, migrate scheduling state to a Redis `RScoredSortedSet` work queue.
2. **Time-Series Table Growth:** `health_checks` uses a composite index `(service_id, timestamp DESC)`. At high probe frequencies (100+ services every 5s = ~1.7M rows/day), add PostgreSQL range partitioning by day/week or TimescaleDB retention policies.
3. **JWT Revocation on Logout:** Currently stateless JWT relies on 24h expiration; adding a Redis `jti` revocation blocklist on `/api/v1/auth/logout` (detailed in `SECURITY_HARDENING_PLAN.md`) will enable immediate token invalidation.
