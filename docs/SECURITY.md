# RedKross Sentinel — Security Assessment & Design

**Version:** 1.0.0  
**Standards Alignment:** OWASP Top 10 · CIS Docker Benchmark · Defense-in-Depth  

---

## 1. Authentication & Role-Based Access Control (RBAC)

Sentinel uses **Spring Security 6** with stateless **HMAC-SHA256 JWT** (`JJWT 0.12.6`) and **BCrypt** password hashing.

| Capability | `ADMIN` | `OPERATOR` | `VIEWER` |
| :--- | :---: | :---: | :---: |
| View services, metrics, incidents, recovery logs | ✅ | ✅ | ✅ |
| Subscribe to `/api/v1/events` (SSE) | ✅ | ✅ | ✅ |
| Acknowledge & resolve incidents | ✅ | ✅ | ❌ (`403`) |
| Toggle maintenance mode | ✅ | ✅ | ❌ (`403`) |
| Trigger manual recovery (`POST /services/{id}/recover`) | ✅ | ✅ | ❌ (`403`) |
| Register, update, or delete services | ✅ | ❌ (`403`) | ❌ (`403`) |
| View security audit trail (`GET /api/v1/audit`) | ✅ | ❌ (`403`) | ❌ (`403`) |

---

## 2. Secrets Management & Fail-Fast Startup

- Zero hardcoded fallback secrets in `application.yml`, `JwtService.java`, or `docker-compose.yml`.
- `docker-compose.yml` enforces mandatory `${DB_PASSWORD:?...}`, `${REDIS_PASSWORD:?...}`, and `${JWT_SECRET:?...}` environment variables.
- `JwtService.validateConfiguration()` (`@PostConstruct`) refuses to boot if `JWT_SECRET` is missing or shorter than 256 bits (32 characters).
- `.env` and `target/` are untracked and excluded via `.gitignore`.

---

## 3. Pre-Flight DNS SSRF Defense (`SsrfProtectionValidator`)

`SsrfProtectionValidator` runs both at **service registration** (`422 Unprocessable Entity`) and **prior to every health probe** (mitigating DNS rebinding):
1. Permits only `http` and `https` URI schemes (blocks `file://`, `ftp://`, `gopher://`).
2. Resolves hostnames via `InetAddress.getAllByName(host)` before any outbound HTTP call.
3. Blocks loopback (`127.0.0.0/8`, `::1`), link-local & cloud metadata (`169.254.0.0/16`, `169.254.169.254`), wildcard/multicast, and private RFC 1918 subnets (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`) unless explicitly whitelisted in `SENTINEL_SSRF_ALLOWED_CIDRS`.

---

## 4. Container Recovery Isolation

- `sentinel-backend` runs as an unprivileged non-root user (`sentinel` in `backend/Dockerfile`) and **never** mounts `/var/run/docker.sock`.
- Container restarts route through `tecnativa/docker-socket-proxy` configured with `CONTAINERS=1`, `POST=1`, and `EXEC=0`, `BUILD=0`, `SECRETS=0`, `VOLUMES=0`.
- `DockerRestartClient` enforces the strict allowlist regex `^demo-[a-z0-9_-]+$`, preventing any attempt to restart `sentinel-backend`, `sentinel-postgres`, or `sentinel-redis`.

---

## 5. Audit Logging

`AuditService` persists security-relevant actions (`LOGIN_SUCCESS`, `LOGIN_FAILED`, `SERVICE_CREATED`, `SERVICE_DELETED`, `INCIDENT_ACKNOWLEDGED`, `RECOVERY_SUCCESS`, `RECOVERY_ESCALATED`, `RECOVERY_SUPPRESSED`) with actor username, resource ID, timestamp, and client IP.
