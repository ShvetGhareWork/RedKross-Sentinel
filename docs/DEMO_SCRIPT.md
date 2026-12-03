# RedKross Sentinel — 10–15 Minute Demonstration Script

## 0:00 – 2:00 | Architecture & Startup
1. Show `docker-compose.yml`, `.env.example`, and `V1__initial_schema.sql`..`V3__update_demo_passwords.sql`.
2. Highlight security boundaries: no hardcoded `JWT_SECRET`, `docker-socket-proxy` (`EXEC=0`), and pre-flight DNS SSRF validation.
3. Open dashboard (`http://localhost:5173`) and sign in as `admin` (`password123`).

## 2:00 – 4:30 | Service Registration & SSRF Defense (Scenarios 1 & 11)
1. Attempt to register `http://169.254.169.254/latest/meta-data/` $\rightarrow$ show **422 Unprocessable Entity** rejection.
2. Register `demo-healthy` (`:8081/health`), `demo-flaky` (`:8082/health`), and `demo-crash` (`:8083/health`).
3. Show live `HEALTHY` badges, Recharts latency sparklines, and CPU/memory telemetry.

## 4:30 – 7:30 | Transient vs Persistent Failure & Incidents (Scenarios 2 & 3)
1. Trigger single failure on `demo-flaky` (`POST /chaos/fail-next?count=1`) $\rightarrow$ show `DEGRADED` without unnecessary restart or incident.
2. Trigger persistent failure (`POST /chaos/toggle`) $\rightarrow$ after 3 checks, show `UNAVAILABLE` + auto-created `HIGH` incident in **Incidents** tab.
3. Acknowledge incident, then toggle `demo-flaky` back $\rightarrow$ show auto-resolution and calculated `downtimeSeconds`.

## 7:30 – 10:30 | Controlled Self-Healing, Circuit Breaker & Dependencies (Scenarios 4, 5, 6, 7, 9)
1. Trigger crash on `demo-crash` (`POST /chaos/crash`) $\rightarrow$ show `SelfHealingEngine` restarting `demo-crash`, verifying health, and resolving the incident.
2. Explain `FlapCircuitBreaker` escalation (`ESCALATED` after 3 restarts in 15 min), Redisson `lock:recovery:{id}` duplicate suppression (`SUPPRESSED`), and dependency abort (`DEPENDENCY_ABORT`).

## 10:30 – 13:00 | RBAC, Audit Trail, Tests & Benchmarks (Scenarios 8, 10, 12)
1. Sign in as `viewer` and attempt recovery $\rightarrow$ show **403 Forbidden** and audit entry in `admin` **Audit** tab.
2. Run `mvn -f backend/pom.xml test` (48 tests passing) and `PerformanceBenchmarkTest` (10/50/100 service scaling results).
