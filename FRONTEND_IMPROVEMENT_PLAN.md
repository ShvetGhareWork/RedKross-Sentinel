# RedKross Sentinel — Frontend Redesign & Service Inspector Plan

**Goal:** Upgrade the React operational dashboard from a single-chart summary view into a refined, human-centered infrastructure console where clicking any service opens a rich, multi-chart **Service Inspector** with full telemetry, probe logs, dependency links, incident/recovery history, and configuration editing.

---

## 1. Visual & UX Design Principles

* **Clean Operational Hierarchy:** Move from top tabs to a structured **Sidebar + Workspace** layout with a live SSE connection indicator (`Live` / `Reconnecting`), search input, and status filter chips (`All`, `Healthy`, `Degraded`, `Unavailable`, `Escalated`, `Maintenance`).
* **Restrained, Human-Crafted Dark Palette:** High-contrast `#0B0F17` canvas, `#111827` elevated surfaces, `1px` hairline borders (`#1F2937`), and `tabular-nums` monospace typography for all latencies, timestamps, and counters so numbers never shift during live SSE updates.
* **No Visual Clutter:** Zero decorative glows or gradients; color is reserved strictly for operational meaning (emerald = healthy, amber = degraded, rose = unavailable, sky = recovering, fuchsia = escalated).
* **Non-Intrusive Feedback:** Replace the static top alert banner with auto-dismissing toast notifications and a confirmation prompt before deleting a service.

---

## 2. Interactive Service Inspector (Click Any Service)

Clicking any service card or row opens a dedicated **Service Detail Drawer / View** backed by existing backend endpoints (`GET /api/v1/services/{id}`, `GET /api/v1/metrics/{id}`, `GET /api/v1/metrics/{id}/stats`, `GET /api/v1/incidents`, `GET /api/v1/recovery-logs`):

### A. Header & Quick Controls
- Service name, status badge, endpoint URL (with copy button), and failure progress indicator (`consecutiveFailures / failureThreshold`).
- Role-gated action bar: **Trigger Recovery**, **Toggle Maintenance**, **Edit Config** (`PUT /api/v1/services/{id}`), and **Delete** (`ADMIN`).

### B. Multi-Chart Telemetry (Replacing the Single Graph)
1. **30-Probe Availability Strip (Uptime Bar):** Color-coded tick bars for the last 30 probes; hovering a tick shows timestamp, HTTP status code, latency, and any error message.
2. **Latency Trend Chart with SLA Reference Line:** Recharts `AreaChart` displaying `latencyMs` with a dashed horizontal `ReferenceLine` at `expectedResponseTimeMs` so SLA breaches are immediately visible, paired with **Min / Avg / P95 / Max** stat cards.
3. **CPU & Memory Resource Chart:** Dual-line Recharts chart plotting `cpuUsagePercent` and `memoryUsagePercent` whenever the target service reports resource metrics.

### C. Tabbed Service Details Inside the Inspector
- **Probe History:** Last 30 checks in a clean table (Time, HTTP Status, Latency, CPU %, Memory %, Error).
- **Incidents & Recovery:** Filtered incidents and recovery attempts belonging to *this* service, with inline **Acknowledge** and **Resolve** buttons.
- **Policy & Dependencies:** Full display of monitoring interval, failure threshold, recovery policy (`actionType`, `targetContainerName`, `maxAttemptsPerWindow / windowMinutes`, `backoffStrategy`, `cooldownSeconds`), and clickable **Parent Dependencies** to jump directly to upstream services.

---

## 3. Component & File Plan (`frontend/src/`)

| File | Purpose |
| :--- | :--- |
| `src/api/client.ts` | Add `updateService(id, payload)` (`PUT /services/{id}`) and `getServiceById(id)` + SSE connection status callbacks. |
| `src/components/ServiceInspector.tsx` | Full clickable service detail panel: Availability Strip, Latency + SLA chart, CPU/Memory chart, Probe History table, Service Incidents & Recovery logs, and Policy/Dependencies view. |
| `src/components/EditServiceModal.tsx` | Modal for `ADMIN` / `OPERATOR` to edit interval, SLA, failure threshold, dependencies, and recovery policy. |
| `src/components/ToastContainer.tsx` | Clean toast notifications for API actions and live SSE status transitions. |
| `src/components/ServiceCard.tsx` | Refined clickable service row/card with inline mini uptime bar, failure ratio, and hover state. |
| `src/App.tsx` | Sidebar navigation, live SSE indicator, search & status filters, KPI strip, and integrated `ServiceInspector`. |

---

## 4. Verification Plan

1. `npm --prefix frontend run build` — verify zero TypeScript and Vite bundling errors.
2. Live browser verification against `http://localhost:5173` and `http://localhost:8080`:
   - Click a service to open the Service Inspector and verify all 3 telemetry visualizations + probe history + policy details render cleanly.
   - Edit a service's SLA/interval via the Edit modal (`PUT /api/v1/services/{id}`).
   - Verify role-based UI gating across `ADMIN`, `OPERATOR`, and `VIEWER`.
