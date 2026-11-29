# RedKross Sentinel — Implementation Blueprint & Execution Plan
### Java 21 · Spring Boot 3.4 · PostgreSQL 16 · Redis 7 · React 18

> **Project:** RedKross Sentinel — Intelligent Infrastructure Monitoring & Self-Healing Platform  
> **Candidate:** Shvet Ghare  
> **Constraints:** Shared Linux VM · 4 vCPU · 8 GB RAM · Docker Compose · 5-Day Window  
> **Assessment Scoring:**

| Criterion | Weight |
| :--- | :--- |
| Backend Functionality & API Design | 20 pts |
| Architecture & System Design | 15 pts |
| Concurrency & Distributed Processing | 15 pts |
| Failure Detection & Self-Healing | 15 pts |
| Security Design | 10 pts |
| Performance & Scalability | 10 pts |
| Testing Coverage | 10 pts |
| Frontend & Dashboard | 5 pts |

---

## 1. Technology Stack & Selection Rationale

| Layer | Technology | Why |
| :--- | :--- | :--- |
| **JDK** | OpenJDK 21 LTS (Temurin) | **Virtual Threads (Project Loom)** enable hundreds of concurrent I/O-bound health probes with ~2 KB stack vs 512 KB for OS threads — critical for the 4 vCPU / 8 GB constraint. |
| **API Framework** | Spring Boot 3.4 (Spring MVC) | Enterprise-grade, `@Transactional`, `@PreAuthorize`, AOP audit logging, Actuator health probes, rich DI lifecycle. |
| **HTTP Prober** | Spring `WebClient` (Reactor Netty) | Non-blocking outbound probing with per-endpoint connection pooling, response-code/latency collection, DNS interception for SSRF defense. |
| **Concurrency Co-ordination** | **Redisson 3.x** (`RLock`, `RScoredSortedSet`) | Provides watchdog-renewed distributed locks, atomic rate limiters, and cluster-safe sorted sets — essential for multi-node probe deduplication. |
| **Scheduler** | Spring `@Scheduled` + `ScheduledTaskRegistrar` | Dynamic interval registration per service (5 s–300 s), backed by Redisson lease for multi-node safety. |
| **Database** | PostgreSQL 16 + Spring Data JPA + **Flyway** | ACID state, declarative migrations (`V1__init.sql`), and composite indexes for time-series metric queries. |
| **Security** | Spring Security 6 + JJWT 0.12 | Stateless JWT, `@PreAuthorize("hasRole('ADMIN')")`, filter-layer request sanitisation, bcrypt password hashing. |
| **Self-Healing Bridge** | `docker-java 3.x` via HTTP → `docker-socket-proxy` | Communicates with an isolated socket proxy; only `POST /containers/demo-*/restart` is permitted. No direct socket mount, no exec access. |
| **Anomaly Engine** | Welford's Online Algorithm (stdlib only) | Zero-dependency streaming mean / variance / Z-score over a 50-probe sliding window; flags latency anomalies before hard failures. |
| **Build Tool** | Apache Maven 3.9 (available on-machine) | Reproducible builds, Dockerfile uses multi-stage image with layered JAR for minimal image size (~150 MB). |
| **Frontend** | React 18 + Vite 5 + TailwindCSS 3 + Recharts | Real-time SSE-driven dashboard; zero polling; role-gated action buttons. |
| **Demo Targets** | 3 × Spring Boot (or FastAPI) micro-stubs | Deterministic healthy / flaky / crash simulation with chaos-toggle endpoints. |

---

## 2. High-Level Architecture

```mermaid
flowchart TB
    subgraph Client ["Client Boundary"]
        UI["React 18 Dashboard (Vite)"]
        CLI["Admin / Benchmark CLI"]
    end

    subgraph SB ["Spring Boot 3.4 Backend (sentinel-backend)"]
        JWTFilter["JWT + RBAC Filter (Spring Security 6)"]
        SSRFGuard["SSRF Guard (Pre-flight DNS Validator)"]
        RateLimit["Redisson Rate Limiter"]

        subgraph API ["REST Controllers"]
            AC["AuthController /api/v1/auth"]
            SC["ServiceController /api/v1/services"]
            IC["IncidentController /api/v1/incidents"]
            RC["RecoveryController /api/v1/recovery"]
            MC["MetricController /api/v1/metrics"]
            SseC["SSE Controller /api/v1/events"]
        end

        subgraph Engine ["Sentinel Engine"]
            Sched["MonitoringScheduler (Virtual Threads)"]
            Prober["HealthProber (WebClient Pool)"]
            Classify["StatusClassifier (State Machine)"]
            SHE["SelfHealingEngine (Circuit Breaker)"]
            Anomaly["AnomalyDetector (Welford Z-Score)"]
        end
    end

    subgraph Storage ["Persistence & Co-ordination"]
        PG[("PostgreSQL 16")]
        Redis[("Redis 7 (Redisson)")]
    end

    subgraph Proxy ["Security Isolation"]
        DSP["docker-socket-proxy\n(POST /containers/demo-*/restart ONLY)"]
    end

    subgraph Targets ["Demo Target Cluster"]
        DH["demo-healthy"]
        DF["demo-flaky"]
        DC["demo-crash"]
    end

    UI -->|HTTPS + JWT| JWTFilter
    CLI --> JWTFilter
    JWTFilter --> SSRFGuard --> RateLimit --> API
    API --> Engine
    API --> PG
    Engine --> PG
    Engine --> Redis
    Sched -->|"Virtual Thread per service"| Prober
    Prober -->|"HTTP GET /health"| Targets
    Prober --> Classify
    Classify -->|"Status change"| SHE
    SHE -->|"Acquire lock:recovery:{id}"| Redis
    SHE -->|"POST /restart"| DSP
    DSP --> Targets
    SseC -->|"Server-Sent Events"| UI
```

---

## 3. Data Model & Domain Design

### 3.1 Entity Relationship Diagram

```mermaid
erDiagram
    USERS {
        uuid id PK
        varchar username
        varchar password_hash
        varchar role
        timestamptz created_at
    }
    SERVICES {
        uuid id PK
        varchar name
        varchar health_endpoint
        int monitoring_interval_seconds
        int expected_response_time_ms
        int failure_threshold
        int consecutive_failures
        varchar status
        jsonb dependencies
        boolean is_active
        timestamptz created_at
        timestamptz updated_at
    }
    RECOVERY_POLICIES {
        uuid service_id PK FK
        boolean enabled
        varchar action_type
        varchar target_container_name
        int max_attempts_per_window
        int window_minutes
        int cooldown_seconds
        varchar backoff_strategy
    }
    HEALTH_CHECKS {
        bigserial id PK
        uuid service_id FK
        timestamptz timestamp
        int status_code
        double latency_ms
        boolean is_available
        double cpu_usage_percent
        double memory_usage_percent
        text error_message
    }
    INCIDENTS {
        uuid id PK
        uuid service_id FK
        varchar severity
        varchar status
        text description
        int consecutive_failures_at_trigger
        timestamptz detection_time
        timestamptz resolution_time
        bigint downtime_seconds
        int recovery_attempts
        uuid acknowledged_by FK
    }
    RECOVERY_LOGS {
        uuid id PK
        uuid incident_id FK
        uuid service_id FK
        varchar action_type
        varchar target_identifier
        int attempt_number
        varchar status
        timestamptz initiated_at
        timestamptz completed_at
        jsonb details
    }
    AUDIT_LOGS {
        bigserial id PK
        uuid user_id FK
        varchar username
        varchar action
        varchar resource_type
        varchar resource_id
        timestamptz timestamp
        varchar ip_address
        jsonb details
    }

    USERS ||--o{ INCIDENTS : "acknowledges"
    USERS ||--o{ AUDIT_LOGS : "generates"
    SERVICES ||--o{ HEALTH_CHECKS : "logged in"
    SERVICES ||--o{ INCIDENTS : "raised for"
    SERVICES ||--|| RECOVERY_POLICIES : "has"
    INCIDENTS ||--o{ RECOVERY_LOGS : "contains"
```

### 3.2 Flyway Migration SQL

**`V1__initial_schema.sql`** (placed in `src/main/resources/db/migration/`)

```sql
-- Users
CREATE TABLE users (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username VARCHAR(50) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('ADMIN', 'OPERATOR', 'VIEWER')),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- Services
CREATE TABLE services (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(100) UNIQUE NOT NULL,
    description TEXT,
    health_endpoint VARCHAR(512) NOT NULL,
    monitoring_interval_seconds INT NOT NULL DEFAULT 10 CHECK (monitoring_interval_seconds BETWEEN 1 AND 300),
    expected_response_time_ms INT NOT NULL DEFAULT 500,
    failure_threshold INT NOT NULL DEFAULT 3 CHECK (failure_threshold > 0),
    consecutive_failures INT NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL DEFAULT 'HEALTHY'
        CHECK (status IN ('HEALTHY','DEGRADED','UNAVAILABLE','RECOVERING','MAINTENANCE','ESCALATED')),
    dependencies JSONB DEFAULT '[]',
    tags JSONB DEFAULT '[]',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- Recovery Policies (1-to-1 with services)
CREATE TABLE recovery_policies (
    service_id UUID PRIMARY KEY REFERENCES services(id) ON DELETE CASCADE,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    action_type VARCHAR(50) NOT NULL DEFAULT 'RESTART_CONTAINER'
        CHECK (action_type IN ('RESTART_CONTAINER', 'HTTP_RETRY', 'WEBHOOK')),
    target_container_name VARCHAR(100),
    webhook_url VARCHAR(512),
    max_attempts_per_window INT NOT NULL DEFAULT 3,
    window_minutes INT NOT NULL DEFAULT 15,
    cooldown_seconds INT NOT NULL DEFAULT 60,
    backoff_strategy VARCHAR(20) NOT NULL DEFAULT 'EXPONENTIAL'
        CHECK (backoff_strategy IN ('FIXED', 'EXPONENTIAL'))
);

-- Health Check Timeseries
CREATE TABLE health_checks (
    id BIGSERIAL PRIMARY KEY,
    service_id UUID NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    checked_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    http_status_code INT,
    latency_ms DOUBLE PRECISION NOT NULL,
    is_available BOOLEAN NOT NULL,
    cpu_usage_percent DOUBLE PRECISION,
    memory_usage_percent DOUBLE PRECISION,
    error_message TEXT
);
-- Critical: composite index for time-range metrics queries
CREATE INDEX idx_hc_service_time ON health_checks(service_id, checked_at DESC);

-- Incidents
CREATE TABLE incidents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    service_id UUID NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    severity VARCHAR(20) NOT NULL
        CHECK (severity IN ('LOW','MEDIUM','HIGH','CRITICAL')),
    status VARCHAR(20) NOT NULL DEFAULT 'TRIGGERED'
        CHECK (status IN ('TRIGGERED','INVESTIGATING','ACKNOWLEDGED','RESOLVED')),
    description TEXT NOT NULL,
    consecutive_failures_at_trigger INT NOT NULL DEFAULT 0,
    detection_time TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    acknowledged_by UUID REFERENCES users(id),
    acknowledged_at TIMESTAMPTZ,
    resolution_time TIMESTAMPTZ,
    downtime_seconds BIGINT DEFAULT 0,
    recovery_attempts INT NOT NULL DEFAULT 0
);
CREATE INDEX idx_incidents_open ON incidents(service_id, status) WHERE status <> 'RESOLVED';

-- Recovery Action Log
CREATE TABLE recovery_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    incident_id UUID REFERENCES incidents(id) ON DELETE SET NULL,
    service_id UUID NOT NULL REFERENCES services(id) ON DELETE CASCADE,
    action_type VARCHAR(50) NOT NULL,
    target_identifier VARCHAR(100) NOT NULL,
    attempt_number INT NOT NULL,
    status VARCHAR(20) NOT NULL
        CHECK (status IN ('INITIATED','SUCCESS','FAILED','SUPPRESSED','DEPENDENCY_ABORT')),
    failure_reason TEXT,
    initiated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    completed_at TIMESTAMPTZ,
    details JSONB DEFAULT '{}'
);

-- Immutable Audit Trail
CREATE TABLE audit_logs (
    id BIGSERIAL PRIMARY KEY,
    user_id UUID REFERENCES users(id) ON DELETE SET NULL,
    username VARCHAR(50),
    action VARCHAR(100) NOT NULL,
    resource_type VARCHAR(50) NOT NULL,
    resource_id VARCHAR(100),
    ip_address VARCHAR(45),
    user_agent TEXT,
    logged_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    details JSONB DEFAULT '{}'
);
```

---

## 4. Core Subsystem Design

### 4.1 Service Entity Fields (Java — `ServiceEntity.java`)

```java
@Entity @Table(name = "services")
public class ServiceEntity {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private String name;
    private String healthEndpoint;
    private int monitoringIntervalSeconds;
    private int expectedResponseTimeMs;
    private int failureThreshold;
    private int consecutiveFailures;

    @Enumerated(EnumType.STRING)
    private ServiceStatus status;

    @Type(JsonType.class)      // hibernate-types or JPA JSONB mapping
    private List<UUID> dependencies;

    @OneToOne(mappedBy = "service", cascade = CascadeType.ALL)
    private RecoveryPolicyEntity recoveryPolicy;
}
```

### 4.2 Concurrency Architecture — Virtual Threads + Redisson

**Key insight:** Java 21 Virtual Threads are pinned to real carrier threads only during OS blocking calls. `WebClient` (Reactor Netty, epoll) is non-blocking and pairs perfectly with Virtual Threads — giving structured concurrency semantics with max throughput.

```java
@Configuration
public class ThreadPoolConfig {
    @Bean
    public ExecutorService monitoringExecutor() {
        // Each probe spawns its own Virtual Thread — no thread pool cap
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
```

```java
@Component
public class MonitoringScheduler {

    private final ScheduledExecutorService ticker =
        Executors.newSingleThreadScheduledExecutor();

    @PostConstruct
    public void start() {
        ticker.scheduleAtFixedRate(this::dispatchDueChecks, 0, 1, TimeUnit.SECONDS);
    }

    private void dispatchDueChecks() {
        List<ServiceEntity> due = serviceRepository.findDueForCheck(Instant.now());
        due.forEach(svc -> monitoringExecutor.submit(() -> {
            // Acquire Redisson distributed lock (prevents duplicate probe across replicas)
            RLock lock = redisson.getLock("lock:monitor:" + svc.getId());
            if (lock.tryLock(0, svc.getMonitoringIntervalSeconds() * 900L, TimeUnit.MILLISECONDS)) {
                try {
                    healthProber.probe(svc);
                } finally {
                    lock.unlock();
                }
            }
            // If lock not acquired → another node is handling this service, skip silently
        }));
    }
}
```

**Worker interruption tolerance:** Redisson lock `leaseTime` = `monitoringInterval * 0.9`. If the JVM is killed mid-probe, Redis auto-expires the key within that window, allowing a surviving node to pick it up on the next tick — no manual intervention required.

### 4.3 SSRF Protection — `SsrfProtectionValidator.java`

Blocking internal IP ranges at the HTTP client level (not just at registration time) prevents DNS-rebinding attacks.

```java
@Component
public class SsrfProtectionValidator {

    // Allowed CIDR whitelist for the demo Docker network
    private static final List<String> ALLOWED_CIDRS = List.of("172.28.0.0/16");

    // Blocked RFC1918 + loopback + cloud metadata ranges
    private static final List<IpAddressRange> BLOCKED_RANGES = List.of(
        new IpAddressRange("127.0.0.0/8"),    // loopback
        new IpAddressRange("169.254.0.0/16"), // link-local / AWS metadata
        new IpAddressRange("10.0.0.0/8"),
        new IpAddressRange("172.16.0.0/12"),
        new IpAddressRange("192.168.0.0/16"),
        new IpAddressRange("::1/128")          // IPv6 loopback
    );

    public void validate(String rawUrl) {
        URI uri = URI.create(rawUrl);
        if (!Set.of("http", "https").contains(uri.getScheme()))
            throw new SsrfException("Disallowed URI scheme: " + uri.getScheme());

        InetAddress resolved;
        try { resolved = InetAddress.getByName(uri.getHost()); }
        catch (UnknownHostException e) { throw new SsrfException("DNS resolution failed"); }

        boolean inAllowlist = ALLOWED_CIDRS.stream()
            .anyMatch(cidr -> new IpAddressRange(cidr).contains(resolved));
        boolean blocked = BLOCKED_RANGES.stream()
            .anyMatch(r -> r.contains(resolved));

        if (blocked && !inAllowlist)
            throw new SsrfException("Endpoint resolves to blocked internal IP: " + resolved.getHostAddress());
    }
}
```

This validator is called:
1. **On service registration** — `POST /api/v1/services` → 422 if blocked.
2. **Before every probe** — `HealthProber` re-validates in case DNS was updated after registration (rebinding protection).

### 4.4 Self-Healing State Machine

```mermaid
stateDiagram-v2
    [*] --> HEALTHY

    HEALTHY --> DEGRADED : latency > SLA threshold (200 OK but slow)
    HEALTHY --> UNAVAILABLE : consecutiveFails >= failureThreshold

    DEGRADED --> HEALTHY : consecutive OKs >= successThreshold
    DEGRADED --> UNAVAILABLE : consecutiveFails >= failureThreshold

    UNAVAILABLE --> RECOVERING : SelfHealingEngine initiates action

    state RECOVERING {
        [*] --> CheckDependencies
        CheckDependencies --> AbortCascade : any parent service UNAVAILABLE
        CheckDependencies --> AcquireRecoveryLock : parents OK
        AcquireRecoveryLock --> SuppressDuplicate : lock already held
        AcquireRecoveryLock --> CheckFlapWindow : lock acquired
        CheckFlapWindow --> ESCALATED : restarts in window >= maxAttempts
        CheckFlapWindow --> ExecuteAction : within limit
        ExecuteAction --> AwaitStabilization : restart dispatched to docker-socket-proxy
        AwaitStabilization --> VerificationProbe : grace period elapsed
        VerificationProbe --> RecoverySuccess : HTTP 200 OK within SLA
        VerificationProbe --> RecoveryFailed : non-200 or timeout
    }

    RECOVERING --> HEALTHY : RecoverySuccess → incident auto-resolved
    RECOVERING --> UNAVAILABLE : RecoveryFailed & attempts remaining
    RECOVERING --> ESCALATED : max restarts exhausted or flap detected

    ESCALATED --> MAINTENANCE : operator manual override
    MAINTENANCE --> HEALTHY : operator clears and re-enables
```

**Circuit Breaker Implementation:**

```java
public class FlapCircuitBreaker {
    // Uses Redisson RScoredSortedSet as a time-windowed event log
    public boolean isAllowed(UUID serviceId, int maxAttempts, int windowMinutes) {
        RScoredSortedSet<String> log = redisson.getScoredSortedSet("flap:" + serviceId);
        double now = System.currentTimeMillis();
        double cutoff = now - (windowMinutes * 60_000L);

        log.removeRangeByScore(Double.NEGATIVE_INFINITY, cutoff); // evict old entries
        long recentCount = log.count(cutoff, now);

        if (recentCount >= maxAttempts) return false; // circuit open

        log.add(now, UUID.randomUUID().toString()); // record this attempt
        log.expire(Duration.ofMinutes(windowMinutes + 5));
        return true;
    }
}
```

**Dependency Storm Prevention:**

```java
private boolean anyParentUnavailable(ServiceEntity svc) {
    return svc.getDependencies().stream()
        .map(serviceRepository::findById)
        .filter(Optional::isPresent)
        .map(Optional::get)
        .anyMatch(parent -> parent.getStatus() == ServiceStatus.UNAVAILABLE
                         || parent.getStatus() == ServiceStatus.ESCALATED);
}
```

### 4.5 Statistical Anomaly Detection (Welford's Algorithm)

```java
@Service
public class AnomalyDetector {
    // Per-service rolling statistics, no Apache Commons dependency needed
    private final Map<UUID, WelfordStats> statsMap = new ConcurrentHashMap<>();

    public boolean isAnomalous(UUID serviceId, double latencyMs) {
        WelfordStats stats = statsMap.computeIfAbsent(serviceId, k -> new WelfordStats(50));
        stats.update(latencyMs);
        if (stats.getSampleCount() < 10) return false; // need minimum baseline
        double z = Math.abs(latencyMs - stats.getMean()) / stats.getStdDev();
        return z > 2.5;
    }

    static class WelfordStats {
        private final int windowSize;
        private final Deque<Double> window = new ArrayDeque<>();
        private long n = 0; private double mean = 0, M2 = 0;

        WelfordStats(int windowSize) { this.windowSize = windowSize; }

        void update(double x) {
            if (window.size() == windowSize) {
                double removed = window.pollFirst();
                // Online downdate is complex; just recompute on eviction
                recompute();
            }
            window.addLast(x);
            n++; double delta = x - mean; mean += delta / n;
            M2 += delta * (x - mean);
        }

        double getMean() { return mean; }
        double getStdDev() { return n > 1 ? Math.sqrt(M2 / (n - 1)) : 0; }
        long getSampleCount() { return n; }

        private void recompute() {
            n = 0; mean = 0; M2 = 0;
            for (double v : window) {
                n++; double d = v - mean; mean += d / n; M2 += d * (v - mean);
            }
        }
    }
}
```

---

## 5. REST API Contract

### 5.1 Authentication

| Method | Endpoint | Auth | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/auth/login` | None | Returns `{accessToken, refreshToken}` |
| `POST` | `/api/v1/auth/refresh` | Refresh JWT | Rotates access token |
| `POST` | `/api/v1/auth/logout` | Bearer | Blacklists current token in Redis |

### 5.2 Services

| Method | Endpoint | Roles | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/services` | All | Paginated service list with current status |
| `GET` | `/api/v1/services/{id}` | All | Single service detail + latest health metrics |
| `POST` | `/api/v1/services` | ADMIN | Register new service (triggers SSRF validation) |
| `PUT` | `/api/v1/services/{id}` | ADMIN, OPERATOR | Update config / recovery policy |
| `DELETE` | `/api/v1/services/{id}` | ADMIN | Deregister and stop monitoring |
| `POST` | `/api/v1/services/{id}/maintenance` | ADMIN | Put service in MAINTENANCE mode |
| `POST` | `/api/v1/services/{id}/recover` | ADMIN, OPERATOR | Manually trigger recovery action |

### 5.3 Incidents

| Method | Endpoint | Roles | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/incidents` | All | List incidents (filterable by status, severity, service) |
| `GET` | `/api/v1/incidents/{id}` | All | Incident detail + recovery log entries |
| `POST` | `/api/v1/incidents/{id}/acknowledge` | ADMIN, OPERATOR | Acknowledge incident |
| `POST` | `/api/v1/incidents/{id}/resolve` | ADMIN, OPERATOR | Manually resolve incident |

### 5.4 Metrics & Events

| Method | Endpoint | Roles | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/metrics/{serviceId}` | All | Paginated historical probe results |
| `GET` | `/api/v1/metrics/{serviceId}/stats` | All | Avg / P95 / P99 latency for a time range |
| `GET` | `/api/v1/events` | All | Server-Sent Events stream (real-time status changes) |

### 5.5 Audit & Recovery Logs

| Method | Endpoint | Roles | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/audit` | ADMIN | Paginated audit trail |
| `GET` | `/api/v1/recovery-logs` | ADMIN, OPERATOR | Recovery action history |

---

## 6. Security Architecture

### 6.1 RBAC Permission Matrix

| Action | ADMIN | OPERATOR | VIEWER |
| :--- | :---: | :---: | :---: |
| View services / health / metrics | ✅ | ✅ | ✅ |
| Acknowledge incidents | ✅ | ✅ | ❌ |
| Trigger manual recovery | ✅ | ✅ | ❌ |
| Register / update / delete services | ✅ | ❌ | ❌ |
| Manage users | ✅ | ❌ | ❌ |
| View audit logs | ✅ | ❌ | ❌ |
| Put service in MAINTENANCE | ✅ | ✅ | ❌ |

### 6.2 Security Filter Chain

```mermaid
flowchart LR
    Req["Incoming Request"] --> CORS["CORS Filter\n(Allowed Origins)"]
    CORS --> JWT["JWT Authentication Filter\n(validate + set SecurityContext)"]
    JWT --> SSRF["SSRF Guard\n(validate health_endpoint on write)"]
    SSRF --> Rate["Redisson Rate Limiter\n(100 req/min per IP)"]
    Rate --> RBAC["Spring Security RBAC\n(@PreAuthorize per endpoint)"]
    RBAC --> Ctrl["Controller Logic"]
    Ctrl --> Audit["AOP Audit Logger\n(@Around critical mutations)"]
```

### 6.3 Docker Socket Proxy Configuration

```yaml
# In docker-compose.yml
docker-socket-proxy:
  image: tecnativa/docker-socket-proxy:0.1.2
  environment:
    CONTAINERS: 1
    POST: 1
    SERVICES: 0
    TASKS: 0
    BUILD: 0
    EXEC: 0      # NO shell access
    INFO: 0
    IMAGES: 0
    NETWORKS: 0
    VOLUMES: 0
    AUTH: 0
    SECRETS: 0
  volumes:
    - /var/run/docker.sock:/var/run/docker.sock:ro
  networks:
    - sentinel-internal   # backend only, NOT exposed to frontend network
```

The backend's `SelfHealingEngine` builds the Docker client targeting `http://docker-socket-proxy:2375` and validates the target container name matches `^demo-[a-z0-9][a-z0-9_-]{0,48}$` before dispatching any restart command.

---

## 7. Scoring-Aligned Implementation Checklist

> [!IMPORTANT]
> Every checkbox below is directly traceable to an assessment rubric criterion. Mark off each item as you implement it.

### Backend Functionality & API (20 pts)
- [ ] Service CRUD with Pydantic-equivalent Bean Validation and 422 error responses
- [ ] Health probe engine collects HTTP status, latency, CPU/memory from demo targets
- [ ] Incident lifecycle: auto-create, auto-resolve, manual acknowledge/resolve
- [ ] Recovery log API with full audit chain
- [ ] Real-time SSE endpoint for dashboard streaming
- [ ] Paginated APIs with sorting and filtering support
- [ ] Graceful shutdown: in-flight probes allowed to complete; active incidents persisted

### Architecture & System Design (15 pts)
- [ ] Clean hexagonal/layered package structure (controller → service → engine → repository)
- [ ] `docker-compose.yml` orchestrates 7+ containers with named networks and persistent volumes
- [ ] Flyway schema migrations with versioned SQL files
- [ ] ER diagram and architecture diagrams in `docs/ARCHITECTURE.md`
- [ ] Configurable recovery policies per service (not hardcoded)
- [ ] Spring Actuator exposes `/actuator/health` and `/actuator/metrics`

### Concurrency & Distributed Processing (15 pts)
- [ ] Java 21 Virtual Threads enabled (`spring.threads.virtual.enabled: true`)
- [ ] Redisson `RLock` on probe dispatch (`lock:monitor:{id}`) — prevents duplicates
- [ ] Redisson `RLock` on recovery execution (`lock:recovery:{id}`) — single recovery at a time
- [ ] Flap sliding-window in Redis (`RScoredSortedSet`) limits restarts per time window
- [ ] On worker node kill, Redis lock TTL auto-expires within one monitoring interval
- [ ] Idempotency tokens per incident prevent duplicate recovery dispatches

### Failure Detection & Self-Healing (15 pts)
- [ ] 6-state status machine: HEALTHY → DEGRADED → UNAVAILABLE → RECOVERING → ESCALATED → MAINTENANCE
- [ ] Configurable `failureThreshold` before incident creation
- [ ] Exponential backoff between recovery attempts (5s, 15s, 45s)
- [ ] Post-restart verification probe before marking as HEALTHY
- [ ] Dependency graph check prevents cascading recovery storms
- [ ] Circuit breaker escalates to ESCALATED after max restarts exceeded
- [ ] Downtime duration computed and stored on each incident resolution

### Security Design (10 pts)
- [ ] Stateless JWT auth with token blacklisting in Redis
- [ ] bcrypt password hashing
- [ ] `@PreAuthorize` on every mutation endpoint
- [ ] SSRF DNS-resolution guard on registration and before each probe
- [ ] Docker Socket Proxy isolates container management with an allow-list
- [ ] AOP `@Around` audit logger captures every mutation with user/IP/timestamp
- [ ] Rate limiting per IP via Redisson rate limiter

### Performance & Scalability (10 pts)
- [ ] Benchmark: 10, 50, and 100 service endpoints
- [ ] Record loop cycle time, JVM heap, GC pressure, probe throughput
- [ ] Demonstrate sub-1-second detection latency for a crashed container
- [ ] Spring Actuator JVM metrics exposed for benchmark evidence

### Testing Coverage (10 pts)
- [ ] JUnit 5 `@SpringBootTest` integration test for all 12 mandatory scenarios
- [ ] Testcontainers for PostgreSQL and Redis in CI tests
- [ ] Dedicated `SsrfValidatorTest` for boundary edge cases
- [ ] `FlapCircuitBreakerTest` for window-exhaustion logic
- [ ] Concurrency test: 2 threads concurrently trigger recovery, verify only one succeeds

---

## 8. Five-Day Execution Plan

> [!NOTE]
> Dates assume start on Day 1 = **2026-11-29** with the target delivery by end of Day 5.

```mermaid
flowchart LR
    D1["Day 1\nFoundation\n& Security"] --> D2["Day 2\nProbing\n& Incidents"]
    D2 --> D3["Day 3\nSelf-Healing\n& Demo Targets"]
    D3 --> D4["Day 4\nDashboard\n& Tests"]
    D4 --> D5["Day 5\nBenchmarks\n& Docs"]
```

---

### Day 1 — Foundation, Security & Service Registration

**Goal:** A running API with authentication, service CRUD, and SSRF protection.

| Task | Spring Boot Specifics |
| :--- | :--- |
| Bootstrap project | `spring-initializr` with: Web, Validation, Security, JPA, Flyway, Redisson, Actuator |
| `docker-compose.yml` | PostgreSQL 16, Redis 7, docker-socket-proxy, sentinel-backend, sentinel-frontend |
| Flyway migrations | `V1__initial_schema.sql` with all 7 tables and indexes |
| JPA Entities | `ServiceEntity`, `RecoveryPolicyEntity`, `UserEntity`, annotations complete |
| Spring Security 6 | `SecurityFilterChain`, `JwtAuthenticationFilter`, `JwtService` (JJWT 0.12) |
| `AuthController` | `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout` |
| `ServiceController` | Full CRUD with `@Valid` DTOs, `SsrfProtectionValidator` on endpoint field |
| `SsrfProtectionValidator` | DNS resolution, RFC1918 blocklist, demo-network CIDR allowlist |

**End-of-day check:** `POST /auth/login` returns JWT; `POST /services` with `http://169.254.169.254` returns 422.

---

### Day 2 — Concurrent Monitoring Engine & Incident Lifecycle

**Goal:** Services are probed on their configured intervals; incidents are auto-raised and tracked.

| Task | Spring Boot Specifics |
| :--- | :--- |
| Virtual Thread config | `spring.threads.virtual.enabled: true` in `application.yml` |
| `MonitoringScheduler` | `@PostConstruct` scheduler tick (1 s), `findDueForCheck()` JPA query |
| `HealthProber` | `WebClient` per-service, configurable timeouts, response code + latency capture |
| `StatusClassifier` | Evaluates consecutive_failures; emits `StatusTransitionEvent` |
| `AnomalyDetector` | Welford's algorithm, flags Z-score > 2.5 anomalies as `DEGRADED` |
| `IncidentService` | Auto-creates incident on threshold breach; auto-resolves on recovery |
| `IncidentController` | `GET /incidents`, `POST /incidents/{id}/acknowledge`, `POST /incidents/{id}/resolve` |
| `MetricController` | `GET /metrics/{serviceId}` with time-range params |
| SSE endpoint | `SseController` publishes `StatusTransitionEvent` to React dashboard |

**End-of-day check:** Register `demo-healthy`; watch it appear as `HEALTHY` in DB; simulate flaky → watch `DEGRADED` and then `UNAVAILABLE` and incident appear.

---

### Day 3 — Controlled Self-Healing & Demo Target Cluster

**Goal:** Crashed containers are detected, restarted, and verified — without infinite loops or cascading storms.

| Task | Implementation Detail |
| :--- | :--- |
| **demo-healthy** container | Spring Boot (or FastAPI) stub: `GET /health` → `200 OK` + JSON `{cpu, memory}` |
| **demo-flaky** container | Same + `POST /chaos/toggle` to toggle 500 / timeout injection per N requests |
| **demo-crash** container | Same + `POST /chaos/crash` → `System.exit(1)` (triggers Docker restart loop) |
| `SelfHealingEngine` | Dependency check → Redisson `RLock` → flap window → dispatch restart → verify |
| `DockerRestartClient` | `docker-java` targeting `http://docker-socket-proxy:2375`; validates container name regex |
| Backoff calculator | `FIXED`: constant delay; `EXPONENTIAL`: `baseDelay * 2^(attempt-1)` capped at 300s |
| `FlapCircuitBreaker` | `RScoredSortedSet` based sliding window (see section 4.4) |
| Verification probe | 3-second grace period then 3 × verification `WebClient` probe; success → HEALTHY |
| `RecoveryController` | `POST /services/{id}/recover` (ADMIN / OPERATOR); `GET /recovery-logs` |

**End-of-day check:** Trigger `/chaos/crash` on `demo-crash`; observe: incident created → restart triggered → verified healthy → incident resolved; check `recovery_logs` table has 1 `SUCCESS` row.

---

### Day 4 — Operational Dashboard, Anomaly Detection & Test Suite

**Goal:** Complete UI for operational visibility; full automated test coverage of all 12 scenarios.

| Task | Detail |
| :--- | :--- |
| React Dashboard | Service grid with live status badges (HEALTHY green, DEGRADED amber, UNAVAILABLE red) |
| Latency sparklines | Recharts `LineChart` fed from `GET /metrics/{id}?limit=20` |
| Incident drawer | Table of active incidents; role-gated Acknowledge / Resolve buttons |
| Recovery timeline | Audit trail of restart events with timestamps and outcomes |
| SSE integration | `EventSource('/api/v1/events')` → real-time status badge updates (no polling) |
| Dashboard header | Aggregate counts: Healthy / Degraded / Down / Incidents Open |
| Anomaly Detection | `AnomalyDetector` running in-process; raises `DEGRADED` early warning before hard failure |
| **JUnit 5 Tests** | `@SpringBootTest` with Testcontainers — all 12 mandatory scenarios (see Section 9) |
| `SsrfValidatorTest` | Edge cases: IPv6, URL-encoded IPs, IDN hostnames, scheme variants |
| Concurrency test | `CountDownLatch` test fires 2 recovery calls simultaneously; asserts exactly 1 `SUCCESS` |

---

### Day 5 — Performance Benchmarks, Documentation & Demo Package

**Goal:** Evidence of scalability, complete documentation, and a reproducible demo script.

| Task | Deliverable |
| :--- | :--- |
| Benchmark runner | Script registers 10, 50, 100 services and measures probe cycle time, JVM heap, CPU |
| Benchmark targets | Use `demo-healthy` replicas with unique names, or a mock HTTP server (`MockWebServer`) |
| `PERFORMANCE.md` | Tables of results for each scale point; GC pressure notes; bottleneck analysis |
| `ARCHITECTURE.md` | Full Mermaid diagrams (architecture, state machine, ER diagram), concurrency narrative |
| `SECURITY.md` | SSRF threat model, RBAC matrix, audit log format, docker-socket-proxy lockdown |
| `README.md` | `docker-compose up -d` quickstart, default credentials, test run command, demo steps |
| Demo script | 15-minute walkthrough: healthy → flaky → crash → recover → escalate → concurrent lock |
| Final packaging | `.env.example`, all containers build from `Dockerfile` with multi-stage layered JAR |

---

## 9. Mandatory Test Scenario Matrix

| # | Scenario | Test Method | Trigger | Expected Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **1** | Healthy service monitoring | `testHealthyServiceStaysHealthy()` | Register `demo-healthy`; await 3 probe cycles | Status = `HEALTHY`; no incident created; `health_checks` table has ≥3 rows |
| **2** | Temporary / transient failure | `testTransientFailureNoRestart()` | Toggle flaky error once; re-enable | Consecutive failures increments to 1 then resets; no incident; no recovery log |
| **3** | Persistent failure → incident | `testPersistentFailureCreatesIncident()` | Keep `demo-flaky` returning 500 for N probes | Status → `UNAVAILABLE`; incident created with severity `HIGH`; downtime clock starts |
| **4** | Container crash detected | `testContainerCrashDetected()` | `POST /chaos/crash` to `demo-crash` | Probe timeout detected; incident created; self-healing triggered automatically |
| **5** | Successful auto-recovery | `testSuccessfulAutoRecovery()` | Let `demo-crash` recover after restart | Status → `HEALTHY`; incident auto-resolved; `recovery_logs` has 1 `SUCCESS` row; downtime populated |
| **6** | Max retries exhausted | `testMaxRetriesEscalates()` | Configure `demo-crash` to always exit on start | After 3 restarts in window, status → `ESCALATED`; no further restart attempts logged |
| **7** | Concurrent recovery requests | `testConcurrentRecoveryMutex()` | 2 threads call recovery API simultaneously | Exactly 1 `SUCCESS` and 1 `SUPPRESSED` in recovery_logs; Redisson lock confirmed |
| **8** | Unauthorised action | `testViewerCannotRecover()` | VIEWER JWT token calls `POST /services/{id}/recover` | HTTP 403; audit log records the rejected attempt with username and IP |
| **9** | Dependency cascade prevention | `testDependencyAbortsCascade()` | Mark service-A as UNAVAILABLE; trigger recovery on service-B (depends on A) | Recovery log shows `DEPENDENCY_ABORT`; service-B not restarted; no incident on service-B |
| **10** | Platform restart persistence | `testStatePersistedAcrossRestart()` | `docker-compose restart sentinel-backend`; re-query state | All services, incidents, metrics, and audit logs intact from PostgreSQL volume |
| **11** | SSRF endpoint blocked | `testSsrfBlockedOnRegistration()` | `POST /services` with `healthEndpoint: http://169.254.169.254/latest/meta-data/` | HTTP 422; audit log records the blocked registration attempt |
| **12** | Worker node interruption | `testWorkerFailoverOnKill()` | `docker kill sentinel-backend-2` mid-probe cycle | Redisson lock TTL expires; sentinel-backend-1 resumes monitoring; no missed probe gaps |

---

## 10. Project Directory Structure

```text
c:\RedKross\
├── docker-compose.yml                        # All 7 services
├── .env.example                              # DB pass, JWT secret, ports, SSRF CIDRs
├── README.md
├── docs/
│   ├── ARCHITECTURE.md
│   ├── SECURITY.md
│   └── PERFORMANCE.md
│
├── backend/                                  # Spring Boot 3.4 Application
│   ├── Dockerfile                            # Multi-stage build: JDK 21 → JRE 21 slim
│   ├── pom.xml
│   └── src/
│       ├── main/
│       │   ├── java/com/redkross/sentinel/
│       │   │   ├── SentinelApplication.java
│       │   │   ├── config/
│       │   │   │   ├── SecurityConfig.java      # SecurityFilterChain, CORS, CSRF
│       │   │   │   ├── RedissonConfig.java       # RedissonClient bean
│       │   │   │   ├── WebClientConfig.java      # Per-service client pool factory
│       │   │   │   └── ThreadPoolConfig.java     # Virtual thread executor bean
│       │   │   ├── controller/
│       │   │   │   ├── AuthController.java
│       │   │   │   ├── ServiceController.java
│       │   │   │   ├── IncidentController.java
│       │   │   │   ├── RecoveryController.java
│       │   │   │   ├── MetricController.java
│       │   │   │   └── SseController.java        # Server-Sent Events
│       │   │   ├── dto/                          # Request/Response DTOs with @Valid
│       │   │   │   ├── ServiceCreateRequest.java
│       │   │   │   ├── ServiceResponse.java
│       │   │   │   ├── IncidentResponse.java
│       │   │   │   └── ...
│       │   │   ├── entity/
│       │   │   │   ├── ServiceEntity.java
│       │   │   │   ├── RecoveryPolicyEntity.java
│       │   │   │   ├── HealthCheckEntity.java
│       │   │   │   ├── IncidentEntity.java
│       │   │   │   ├── RecoveryLogEntity.java
│       │   │   │   ├── AuditLogEntity.java
│       │   │   │   └── UserEntity.java
│       │   │   ├── repository/                   # Spring Data JPA
│       │   │   ├── service/
│       │   │   │   ├── ServiceManagementService.java
│       │   │   │   ├── IncidentService.java
│       │   │   │   └── AuditService.java
│       │   │   ├── engine/
│       │   │   │   ├── MonitoringScheduler.java  # Virtual-threaded scheduler
│       │   │   │   ├── HealthProber.java          # WebClient prober
│       │   │   │   ├── StatusClassifier.java      # State machine transitions
│       │   │   │   ├── SelfHealingEngine.java     # Recovery orchestrator
│       │   │   │   ├── DockerRestartClient.java   # docker-java → socket-proxy
│       │   │   │   ├── FlapCircuitBreaker.java    # Redis sliding-window
│       │   │   │   └── AnomalyDetector.java       # Welford Z-score
│       │   │   └── security/
│       │   │       ├── JwtService.java
│       │   │       ├── JwtAuthenticationFilter.java
│       │   │       └── SsrfProtectionValidator.java
│       │   └── resources/
│       │       ├── application.yml
│       │       └── db/migration/
│       │           ├── V1__initial_schema.sql
│       │           └── V2__seed_demo_users.sql
│       └── test/
│           └── java/com/redkross/sentinel/
│               ├── MandatoryScenariosTest.java   # All 12 scenarios (Testcontainers)
│               ├── SsrfValidatorTest.java
│               ├── FlapCircuitBreakerTest.java
│               └── ConcurrentRecoveryTest.java
│
├── frontend/                                 # React 18 + Vite 5
│   ├── Dockerfile
│   ├── package.json
│   ├── vite.config.ts
│   └── src/
│       ├── App.tsx
│       ├── components/
│       │   ├── ServiceCard.tsx
│       │   ├── StatusBadge.tsx
│       │   ├── LatencySparkline.tsx
│       │   ├── IncidentDrawer.tsx
│       │   └── RecoveryTimeline.tsx
│       ├── pages/
│       │   ├── Dashboard.tsx
│       │   ├── Incidents.tsx
│       │   ├── AuditLogs.tsx
│       │   └── Settings.tsx
│       └── api/
│           └── client.ts                     # Axios + JWT interceptor + SSE
│
├── demo-services/
│   ├── demo-healthy/                         # Always returns 200 OK
│   │   ├── Dockerfile
│   │   └── src/main/java/...HealthyApp.java
│   ├── demo-flaky/                           # Toggleable 500 injection
│   │   ├── Dockerfile
│   │   └── src/main/java/...FlakyApp.java
│   └── demo-crash/                           # /chaos/crash → System.exit(1)
│       ├── Dockerfile
│       └── src/main/java/...CrashApp.java
│
└── benchmark/
    └── benchmark_runner.py                   # Registers N services, measures probe cycle
```

---

## 11. Key `pom.xml` Dependencies

```xml
<dependencies>
    <!-- Spring Boot Core -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-validation</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-security</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-data-jpa</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-webflux</artifactId>  <!-- WebClient -->
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-actuator</artifactId>
    </dependency>

    <!-- Database -->
    <dependency>
        <groupId>org.postgresql</groupId>
        <artifactId>postgresql</artifactId>
        <scope>runtime</scope>
    </dependency>
    <dependency>
        <groupId>org.flywaydb</groupId>
        <artifactId>flyway-core</artifactId>
    </dependency>
    <dependency>
        <groupId>io.hypersistence</groupId>
        <artifactId>hypersistence-utils-hibernate-63</artifactId>
        <version>3.9.0</version>  <!-- JSONB type mapping -->
    </dependency>

    <!-- Redis & Distributed Co-ordination -->
    <dependency>
        <groupId>org.redisson</groupId>
        <artifactId>redisson-spring-boot-starter</artifactId>
        <version>3.37.0</version>
    </dependency>

    <!-- JWT -->
    <dependency>
        <groupId>io.jsonwebtoken</groupId>
        <artifactId>jjwt-api</artifactId>
        <version>0.12.6</version>
    </dependency>
    <dependency>
        <groupId>io.jsonwebtoken</groupId>
        <artifactId>jjwt-impl</artifactId>
        <version>0.12.6</version>
        <scope>runtime</scope>
    </dependency>

    <!-- Docker Management -->
    <dependency>
        <groupId>com.github.docker-java</groupId>
        <artifactId>docker-java-transport-httpclient5</artifactId>
        <version>3.4.0</version>
    </dependency>

    <!-- Testing -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-test</artifactId>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>org.testcontainers</groupId>
        <artifactId>postgresql</artifactId>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>com.redis</groupId>
        <artifactId>testcontainers-redis</artifactId>
        <version>2.2.2</version>
        <scope>test</scope>
    </dependency>
</dependencies>
```

---

## 12. `docker-compose.yml` Skeleton

```yaml
version: "3.9"

services:
  sentinel-db:
    image: postgres:16-alpine
    environment:
      POSTGRES_DB: sentinel
      POSTGRES_USER: sentinel
      POSTGRES_PASSWORD: ${DB_PASSWORD}
    volumes:
      - pgdata:/var/lib/postgresql/data
    networks: [sentinel-data]
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U sentinel"]
      interval: 5s
      retries: 10

  sentinel-redis:
    image: redis:7-alpine
    command: redis-server --requirepass ${REDIS_PASSWORD}
    volumes:
      - redisdata:/data
    networks: [sentinel-data]

  docker-socket-proxy:
    image: tecnativa/docker-socket-proxy:0.1.2
    environment:
      CONTAINERS: 1
      POST: 1
      EXEC: 0
      SERVICES: 0
    volumes:
      - /var/run/docker.sock:/var/run/docker.sock:ro
    networks: [sentinel-internal]

  sentinel-backend:
    build: ./backend
    environment:
      SPRING_DATASOURCE_URL: jdbc:postgresql://sentinel-db:5432/sentinel
      SPRING_DATASOURCE_PASSWORD: ${DB_PASSWORD}
      SPRING_DATA_REDIS_HOST: sentinel-redis
      SPRING_DATA_REDIS_PASSWORD: ${REDIS_PASSWORD}
      DOCKER_PROXY_HOST: http://docker-socket-proxy:2375
      JWT_SECRET: ${JWT_SECRET}
      SENTINEL_SSRF_ALLOWED_CIDRS: 172.28.0.0/16
    depends_on:
      sentinel-db: { condition: service_healthy }
      sentinel-redis: { condition: service_started }
    networks: [sentinel-data, sentinel-internal, sentinel-frontend]
    ports:
      - "8080:8080"

  sentinel-frontend:
    build: ./frontend
    environment:
      VITE_API_BASE_URL: http://localhost:8080
    ports:
      - "5173:80"
    networks: [sentinel-frontend]

  demo-healthy:
    build: ./demo-services/demo-healthy
    networks: [sentinel-internal]

  demo-flaky:
    build: ./demo-services/demo-flaky
    networks: [sentinel-internal]

  demo-crash:
    build: ./demo-services/demo-crash
    restart: on-failure:5
    networks: [sentinel-internal]

networks:
  sentinel-data:
    driver: bridge
  sentinel-internal:
    driver: bridge
    ipam:
      config: [{ subnet: 172.28.0.0/16 }]
  sentinel-frontend:
    driver: bridge

volumes:
  pgdata:
  redisdata:
```

---

> [!TIP]
> **Recommended daily verification commands:**
> - `docker-compose logs -f sentinel-backend` — tail backend for probe cycles and state transitions
> - `psql -U sentinel -d sentinel -c "SELECT name, status, consecutive_failures FROM services;"` — confirm state machine
> - `psql -U sentinel -d sentinel -c "SELECT * FROM incidents ORDER BY detection_time DESC LIMIT 5;"` — verify incident creation
> - `redis-cli KEYS "lock:*"` — confirm distributed locks are actively managed
