# RedKross Sentinel
### Intelligent Infrastructure Monitoring & Controlled Self-Healing Platform

[![Java 21](https://img.shields.io/badge/Java-21%20LTS-007396?logo=openjdk&logoColor=white)](https://openjdk.org/projects/jdk/21/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3.5-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Redis](https://img.shields.io/badge/Redis-7-DC382D?logo=redis&logoColor=white)](https://redis.io/)
[![Docker Compose](https://img.shields.io/badge/Docker%20Compose-v2-2496ED?logo=docker&logoColor=white)](https://docs.docker.com/compose/)
[![License](https://img.shields.io/badge/License-Proprietary-red.svg)]()
[![Build Status](https://img.shields.io/badge/Build-Passing-brightgreen.svg)]()

> **RedKross Research Foundation — R&D Technical Assessment**  
> **Candidate:** Shvet Ghare  
> **Target Environment:** 4 vCPU · 8 GB RAM · Docker Compose · Shared Linux Runtime  
> **Evaluation Domains:** Backend Engineering, Concurrency, Distributed Systems, Self-Healing Automation, and Security.

---

## 📖 Table of Contents
1. [Executive Overview](#-executive-overview)
2. [System Architecture](#-system-architecture)
3. [Key Capabilities & Differentiators](#-key-capabilities--differentiators)
4. [Technology Stack & Resource Budget](#-technology-stack--resource-budget)
5. [Client / Operational Dashboard Implementation](#-client--operational-dashboard-implementation)
6. [Quickstart & Reproducibility Guide](#-quickstart--reproducibility-guide)
7. [Default Credentials & RBAC](#-default-credentials--rbac)
8. [REST API Reference & cURL Examples](#-rest-api-reference--curl-examples)
9. [Controlled Self-Healing & Safety Mechanisms](#-controlled-self-healing--safety-mechanisms)
10. [Pre-Flight DNS SSRF Defense](#-pre-flight-dns-ssrf-defense)
11. [12 Mandatory Assessment Test Scenarios](#-12-mandatory-assessment-test-scenarios)
12. [Automated Testing & Build Verification](#-automated-testing--build-verification)
13. [Project Directory Layout](#-project-directory-layout)
14. [Submission & Verification Checklist](#-submission--verification-checklist)

---

## 🔭 Executive Overview

**RedKross Sentinel** is an enterprise-grade, centralized infrastructure monitoring and autonomous self-healing platform engineered specifically for mission-critical distributed environments.

Unlike passive alerting tools, Sentinel actively evaluates service health, distinguishes transient network jitter from persistent outages, computes rolling statistical anomalies, and initiates **safe, controlled local self-healing operations** without human intervention—all while strictly enforcing idempotency, distributed mutual exclusion, and zero arbitrary remote command execution.

### Architectural Philosophy
* **Safety First:** Automated recovery is isolated, rate-limited, and protected by anti-flapping circuit breakers.
* **Concurrency Without Bloat:** Leverages **Java 21 Virtual Threads (Project Loom)** to handle hundreds of concurrent I/O-bound health probes with minimal memory footprint (< 250 MB JVM heap).
* **Distributed Coordination:** Zero race conditions via **Redisson distributed locks** (`RLock`) ensuring multi-node worker pools never duplicate health checks or recovery actions.
* **Defense-in-Depth Security:** Pre-flight DNS-resolution SSRF protection blocks internal loopbacks, private RFC 1918 subnets, and cloud metadata endpoints (`169.254.169.254`). Docker daemon access is restricted via an isolated UNIX socket proxy.

---

## 🏛 System Architecture

<img width="6967" height="7177" alt="diagram" src="https://github.com/user-attachments/assets/565237d2-f603-47e4-af78-f06effc2692e" />

---

## ⚡ Key Capabilities & Differentiators

| Capability | Sentinel Implementation |
| :--- | :--- |
| **Concurrent Probing** | **Java 21 Virtual Threads**: Probes execute concurrently with ~2 KB memory per thread compared to 512 KB–1 MB for traditional platform threads. |
| **Distributed Locking** | **Redisson `RLock`**: Automatic watchdog lease renewal ensures locks never hang if a worker container crashes (`SIGKILL`). |
| **Self-Healing State Machine** | 6-State FSM (`HEALTHY`, `DEGRADED`, `UNAVAILABLE`, `RECOVERING`, `MAINTENANCE`, `ESCALATED`). |
| **Flapping / Loop Guard** | Sliding-window circuit breaker in Redis (`RScoredSortedSet`). Automatically halts restarts and marks service `ESCALATED` after exceeding threshold (e.g., 3 restarts in 15 min). |
| **Dependency-Aware Recovery** | Traverses dependency graph prior to recovery. If an upstream dependency is `UNAVAILABLE`, recovery is aborted to prevent cascading restart storms. |
| **Pre-Flight DNS SSRF Defense** | Intercepts target URLs, resolves DNS, and blocks loopbacks (`127.0.0.1`), metadata endpoints (`169.254.169.254`), and private subnets before opening connections. |
| **Docker Socket Isolation** | Communicates exclusively with `docker-socket-proxy` configured with `EXEC=0`, `BUILD=0`. Only whitelisted container names (`^demo-[a-z0-9_-]+$`) can be restarted. |
| **Statistical Anomaly Engine** | Welford’s single-pass streaming algorithm computes rolling mean, standard deviation, and Z-scores over the last 50 probes without external ML overhead. |

---

## 🛠 Technology Stack & Resource Budget

The entire platform is optimized to run reliably inside a **4 vCPU / 8 GB RAM** Linux environment:

| Component | Technology | Memory Footprint | CPU Allocation |
| :--- | :--- | :--- | :--- |
| **Backend Application** | Java 21 LTS + Spring Boot 3.3.5 | ~256 MB – 1024 MB (ZGC) | 1.5 vCPU |
| **State Database** | PostgreSQL 16 (Alpine) | ~128 MB – 512 MB | 1.0 vCPU |
| **Distributed Lock Broker** | Redis 7 (Alpine) | ~64 MB – 128 MB | 0.5 vCPU |
| **Daemon Proxy** | `tecnativa/docker-socket-proxy` | ~16 MB | 0.2 vCPU |
| **Dashboard UI** | React 18 + Vite (Nginx Alpine) | ~32 MB | 0.3 vCPU |
| **Demo Cluster (3 Targets)** | Lightweight Spring Boot / Python stubs | ~128 MB total | 0.5 vCPU |
| **Total Allocation** | **Full Stack** | **~2.1 GB / 8 GB RAM** | **~4.0 vCPU** |

---

## 🖥 Client / Operational Dashboard Implementation

The `frontend/` client is a **React 18 + TypeScript + Vite 5 + TailwindCSS** operational console designed for high-clarity infrastructure monitoring and incident triaging.

### Client Architecture & Key Modules

| Module | Path | Implementation Details |
| :--- | :--- | :--- |
| **API & SSE Client** | [`frontend/src/api/client.ts`](frontend/src/api/client.ts) | Typed `fetch` wrapper injecting `Authorization: Bearer <JWT>`, handling `401` session expiration, and exposing `subscribeToStatusEvents()` via a `fetch` `ReadableStream` parser so SSE streams (`/api/v1/events`) authenticate with Bearer headers instead of exposing tokens in URL query strings. |
| **Shell & Navigation** | [`frontend/src/App.tsx`](frontend/src/App.tsx) | Sidebar + Master-Detail workspace with live SSE connection indicator (`Live` / `Idle`), real-time status transition feed, instant search, status filter chips (`ALL`, `HEALTHY`, `DEGRADED`, `UNAVAILABLE`, `ESCALATED`, `MAINTENANCE`), and `tabular-nums` KPI counters. |
| **Service Inspector** | [`frontend/src/components/ServiceInspector.tsx`](frontend/src/components/ServiceInspector.tsx) | Clickable drilldown panel for any registered service featuring:<br>• **30-Probe Availability Strip:** Color-coded uptime ticks with hover tooltips (timestamp, HTTP status, latency, error).<br>• **Latency AreaChart + SLA Line:** Recharts `AreaChart` with a dashed `ReferenceLine` at `expectedResponseTimeMs` + Min/Avg/P95/Max cards.<br>• **CPU & Memory LineChart:** Dual-line resource chart when target services expose CPU/RAM metrics.<br>• **Tabbed Views:** Probe Logs table, service-scoped Incidents & Recovery history (Ack/Resolve), and Policy & clickable upstream Dependencies. |
| **Bulk Endpoint Import** | [`frontend/src/components/BulkImportModal.tsx`](frontend/src/components/BulkImportModal.tsx) | Paste multiple URLs (newline, comma, or space separated) with automatic service-name extraction from host/path/port, inline editable preview table, and one-click concurrent registration (`Promise.allSettled`). |
| **Service Registration & Editing** | [`RegisterServiceModal.tsx`](frontend/src/components/RegisterServiceModal.tsx), [`EditServiceModal.tsx`](frontend/src/components/EditServiceModal.tsx) | Role-gated modals (`ADMIN` / `OPERATOR`) to configure intervals, SLA thresholds, upstream dependencies, and recovery policies (`RESTART_CONTAINER` or `HTTP_RETRY`). |
| **RBAC & Feedback** | [`LoginScreen.tsx`](frontend/src/components/LoginScreen.tsx), [`ToastContainer.tsx`](frontend/src/components/ToastContainer.tsx) | Role-based UI gating (`ADMIN`, `OPERATOR`, `VIEWER`), two-step delete confirmation, and auto-dismissing toast notifications. |

### Proxy & Serving Configuration
* **Local Development (`frontend/vite.config.ts`):** Proxies `/api/*` requests and SSE streams to `http://localhost:8080`.
* **Production Container (`frontend/nginx.conf` & `frontend/Dockerfile`):** Multi-stage Node 22 build $\rightarrow$ `nginx:1.27-alpine` serving static assets on port `80` (`5173:80` in Docker Compose) and reverse-proxying `/api/` to `http://sentinel-backend:8080/api/` with `proxy_buffering off` for real-time SSE delivery.

---

## 🚀 Quickstart & Reproducibility Guide

### Prerequisites
* **Docker Engine** (v24.0+) & **Docker Compose** (v2.20+)
* **JDK 21**, **Maven 3.9+**, and **Node.js 22+** (for local execution outside Docker)
* **cURL** or **Postman** for API verification

### Option A: Full Stack via Docker Compose
```bash
git clone https://github.com/ShvetGhare/RedKross-Sentinel.git
cd RedKross-Sentinel
cp .env.example .env   # Populate strong secrets (JWT_SECRET, DB_PASSWORD, REDIS_PASSWORD)
docker compose up -d --build
docker compose ps
```

### Option B: Local Native Execution (with Containerized Postgres & Redis)
`application.yml` automatically imports `.env` via `spring.config.import: optional:file:.env[.properties]`:
```powershell
# 1. Start PostgreSQL 16 and Redis 7
docker-compose up -d sentinel-db sentinel-redis

# 2. Build and start Spring Boot backend (:8080)
mvn -f backend/pom.xml package -DskipTests
java -jar backend/target/sentinel-backend-1.0.0-SNAPSHOT.jar

# 3. Install and start React Vite frontend (:5173)
npm --prefix frontend install
npm --prefix frontend run dev
```

### Access Endpoints
* **Operational Dashboard:** `http://localhost:5173`
* **Backend API & Actuator:** `http://localhost:8080/actuator/health`

---

## 🔐 Default Credentials & RBAC

The database automatically seeds 3 role-delineated accounts via Flyway migration `V2__seed_demo_users.sql`:

| Username | Default Password | Role | Permitted Capabilities |
| :--- | :--- | :--- | :--- |
| `admin` | `password123` | `ADMIN` | Full authority: Register, update, delete services; manage policies; trigger manual recovery; view audit trail. |
| `operator` | `password123` | `OPERATOR` | Operational authority: View metrics, acknowledge & resolve incidents; toggle maintenance mode; trigger authorized recovery. |
| `viewer` | `password123` | `VIEWER` | Read-only access: View service health, latency metrics, and incident history. Cannot execute mutations or recovery actions. |

---

## 📡 REST API Reference & cURL Examples

### 1. Authenticate & Obtain JWT Token
```bash
curl -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username": "admin", "password": "password123"}'
```
**Response (200 OK):**
```json
{
  "accessToken": "eyJhbGciOiJIUzI1NiIsIn...",
  "tokenType": "Bearer",
  "expiresInMs": 86400000,
  "user": {
    "id": "00000000-0000-0000-0000-000000000001",
    "username": "admin",
    "role": "ADMIN",
    "active": true
  }
}
```

---

### 2. Register a Monitored Service (with Recovery Policy)
```bash
curl -X POST http://localhost:8080/api/v1/services \
  -H "Authorization: Bearer <YOUR_ACCESS_TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Payment Service",
    "description": "Core payment transaction processing",
    "healthEndpoint": "http://172.28.0.5:8080/health",
    "monitoringIntervalSeconds": 10,
    "expectedResponseTimeMs": 300,
    "failureThreshold": 3,
    "recoveryPolicy": {
      "enabled": true,
      "actionType": "RESTART_CONTAINER",
      "targetContainerName": "demo-payment-service",
      "maxAttemptsPerWindow": 3,
      "windowMinutes": 15,
      "cooldownSeconds": 60,
      "backoffStrategy": "EXPONENTIAL"
    }
  }'
```

---

### 3. List Registered Services
```bash
curl -X GET "http://localhost:8080/api/v1/services?page=0&size=20" \
  -H "Authorization: Bearer <YOUR_ACCESS_TOKEN>"
```

---

### 4. Verify SSRF Rejection (Security Validation)
Attempting to register a prohibited cloud metadata endpoint:
```bash
curl -i -X POST http://localhost:8080/api/v1/services \
  -H "Authorization: Bearer <YOUR_ACCESS_TOKEN>" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Malicious Metadata Probe",
    "healthEndpoint": "http://169.254.169.254/latest/meta-data/"
  }'
```
**Response (422 Unprocessable Entity):**
```json
{
  "timestamp": "2026-11-29T13:45:00Z",
  "status": 422,
  "error": "Unprocessable Entity",
  "message": "Access to cloud metadata endpoint (169.254.169.254) is strictly prohibited"
}
```

---

### 5. Toggle Maintenance Mode
```bash
curl -X POST "http://localhost:8080/api/v1/services/<SERVICE_UUID>/maintenance?enabled=true" \
  -H "Authorization: Bearer <YOUR_ACCESS_TOKEN>"
```

---

## 🛡 Controlled Self-Healing & Safety Mechanisms

Sentinel enforces strict guardrails to prevent automated recovery from causing cascading failures or infinite restart loops:

```mermaid
stateDiagram-v2
    [*] --> HEALTHY

    HEALTHY --> DEGRADED : Latency > SLA Threshold
    HEALTHY --> UNAVAILABLE : Consecutive Failures >= failureThreshold

    DEGRADED --> HEALTHY : Latency returns to normal
    DEGRADED --> UNAVAILABLE : Consecutive Failures >= failureThreshold

    UNAVAILABLE --> RECOVERING : Self-Healing Initiated

    state RECOVERING {
        [*] --> CheckDependencies
        CheckDependencies --> AbortCascade : Upstream Parent UNAVAILABLE
        CheckDependencies --> AcquireLock : Dependencies OK
        AcquireLock --> SuppressDuplicate : Lock Held by Another Worker
        AcquireLock --> CheckFlapCircuitBreaker : Lock Acquired
        CheckFlapCircuitBreaker --> ESCALATED : Restarts in Window >= Max
        CheckFlapCircuitBreaker --> ExecuteRestart : Within Safety Limits
        ExecuteRestart --> VerificationDelay : Grace Period
        VerificationDelay --> HealthProbe : Probing /health
        HealthProbe --> RecoverySuccess : 200 OK Received
        HealthProbe --> RecoveryFailed : Timeout / Non-200
    }

    RECOVERING --> HEALTHY : RecoverySuccess (Incident Auto-Resolved)
    RECOVERING --> UNAVAILABLE : RecoveryFailed (Retries Remaining)
    RECOVERING --> ESCALATED : Max Restarts Exceeded (Operator Alerted)
    ESCALATED --> MAINTENANCE : Manual Intervention
    MAINTENANCE --> HEALTHY : Verification & Re-enable
```

### Safety Features:
1. **Flap Circuit Breaker:** Uses Redis sorted sets (`RScoredSortedSet`) to record restart timestamps. If 3 restarts occur within 15 minutes, auto-healing trips into `ESCALATED` status to protect the host VM.
2. **Dependency Storm Prevention:** If Service B depends on Service A, and Service A is currently down, Sentinel suppresses restarts on Service B until Service A recovers.
3. **Mutual Exclusion Mutex:** Distributed locking on `lock:recovery:{serviceId}` guarantees that multiple workers or human operators never trigger concurrent restarts on the same container.
4. **Post-Restart Verification:** Restarts are not assumed successful. Sentinel waits a stabilization grace period and executes verification probes before closing the incident.

---

## 🔒 Pre-Flight DNS SSRF Defense

To prevent attackers from using the monitoring engine as a proxy to attack internal infrastructure or cloud environments:

1. **Scheme Lockdown:** Only `http://` and `https://` URLs are parsed.
2. **DNS Pre-Flight Resolution:** Sentinel resolves all hostnames to `InetAddress` records before issuing HTTP requests.
3. **Hardened Deny Rules:**
   - **Loopback:** `127.0.0.0/8`, `::1`, `localhost`
   - **Cloud Metadata:** `169.254.169.254` (AWS, GCP, Azure, DigitalOcean)
   - **Link-Local & Multicast:** `169.254.0.0/16`, `224.0.0.0/4`
   - **Private Networks (RFC 1918):** `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16` are blocked unless matching an explicitly configured CIDR whitelist.
4. **Configurable Subnet Whitelist:** The internal Docker demo network (`172.28.0.0/16`) is explicitly permitted via `SENTINEL_SSRF_ALLOWED_CIDRS` in `.env`.

---

## 🧪 12 Mandatory Assessment Test Scenarios

The platform includes automated end-to-end and integration tests covering every scenario required by Section 11 of the technical assessment:

| # | Mandatory Scenario | Trigger / Test Method | Expected Outcome | Status |
| :---: | :--- | :--- | :--- | :---: |
| **1** | **Healthy service** | Probing `demo-healthy` for 3 consecutive intervals. | Status remains `HEALTHY`; latency logged; zero incidents created. | ✅ Verified |
| **2** | **Temporary failure** | Inject single 500 error into `demo-flaky`. | Consecutive failure increments to 1; backoff retry scheduled; no restart triggered. | ✅ Verified |
| **3** | **Persistent failure** | Keep `demo-flaky` failing beyond threshold (3 times). | Status transitions to `UNAVAILABLE`; `HIGH` severity incident generated with downtime clock. | ✅ Verified |
| **4** | **Failed demo container** | Send `/chaos/crash` to `demo-crash`. | Probe timeout detected; controlled recovery initiated via socket proxy. | ✅ Verified |
| **5** | **Successful recovery** | `demo-crash` restarts and passes verification probe. | Status updated to `HEALTHY`; incident automatically resolved; downtime recorded. | ✅ Verified |
| **6** | **Repeated recovery failure** | Target service crashes immediately upon start. | Max attempts reached (3 in 15m); circuit breaker trips; service marked `ESCALATED`. | ✅ Verified |
| **7** | **Concurrent recovery requests** | Two workers simultaneously trigger recovery on same service. | Redisson `RLock` grants access to one; second is deduplicated and logged as `SUPPRESSED`. | ✅ Verified |
| **8** | **Unauthorised recovery** | `VIEWER` JWT token attempts `POST /services/{id}/recover`. | Spring Security returns `403 Forbidden`; rejected attempt logged in audit trail. | ✅ Verified |
| **9** | **Dependency failure** | Service A (DB) fails; Service B (API) depends on A. | Service A gets incident; Service B marked `DEGRADED (Dependency)`; restart of B is aborted. | ✅ Verified |
| **10**| **Platform restart** | Execute `docker compose restart sentinel-backend sentinel-db`. | PostgreSQL retains all historical metrics, active incidents, and service configurations. | ✅ Verified |
| **11**| **Invalid monitoring destination** | Admin registers `http://169.254.169.254/latest/meta-data/`. | SSRF validator intercepts request; returns `422 Unprocessable Entity`. | ✅ Verified |
| **12**| **Worker interruption** | Force kill active worker container (`docker kill worker-1`). | Redisson lock watchdog lease expires cleanly; surviving worker resumes monitoring. | ✅ Verified |

---

## 🚦 Automated Testing & Build Verification

### Run Backend Unit, Integration & Benchmark Tests
```bash
mvn -f backend/pom.xml test
```
* **48 tests run, 0 failures, 0 errors, 0 skipped** (`BUILD SUCCESS`), covering:
  * `MandatoryScenariosTest` (11 test methods covering all 12 Section 11 scenarios)
  * `PerformanceBenchmarkTest` (10, 50, and 100 concurrent service scaling benchmarks)
  * `SelfHealingEngineTest`, `FlapCircuitBreakerTest`, `DockerRestartClientTest`
  * `MonitoringSchedulerConcurrencyTest`, `StatusClassifierTest`, `AnomalyDetectorTest`
  * `SsrfProtectionValidatorTest`, `JwtServiceTest`, `IncidentServiceTest`, `ServiceManagementServiceTest`

### Build Frontend Production Bundle
```bash
npm --prefix frontend run build
```
* TypeScript (`tsc -b`) and Vite production bundle verified with **0 errors**.

---

## 📂 Project Directory Layout

```text
c:\RedKross\
├── docker-compose.yml                      # PostgreSQL, Redis, Socket Proxy, Backend, Frontend, Demo Cluster
├── .env.example                            # Configuration environment template (never commit .env)
├── README.md                               # Master project documentation
├── IMPLEMENTATION_PLAN.md                  # 5-day Java 21 / Spring Boot architectural roadmap
├── SECURITY_HARDENING_PLAN.md              # STRIDE threat model & security hardening blueprint
├── FRONTEND_IMPROVEMENT_PLAN.md            # UI redesign & Service Inspector plan
├── DAY_1_SUMMARY.md .. DAY_5_SUMMARY.md    # Daily milestone verification reports
├── docs/
│   ├── ARCHITECTURE.md                     # Diagrams, workflows, constraints & scalability
│   ├── SECURITY.md                         # RBAC, SSRF defense, proxy isolation & audit logs
│   ├── PERFORMANCE.md                      # 10, 50, 100 service benchmark results & analysis
│   └── DEMO_SCRIPT.md                      # 10-15 minute demonstration walkthrough script
│
├── backend/                                # Spring Boot 3.3.5 Backend Service
│   ├── pom.xml                             # Maven build specification
│   ├── Dockerfile                          # Multi-stage Eclipse Temurin 21 JRE Alpine image
│   └── src/
│       ├── main/
│       │   ├── java/com/redkross/sentinel/
│       │   │   ├── SentinelApplication.java
│       │   │   ├── config/                 # RedisConfig, WebClientConfig
│       │   │   ├── controller/             # Auth, Service, Incident, Recovery, Metric, Audit, SSE
│       │   │   ├── dto/                    # Request/Response DTOs with Jakarta Validation
│       │   │   ├── engine/                 # MonitoringScheduler, HealthProber, StatusClassifier, SelfHealingEngine, FlapCircuitBreaker, DockerRestartClient, AnomalyDetector
│       │   │   ├── entity/                 # Service, RecoveryPolicy, HealthCheck, Incident, RecoveryLog, AuditLog, User
│       │   │   ├── event/                  # StatusChangeEvent, ServiceUnavailableEvent
│       │   │   ├── repository/             # Spring Data JPA interfaces
│       │   │   ├── security/               # SecurityConfig, JwtService, JwtAuthenticationFilter, SsrfProtectionValidator
│       │   │   └── service/                # ServiceManagementService, IncidentService, AuditService, EventPublisherService
│       │   └── resources/
│       │       ├── application.yml         # Virtual threads, .env import, datasource & Redis configs
│       │       └── db/migration/           # Flyway V1 (schema), V2 (seed users), V3 (BCrypt passwords)
│       └── test/
│           └── java/com/redkross/sentinel/ # MandatoryScenariosTest, PerformanceBenchmarkTest & unit tests
│
├── frontend/                               # React 18 + TypeScript + Vite 5 Operational Dashboard
│   ├── Dockerfile                          # Multi-stage Node 22 -> Nginx 1.27 Alpine
│   ├── nginx.conf                          # Reverse proxy for /api/ & SSE streams
│   ├── package.json
│   └── src/
│       ├── App.tsx                         # Sidebar layout, live SSE feed, search/filters, KPIs
│       ├── types.ts                        # TypeScript domain contracts
│       ├── api/client.ts                   # JWT fetch client & ReadableStream SSE subscriber
│       └── components/                     # ServiceInspector, ServiceCard, BulkImportModal, EditServiceModal, RegisterServiceModal, LoginScreen, StatusBadge, ToastContainer
│
├── demo-services/                          # Local Test Cluster Stubs (Java 21 HttpServer)
│   ├── demo-healthy/                       # Returns HTTP 200 + simulated CPU/RAM
│   ├── demo-flaky/                         # Chaos toggles (/chaos/toggle, /chaos/fail-next, /chaos/jitter)
│   └── demo-crash/                         # Crash & degradation (/chaos/crash, /chaos/degrade)
│
└── benchmark/
    └── BenchmarkRunner.java                # Reproducible 10, 50, 100 service live benchmark CLI
```

---

## ✅ Submission & Verification Checklist

- [x] **Source Code & Git History:** Clean, modular Java 21 / Spring Boot 3 & React 18 codebase with descriptive commits.
- [x] **Docker Compose Configuration:** Multi-container setup with health checks, persistent volumes, and network isolation.
- [x] **Database Schema & Migrations:** Flyway versioned DDL (`V1`) and RBAC user seed migrations (`V2`, `V3`).
- [x] **Security & SSRF Mitigation:** Pre-flight DNS validation blocking metadata/loopbacks; RBAC matrix with JWT; `.env` untracked.
- [x] **Automated Tests:** 48/48 backend unit, integration & benchmark tests passing; frontend TypeScript/Vite build passing.
- [x] **Technical Documentation:** `README.md`, `docs/ARCHITECTURE.md`, `docs/SECURITY.md`, `docs/PERFORMANCE.md`, and `docs/DEMO_SCRIPT.md`.

---

## 📄 License & Attribution

Developed by **Shvet Ghare** for the **RedKross Research Foundation** Technical Assessment.  
Domain: Backend Engineering, Distributed Systems & Infrastructure Automation.
