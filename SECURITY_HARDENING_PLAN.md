# RedKross Sentinel — Enterprise Security Hardening Blueprint & Implementation Plan

**Classification:** Internal Technical Architecture  
**Document Version:** 2.0.0  
**Target Platform:** RedKross Sentinel (Infrastructure Monitoring & Autonomous Self-Healing)  
**Security Standard:** OWASP Top 10 · NIST SP 800-53 Rev. 5 · CIS Docker Benchmark · Defense-in-Depth  

---

## 1. Executive Security Architecture & Threat Model

RedKross Sentinel occupies a critical operational position within distributed infrastructure: it maintains network visibility into multiple target services, evaluates availability, and exercises **automated local recovery actions** (container restarts). Because Sentinel possesses the authority to manipulate system runtimes, its security posture must be resilient against both external intrusion and insider tampering.

### 1.1 Threat Model Matrix (STRIDE)

| Threat Category | Potential Vector in Sentinel | Mitigating Architecture |
| :--- | :--- | :--- |
| **Spoofing** | Forged JWT tokens; malicious worker claiming distributed locks; unauthorized service registration. | Stateless HMAC-SHA256 / RSA-2048 signing; strict secret entropy enforcement (≥256-bit); Redisson node identity leases. |
| **Tampering** | Man-in-the-middle modification of health check payloads; audit log manipulation; metric poisoning. | Pre-flight DNS pinning; TLS verification; append-only audit trail with cryptographic HMAC hash chaining. |
| **Repudiation** | Operator denying initiation of disruptive container restart or incident closure. | Comprehensive AOP audit logging recording `user_id`, `username`, `action`, `resource_id`, client IP, and request details. |
| **Information Disclosure** | SSRF queries exfiltrating AWS/GCP cloud metadata (`169.254.169.254`); stack traces leaked in error responses; credentials in source control. | Pre-flight DNS resolution filter; RFC 1918 blocklists; strict environment variable separation; sanitized global exception handling. |
| **Denial of Service** | Restart storms (flapping containers exhaust host CPU/RAM); probe worker starvation; brute-force login attempts. | Redis sliding-window circuit breaker (`RScoredSortedSet`); token-bucket rate limiting; exponential backoff on authentication failures. |
| **Elevation of Privilege** | Container breakout via Docker socket; unauthorized operator executing arbitrary remote commands (`docker exec`). | Isolated `docker-socket-proxy` with `EXEC=0`, `BUILD=0`; regex-restricted restart commands limited to whitelisted naming patterns (`^demo-[a-z0-9_-]+$`). |

---

## 2. Secrets Management & Zero-Hardcoded Secrets Policy

### 2.1 The Principle: Zero Credentials in Code or Images
All sensitive parameters—including database passwords, Redis authentication keys, JWT signing secrets, and network whitelist configurations—must be decoupled from code repositories, configuration files, and compiled artifacts.

```mermaid
flowchart LR
    subgraph SecretSources [Secret Ingestion Sources]
        EnvFile[".env File (Local Dev, Untracked)"]
        DockerSecret["Docker Secrets / Swarm Vault"]
        Vault["HashiCorp Vault / Cloud KMS (Prod)"]
    end

    subgraph ValidationGateway [Sentinel Startup Validation Gateway]
        BootValidator["@PostConstruct Boot Validator"]
        EntropyCheck["Entropy & Length Verification (>= 256 bits)"]
    end

    subgraph SecureServices [Target Consumers]
        JwtSvc["JwtService"]
        DbConn["HikariCP DataSource Pool"]
        RedisConn["Redisson Client"]
    end

    SecretSources --> BootValidator
    BootValidator --> EntropyCheck
    EntropyCheck -->|Pass| SecureServices
    EntropyCheck -->|Fail| Abort["HALT APPLICATION (IllegalStateException)"]
```

### 2.2 Implemented & Planned Actions

1. **Strict Environment Variable Decoupling (Implemented):**
   - Removed all default secret fallbacks from `application.yml`:
     - `spring.datasource.password: ${SPRING_DATASOURCE_PASSWORD}`
     - `sentinel.jwt.secret: ${JWT_SECRET}`
     - `sentinel.redis.password: ${REDIS_PASSWORD}`
   - Updated `docker-compose.yml` to use mandatory syntax `${VAR:?error message}` so containers refuse to boot without configured secrets.
   - Initialized comprehensive `.gitignore` preventing `.env`, `.env.*.local`, and build outputs from reaching version control.

2. **Boot-Time Cryptographic Secret Verification (Implemented):**
   - `JwtService` executes `@PostConstruct` validation on startup:
     ```java
     @PostConstruct
     public void validateConfiguration() {
         if (secretKey == null || secretKey.trim().length() < 32) {
             throw new IllegalStateException("Security Alert: JWT_SECRET environment variable is missing or less than 256 bits.");
         }
     }
     ```
   - Automated unit test `testFailFastOnInsecureSecret` continuously enforces this behavior.

3. **Phase 2 Enhancement: External Secret Store Integration (Vault / AWS KMS):**
   - Introduce Spring Cloud Vault or AWS Secrets Manager client in production profiles:
     ```yaml
     spring:
       config:
         import: "vault://secret/sentinel"
     ```
   - Dynamic credential rotation: Automatically rotate database passwords every 30 days without service restarts.

---

## 3. Authentication & Token Lifecycle Security

### 3.1 Dual-Token Architecture & Redis Invalidation Blocklist
Stateless JWT tokens cannot be revoked by default once issued. To provide enterprise-grade access control, Sentinel utilizes a hybrid stateless-stateful model:

```mermaid
sequenceDiagram
    autonumber
    actor User as Client / Operator
    participant API as Sentinel Backend
    participant Redis as Redis State Cache
    participant DB as PostgreSQL

    User->>API: POST /api/v1/auth/login {username, password}
    API->>DB: Verify BCrypt hash
    API->>API: Generate Access Token (15m) & Refresh Token (7d)
    API-->>User: Return {accessToken, refreshToken}
    
    Note over User,API: Normal Authenticated Operation
    User->>API: GET /api/v1/services (Bearer accessToken)
    API->>Redis: Check if token jti exists in blacklist:tokens
    Redis-->>API: Not blacklisted
    API-->>User: 200 OK + Payload

    Note over User,API: Secure Logout / Revocation
    User->>API: POST /api/v1/auth/logout
    API->>Redis: SETEX blacklist:tokens:{jti} remaining_ttl "revoked"
    API-->>User: 200 OK (Logged out)

    User->>API: GET /api/v1/services (Old accessToken)
    API->>Redis: Check blacklist:tokens:{jti}
    Redis-->>API: Exists (Revoked)
    API-->>User: 401 Unauthorized (Token Revoked)
```

### 3.2 Security Hardening Specifications
* **Token Lifetime Reduction:**
  - Short-lived Access Token: 15 minutes.
  - Refresh Token: 7 days, stored in an HTTP-only, SameSite=Strict cookie with single-use rotation (issuing a new refresh token invalidates the previous one).
* **Token Blacklisting in Redis:**
  - On `/auth/logout`, extract `jti` (JWT ID) and write `blacklist:tokens:<jti>` to Redis with expiration set to the remaining validity duration.
* **Brute-Force & Credential Stuffing Defense:**
  - Track failed login attempts in Redis: `rate:login:failed:<username>` and `rate:login:ip:<client_ip>`.
  - Trigger exponential backoff and temporary account locking (15 minutes) after 5 consecutive failed attempts.

---

## 4. Network Boundary & SSRF Perimeter Hardening

### 4.1 Threat Context: Blind & Semi-Blind SSRF
Because Sentinel allows administrators to register arbitrary HTTP health endpoints, malicious users could attempt to probe internal RFC 1918 subnets, cloud instance metadata, or local management sockets.

### 4.2 Multi-Layer SSRF Mitigation Pipeline

```mermaid
flowchart TD
    RawURL["Target Endpoint URL"] --> SchemeCheck{"Scheme Validation"}
    SchemeCheck -->|Not http/https| Drop1["DROP: 422 Unprocessable (Disallowed Scheme)"]
    SchemeCheck -->|HTTP/HTTPS| PreDNS["Pre-Flight DNS Resolution (InetAddress.getAllByName)"]
    
    PreDNS --> IPCheck{"IP Range Evaluation"}
    IPCheck -->|127.0.0.0/8, ::1| Drop2["DROP: 422 (Loopback Prohibited)"]
    IPCheck -->|169.254.169.254| Drop3["DROP: 422 (Cloud Metadata Prohibited)"]
    IPCheck -->|10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16| SubnetCheck{"In Configured Whitelist?"}
    
    SubnetCheck -->|No| Drop4["DROP: 422 (Internal Private Subnet)"]
    SubnetCheck -->|Yes (e.g. 172.28.0.0/16)| Allow["ALLOW: Proceed to Probe"]
    IPCheck -->|Public Routable IP| Allow
    
    Allow --> SocketPinning["Socket Pinning: Connect directly to verified IP with Host Header"]
```

### 4.3 Advanced Hardening: DNS Rebinding Protection via Socket Pinning
* **Vulnerability:** An attacker provides a domain name whose DNS initially resolves to a legitimate public IP during registration, but changes to `127.0.0.1` or `169.254.169.254` during periodic health checks (Time-of-Check to Time-of-Use / TOCTOU).
* **Countermeasure:**
  1. The prober re-resolves and validates the target IP on **every single probe**, not just at service creation.
  2. Configure Spring `WebClient` / Reactor Netty `HttpClient` with a custom socket address resolver that connects directly to the resolved and verified `InetSocketAddress`, while retaining the original hostname in the HTTP `Host` header.

---

## 5. Container & Infrastructure Security (Self-Healing Safeguards)

### 5.1 Docker Daemon Isolation via Proxy
Directly mounting `/var/run/docker.sock` into an application container gives that container root privileges over the host machine. Sentinel strictly prohibits direct socket mounting.

```mermaid
flowchart LR
    SentinelBackend["sentinel-backend Container (Non-root user)"]
    SocketProxy["docker-socket-proxy Container"]
    DockerDaemon["Host Docker Daemon (/var/run/docker.sock)"]
    TargetContainer["demo-* Target Container"]

    SentinelBackend -->|HTTP REST over Internal Network| SocketProxy
    SocketProxy -->|Read-only socket mount| DockerDaemon
    DockerDaemon -->|Restarts only| TargetContainer
```

### 5.2 Proxy Rules & Policy Restrictions
* **Proxy Configuration in `docker-compose.yml`:**
  - `POST: 1` (Needed for container restart)
  - `CONTAINERS: 1` (Needed to locate container by name)
  - `EXEC: 0` (Strictly forbids executing shell commands inside containers)
  - `BUILD: 0`, `VOLUMES: 0`, `NETWORKS: 0`, `AUTH: 0`, `SECRETS: 0` (All disabled)
* **Application Whitelist Constraint:**
  - Target container names must match regex: `^demo-[a-z0-9_-]+$`.
  - Disallows targeting system containers (`sentinel-backend`, `sentinel-postgres`, `sentinel-redis`, `sentinel-socket-proxy`).
* **Non-Root Execution:**
  - Backend runs as unprivileged user: `adduser -S sentinel -G sentinel` (UID 10001).

---

## 6. Audit Trail & Anti-Tampering Protections

### 6.1 Cryptographic Audit Hash Chaining (Tamper-Evidence)
To guarantee that audit logs cannot be modified retroactively by compromised accounts:
* Each audit log row calculates:
  $$\text{Hash}_n = \text{HMAC-SHA256}(\text{Secret}, \text{Hash}_{n-1} \parallel \text{Timestamp} \parallel \text{User} \parallel \text{Action} \parallel \text{Payload})$$
* Any modification or deletion of previous records breaks the cryptographic hash chain, allowing automated integrity verification scripts to detect tampering immediately.

---

## 7. Implementation Roadmap & Milestones

```mermaid
gantt
    title Sentinel Security Hardening Roadmap
    dateFormat  YYYY-MM-DD
    axisFormat  Phase %j
    
    section Completed (Day 1)
    Zero-secret application.yml & Docker mandatory env :done, 2026-11-29, 1d
    Boot-time secret length validator (@PostConstruct)  :done, 2026-11-29, 1d
    Untrack .env & target/ from git repository          :done, 2026-11-29, 1d
    Pre-flight DNS SSRF validation engine               :done, 2026-11-29, 1d
    
    section High Priority (Day 2 - Day 3)
    Redis token revocation blocklist on /logout        :p2_1, 2026-11-30, 1d
    Socket-level DNS pinning in WebClient prober        :p2_2, 2026-11-30, 1d
    Brute-force login rate limiter & backoff in Redis   :p2_3, 2026-12-01, 1d
    
    section Advanced Hardening (Day 4 - Day 5)
    HMAC hash chaining for audit logs                   :p3_1, 2026-12-02, 1d
    Container read-only rootfs & capability drop        :p3_2, 2026-12-02, 1d
    Automated vulnerability scanning (Trivy / OWASP)    :p3_3, 2026-12-03, 1d
```

### Milestone Checklist:
- [x] Eliminate hardcoded secret fallbacks in `application.yml`, `JwtService.java`, and `docker-compose.yml`.
- [x] Add fail-fast boot-time cryptographic key validator with automated test.
- [x] Configure `.gitignore` and untrack `.env` and `target/` from Git history.
- [ ] Add `/api/v1/auth/logout` endpoint that blacklists tokens in Redis with TTL.
- [ ] Implement socket-level IP connection pinning in WebClient prober to prevent DNS rebinding.
- [ ] Implement rate-limiting on `/api/v1/auth/login` using Redisson rate limiters.
- [ ] Add cryptographic HMAC chaining on audit log records.
