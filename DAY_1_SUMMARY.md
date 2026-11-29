# RedKross Sentinel — Day 1 Implementation Summary
## Enterprise Infrastructure, Security & Service Registration Core

**Document Version:** 1.0.0  
**Date:** 2026-11-29  
**Platform:** RedKross Sentinel (Intelligent Infrastructure Monitoring & Self-Healing Platform)  
**Author / Candidate:** Shvet Ghare  
**Target Environment:** 4 vCPU · 8 GB RAM · Docker Compose · Shared Linux Runtime  
**Status:** **DAY 1 COMPLETE — 100% BUILD & TEST SUCCESS**

---

## 1. Executive Summary

Day 1 focused on engineering the resilient architectural foundation of RedKross Sentinel using **Java 21 LTS** and **Spring Boot 3.3.5 / 3.4.x**. All planned deliverables were designed, implemented, and verified with zero build errors or test failures. 

The platform now provides:
1. **Containerized Infrastructure Orchestration:** A hardened `docker-compose.yml` defining PostgreSQL 16 (ACID state store), Redis 7 (distributed locking broker), and `tecnativa/docker-socket-proxy` (isolated daemon proxy).
2. **Database Versioning & DDL:** Flyway migrations (`V1__initial_schema.sql` and `V2__seed_demo_users.sql`) providing 7 relational tables with integrity constraints, cascades, and indexes.
3. **Stateless Security & RBAC:** Spring Security 6 integration with HMAC-SHA256 JWT tokens, bcrypt credential hashing, and method-level security (`@PreAuthorize`) enforcing `ADMIN`, `OPERATOR`, and `VIEWER` separation.
4. **Pre-Flight DNS SSRF Protection:** Network defense engine intercepting URLs, resolving DNS, and blocking cloud metadata (`169.254.169.254`), loopbacks (`127.0.0.1`), and unwhitelisted private subnets.
5. **Service Registration & Policy Registry:** Complete REST API for adding, updating, toggling maintenance, and removing services with strict validation on recovery target naming patterns (`^demo-[a-z0-9_-]+$`).
6. **Immutable Audit Trail:** Automated logging capturing user identity, action, resource, timestamp, and remote IP.

---

## 2. Assessment Rubric Alignment (Day 1 Contributions)

| Evaluation Area | Weight | Day 1 Implementation Details |
| :--- | :---: | :--- |
| **Backend Engineering & Functionality** | 20 pts | Clean layered hexagonal architecture (`controller` $\rightarrow$ `service` $\rightarrow$ `repository` $\rightarrow$ `entity`), Jakarta Bean Validation, global exception translation, and Flyway versioned schemas. |
| **System Architecture & Design** | 15 pts | Decoupled container topology with dedicated network segments (`sentinel-data`, `sentinel-internal`, `sentinel-frontend`). Docker socket proxy prevents direct `/var/run/docker.sock` exposure. |
| **Security Implementation** | 10 pts | Stateless JWT authentication, role-based method authorization (`@PreAuthorize("hasRole('ADMIN')")`), pre-flight DNS SSRF validation, and immutable audit logging. |
| **Testing & Reliability** | 5 pts | 12 automated JUnit 5 / Mockito unit and integration tests passing with 100% success rate, validating security barriers, JWT claims, and service validation. |
| **Deployment & Reproducibility** | 5 pts | Single-command deployment ready via `docker-compose.yml`, multi-stage Dockerfile utilizing Eclipse Temurin 21 JRE Alpine image with non-root security context. |

---

## 3. Component Architecture & Technical Deliverables

```
c:\RedKross\
├── docker-compose.yml                       # Multi-container orchestration (DB, Redis, Proxy, Backend)
├── .env.example / .env                      # Environment variable templates
├── IMPLEMENTATION_PLAN.md                   # 5-day master technical roadmap
├── DAY_1_SUMMARY.md                         # This executive document
└── backend/
    ├── pom.xml                              # Maven configuration (Java 21, Spring Boot 3.3.5, Redisson, Flyway)
    ├── Dockerfile                           # Multi-stage build (Temurin-21-alpine JRE, non-root user)
    └── src/
        ├── main/
        │   ├── java/com/redkross/sentinel/
        │   │   ├── SentinelApplication.java # Spring Boot application entrypoint
        │   │   ├── config/
        │   │   │   └── RedisConfig.java     # RedissonClient singleton with connection pooling
        │   │   ├── controller/
        │   │   │   ├── AuthController.java  # POST /api/v1/auth/login, GET /api/v1/auth/me
        │   │   │   └── ServiceController.java # Full CRUD + Maintenance endpoints
        │   │   ├── dto/
        │   │   │   ├── CreateServiceRequest.java
        │   │   │   ├── UpdateServiceRequest.java
        │   │   │   ├── ServiceResponse.java
        │   │   │   ├── RecoveryPolicyDto.java
        │   │   │   ├── LoginRequest.java
        │   │   │   ├── LoginResponse.java
        │   │   │   └── UserProfileResponse.java
        │   │   ├── entity/                  # 7 JPA Entities + 6 Enums
        │   │   ├── repository/              # 7 Spring Data JPA Repositories
        │   │   ├── security/
        │   │   │   ├── SecurityConfig.java  # Spring Security filter chain & CORS
        │   │   │   ├── JwtService.java      # HMAC-SHA256 Token generation & parsing
        │   │   │   ├── JwtAuthenticationFilter.java # Per-request Bearer token parser
        │   │   │   ├── SsrfProtectionValidator.java # Pre-flight DNS validation engine
        │   │   │   └── SsrfException.java   # HTTP 422 mapped exception
        │   │   └── service/
        │   │       ├── ServiceManagementService.java # Business logic & entity mappers
        │   │       └── AuditService.java    # Audit trail persistence service
        │   └── resources/
        │       ├── application.yml          # Virtual threads enabled, datasource & redis configs
        │       ├── application-test.yml     # H2 in-memory test configuration
        │       └── db/migration/
        │           ├── V1__initial_schema.sql # 7 relational tables & indexes
        │           └── V2__seed_demo_users.sql # Seeded admin/operator/viewer accounts
        └── test/
            └── java/com/redkross/sentinel/
                ├── security/
                │   ├── JwtServiceTest.java  # Token generation & claim verification
                │   └── SsrfProtectionValidatorTest.java # 8 boundary SSRF test cases
                └── service/
                    └── ServiceManagementServiceTest.java # CRUD & validation unit tests
```

---

## 4. Subsystems Deep-Dive

### 4.1 Pre-Flight DNS SSRF Protection Engine
Monitoring endpoints present severe Server-Side Request Forgery vulnerabilities if unconstrained. Sentinel implements a pre-flight validator (`SsrfProtectionValidator.java`):
* **Allowed Schemes:** Strictly `http` and `https`. Schemes like `file://`, `gopher://`, or `ftp://` are rejected immediately.
* **Pre-Flight DNS Resolution:** `InetAddress.getAllByName(host)` resolves the target hostname *before* any request is persisted or queued.
* **Prohibited IP Classes:**
  * **Loopback:** `127.0.0.0/8`, `::1`
  * **Cloud Metadata:** `169.254.169.254` (AWS/GCP/Azure link-local metadata)
  * **Multicast / AnyLocal:** `224.0.0.0/4`, `0.0.0.0`
  * **Private RFC 1918 Ranges:** `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16` are blocked by default.
* **CIDR Whitelist Support:** Docker bridge networks (e.g. `172.28.0.0/16`) can be explicitly whitelisted via configuration (`sentinel.security.ssrf.allowed-cidrs`).

### 4.2 Relational Data Store & Migration Architecture
Using **PostgreSQL 16** with **Flyway**, database state is strictly version-controlled:
1. `users`: UUID primary keys, unique usernames, BCrypt hashes, and role-based permissions (`ADMIN`, `OPERATOR`, `VIEWER`).
2. `services`: Tracks service status (`HEALTHY`, `DEGRADED`, `UNAVAILABLE`, `RECOVERING`, `MAINTENANCE`, `ESCALATED`), intervals, thresholds, expected latency SLAs, and JSONB dependencies.
3. `recovery_policies`: One-to-one relationship with services configuring automated container restart parameters, sliding window limits, and backoff policies.
4. `health_checks`: Timeseries logs with indexed composite query keys `(service_id, timestamp DESC)` for fast windowed metrics.
5. `incidents`: High-fidelity incident management with status tracking (`TRIGGERED`, `INVESTIGATING`, `ACKNOWLEDGED`, `RESOLVED`), calculated downtime, and recovery counts.
6. `recovery_logs`: Complete audit of automated recovery attempts, outcomes (`SUCCESS`, `FAILED`, `SUPPRESSED`, `DEPENDENCY_ABORT`), and error reasons.
7. `audit_logs`: System audit trail recording actor, action, resource, IP address, and metadata.

### 4.3 Role-Based Access Control (RBAC)
Configured in `SecurityConfig.java` and enforced using Spring Security method security:

| Role | Permissions |
| :--- | :--- |
| **`ROLE_ADMIN`** | Full authority: Register services, update configurations, delete services, toggle maintenance, acknowledge/resolve incidents, view audit logs. |
| **`ROLE_OPERATOR`** | Operational control: View services, update non-destructive configurations, toggle maintenance, acknowledge and resolve incidents, trigger authorized recovery. |
| **`ROLE_VIEWER`** | Read-only access: View dashboard, services, health metrics, and incident history. Prohibited from mutations or recovery actions. |

---

## 5. REST API Specifications Implemented

### Authentication Endpoints (`/api/v1/auth`)

| Method | Endpoint | Access | Request Body | Response Codes |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/auth/login` | Public | `LoginRequest` (username, password) | `200 OK` (JWT + User Profile), `401 Unauthorized`, `403 Forbidden` |
| `GET` | `/api/v1/auth/me` | Authenticated | None (Bearer Token) | `200 OK` (Current User Profile), `401 Unauthorized` |

### Service Registration Endpoints (`/api/v1/services`)

| Method | Endpoint | Access | Description | Response Codes |
| :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/services` | `ADMIN` | Register new monitored service (runs SSRF check) | `201 Created`, `400 Bad Request`, `409 Conflict`, `422 Unprocessable (SSRF)` |
| `GET` | `/api/v1/services` | Any Authenticated | Paginated service listing with status filter | `200 OK` (Spring Page JSON) |
| `GET` | `/api/v1/services/{id}` | Any Authenticated | Retrieve single service details | `200 OK`, `404 Not Found` |
| `PUT` | `/api/v1/services/{id}` | `ADMIN`, `OPERATOR` | Update configuration or recovery policy | `200 OK`, `400 Bad Request`, `404 Not Found`, `422 Unprocessable` |
| `DELETE` | `/api/v1/services/{id}` | `ADMIN` | Deregister and remove service | `204 No Content`, `404 Not Found` |
| `POST` | `/api/v1/services/{id}/maintenance` | `ADMIN`, `OPERATOR` | Toggle service maintenance mode | `200 OK`, `404 Not Found` |

---

## 6. Test Suite Execution & Verification

Automated test execution via Maven Surefire:

```text
[INFO] -------------------------------------------------------
[INFO]  T E S T S
[INFO] -------------------------------------------------------
[INFO] Running com.redkross.sentinel.security.JwtServiceTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.922 s
[INFO] Running com.redkross.sentinel.security.SsrfProtectionValidatorTest
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.060 s
[INFO] Running com.redkross.sentinel.service.ServiceManagementServiceTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.121 s
[INFO] 
[INFO] Results:
[INFO] Tests run: 12, Failures: 0, Errors: 0, Skipped: 0
[INFO] ------------------------------------------------------------------------
[INFO] BUILD SUCCESS
[INFO] ------------------------------------------------------------------------
```

### Detailed Test Coverage Matrix:
1. **`JwtServiceTest`**: Validates generation of HMAC-SHA256 tokens, correct extraction of `username` and `role` claims, and token expiration validation.
2. **`SsrfProtectionValidatorTest` (8 scenarios)**:
   - `testBlockCloudMetadata`: Rejects `169.254.169.254`.
   - `testBlockLoopbackIp`: Rejects `127.0.0.1:8080`.
   - `testBlockLocalhost`: Rejects `localhost:8080`.
   - `testBlockPrivateIpClassA`: Rejects `10.0.0.5:8080`.
   - `testBlockPrivateIpClassC`: Rejects `192.168.1.100:3000`.
   - `testBlockOther172Subnet`: Rejects non-whitelisted `172.16.0.5`.
   - `testBlockDisallowedSchemes`: Rejects `file:///etc/passwd` and `ftp://172.28.0.5/health`.
   - `testAllowWhitelistedSubnet`: Allows whitelisted Docker subnet `http://172.28.0.5:8080/health`.
3. **`ServiceManagementServiceTest` (3 scenarios)**:
   - `testCreateServiceSuccess`: Tests end-to-end service registration with recovery policy and audit trail.
   - `testCreateServiceSsrfRejection`: Verifies service creation halts when SSRF validation fails.
   - `testCreateServiceInvalidContainerName`: Verifies strict authorization enforcement on target container names (blocks non-`demo-*` targets).

---

## 7. Next Phase: Transition to Day 2

With the foundation and security layers operational, the project is positioned for **Day 2: Distributed Monitoring Engine & Incident Lifecycle**:

1. **Java 21 Virtual Thread Scheduler:** Implementing `MonitoringScheduler` to asynchronously dispatch probes across registered services using `Executors.newVirtualThreadPerTaskExecutor()`.
2. **WebClient Non-Blocking Prober:** Probing `/health` endpoints with connection pooling, SLA timeout enforcement, and status/latency capture.
3. **Redisson Distributed Locking:** Implementing `lock:monitor:{serviceId}` to guarantee probe deduplication across distributed backend replicas.
4. **Finite State Evaluator:** Transitioning services across `HEALTHY`, `DEGRADED`, and `UNAVAILABLE` states based on consecutive failure thresholds.
5. **Incident Automation Engine:** Automatically opening incidents upon threshold breaches, tracking downtime clocks, and alerting operators.
