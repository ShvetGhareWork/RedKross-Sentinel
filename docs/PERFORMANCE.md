# RedKross Sentinel — Performance Assessment Report

**Assessment Section:** 12 (10, 50, and 100 Registered Services)  
**Test Suite:** `backend/src/test/java/com/redkross/sentinel/PerformanceBenchmarkTest.java`  
**Live CLI Runner:** `benchmark/BenchmarkRunner.java`

---

## 1. Test Environment & Reproducibility

* **Runtime:** OpenJDK 21.0.12.1 LTS (Virtual Threads enabled)
* **Framework:** Spring Boot 3.3.5 + Reactor Netty `WebClient` (max 200 pooled connections)
* **Host Hardware:** 12 logical CPUs, 4018 MB max JVM heap (target deployment budget: 4 vCPU / 8 GB RAM)
* **Persistence:** H2 in-memory database (PostgreSQL compatibility mode) in `PerformanceBenchmarkTest`

### How to Reproduce
```bash
# 1. Automated Spring Boot scaling benchmark (10, 50, 100 services):
mvn -f backend/pom.xml test -Dtest=PerformanceBenchmarkTest

# 2. Live end-to-end benchmark against running Docker/Spring Boot stack:
java benchmark/BenchmarkRunner.java --url http://localhost:8080 --bind-ip 192.168.0.100 --counts 10,50,100
```

---

## 2. Actual Measured Benchmark Results

The following results were directly observed from `mvn -f backend/pom.xml test -Dtest=PerformanceBenchmarkTest` on **2026-12-03**:

| Tier (Services) | Cycle Execution Time | Avg Latency | P95 Latency | Throughput | Failure Rate | JVM Heap Used | Controlled Recovery Time |
| :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **10 Services (Cold Start)** | `1027 ms` | `916.65 ms` | `917.79 ms` | `9.7 probes/s` | `0.0%` | `59 MB` | `133 ms` (`SUCCESS`) |
| **50 Services (Warm Pool)** | `78 ms` | `40.68 ms` | `52.48 ms` | `641.0 probes/s` | `0.0%` | `76 MB` | `45 ms` (`SUCCESS`) |
| **100 Services (Warm Pool)** | `154 ms` | `87.98 ms` | `122.53 ms` | `649.4 probes/s` | `0.0%` | `64 MB` | `35 ms` (`SUCCESS`) |

---

## 3. Bottleneck Analysis & Observed Findings

1. **Cold-Start SLA Breach on Tier 10 (Actual Failure Observed):**
   - During the very first 10-service cycle, all 10 services breached the 500 ms SLA (`915.5 ms` – `917.8 ms` observed latency) and transitioned `HEALTHY -> DEGRADED`.
   - **Root Cause:** Lazy initialization of Reactor Netty's `ConnectionProvider` TCP pool, first-time Jackson `ObjectMapper` reflection, and JVM C2 JIT compilation on the initial burst.
   - **Mitigation:** Add an application startup warmup hook (`ApplicationReadyEvent`) that pre-initializes `WebClient` and Jackson serializers before the first scheduled monitoring tick.
2. **Sub-200ms Scaling at 50 & 100 Services:**
   - Once warm, **100 concurrent probes** completed in **`154 ms`** (`649.4 probes/sec`) with **`0.0%` failure rate** and only **`64 MB`–`76 MB` JVM heap**, easily fitting within the 4 vCPU / 8 GB RAM constraint.
3. **Database Connection Pool Sizing:**
   - `HealthProber` writes each probe synchronously via JPA (`HikariPool` max 20 connections). At 100+ concurrent virtual threads with higher DB latency (e.g. remote PostgreSQL), the 20-connection HikariCP pool becomes the primary contention point; batching `health_checks` inserts or increasing `maximum-pool-size` to 30–40 is recommended beyond 250 services.
