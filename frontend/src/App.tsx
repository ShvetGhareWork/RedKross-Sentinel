import { useEffect, useState, useCallback } from 'react';
import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  Cpu,
  LogOut,
  Plus,
  RefreshCw,
  RotateCcw,
  Server,
  Shield,
  Trash2,
  Wrench,
} from 'lucide-react';
import {
  LineChart,
  Line,
  XAxis,
  YAxis,
  Tooltip,
  ResponsiveContainer,
  CartesianGrid,
} from 'recharts';
import { api, clearAuthSession, subscribeToStatusEvents } from './api/client';
import {
  AuditLogItem,
  HealthCheckItem,
  IncidentItem,
  MetricStats,
  RecoveryLogItem,
  ServiceItem,
  StatusChangeEvent,
  UserProfile,
} from './types';
import { StatusBadge } from './components/StatusBadge';
import { LoginScreen } from './components/LoginScreen';
import { RegisterServiceModal } from './components/RegisterServiceModal';

type Tab = 'services' | 'incidents' | 'recovery' | 'audit';

export function App() {
  const [user, setUser] = useState<UserProfile | null>(() => {
    const raw = localStorage.getItem('sentinel_user');
    return raw ? JSON.parse(raw) : null;
  });

  const [tab, setTab] = useState<Tab>('services');
  const [services, setServices] = useState<ServiceItem[]>([]);
  const [incidents, setIncidents] = useState<IncidentItem[]>([]);
  const [recoveryLogs, setRecoveryLogs] = useState<RecoveryLogItem[]>([]);
  const [auditLogs, setAuditLogs] = useState<AuditLogItem[]>([]);
  const [recentEvents, setRecentEvents] = useState<StatusChangeEvent[]>([]);

  const [selectedServiceId, setSelectedServiceId] = useState<string | null>(null);
  const [metrics, setMetrics] = useState<HealthCheckItem[]>([]);
  const [stats, setStats] = useState<MetricStats | null>(null);

  const [showRegisterModal, setShowRegisterModal] = useState(false);
  const [bannerMsg, setBannerMsg] = useState<string | null>(null);

  const canOperate = user?.role === 'ADMIN' || user?.role === 'OPERATOR';
  const isAdmin = user?.role === 'ADMIN';

  const loadAll = useCallback(async () => {
    if (!user) return;
    try {
      const [svcRes, incRes, recRes] = await Promise.all([
        api.getServices(),
        api.getIncidents(),
        api.getRecoveryLogs(),
      ]);
      setServices(svcRes.content);
      setIncidents(incRes.content);
      setRecoveryLogs(recRes.content);

      if (svcRes.content.length > 0 && !selectedServiceId) {
        setSelectedServiceId(svcRes.content[0].id);
      }

      if (user.role === 'ADMIN') {
        const audRes = await api.getAuditLogs();
        setAuditLogs(audRes.content);
      }
    } catch (err) {
      setBannerMsg(err instanceof Error ? err.message : 'Failed to load data');
    }
  }, [user, selectedServiceId]);

  const loadServiceDetails = useCallback(async (serviceId: string) => {
    try {
      const [mRes, sRes] = await Promise.all([
        api.getServiceMetrics(serviceId),
        api.getServiceStats(serviceId),
      ]);
      setMetrics([...mRes.content].reverse());
      setStats(sRes);
    } catch {
      // ignore transient metric fetch errors
    }
  }, []);

  useEffect(() => {
    loadAll();
  }, [loadAll]);

  useEffect(() => {
    if (selectedServiceId && user) {
      loadServiceDetails(selectedServiceId);
    }
  }, [selectedServiceId, user, loadServiceDetails]);

  useEffect(() => {
    if (!user) return;
    const unsubscribe = subscribeToStatusEvents((ev) => {
      setRecentEvents((prev) => [ev, ...prev].slice(0, 15));
      setServices((prev) =>
        prev.map((s) =>
          s.id === ev.serviceId
            ? { ...s, status: ev.currentStatus, consecutiveFailures: ev.consecutiveFailures }
            : s
        )
      );
      loadAll();
      if (selectedServiceId === ev.serviceId) {
        loadServiceDetails(ev.serviceId);
      }
    });
    return unsubscribe;
  }, [user, selectedServiceId, loadAll, loadServiceDetails]);

  if (!user) {
    return <LoginScreen onLoginSuccess={setUser} />;
  }

  const healthyCount = services.filter((s) => s.status === 'HEALTHY').length;
  const degradedCount = services.filter((s) => s.status === 'DEGRADED').length;
  const downCount = services.filter(
    (s) => s.status === 'UNAVAILABLE' || s.status === 'ESCALATED'
  ).length;
  const openIncidents = incidents.filter((i) => i.status !== 'RESOLVED').length;
  const successfulRecoveries = recoveryLogs.filter((r) => r.status === 'SUCCESS').length;
  const recoverySuccessRate =
    recoveryLogs.length > 0
      ? Math.round((successfulRecoveries / recoveryLogs.length) * 100)
      : 100;

  async function handleRecover(id: string) {
    try {
      const res = await api.triggerRecovery(id);
      setBannerMsg(`Recovery ${res.status} for ${res.serviceName}`);
      loadAll();
    } catch (err) {
      setBannerMsg(err instanceof Error ? err.message : 'Recovery request failed');
    }
  }

  async function handleMaintenance(svc: ServiceItem) {
    try {
      const enable = svc.status !== 'MAINTENANCE';
      await api.toggleMaintenance(svc.id, enable);
      loadAll();
    } catch (err) {
      setBannerMsg(err instanceof Error ? err.message : 'Failed to toggle maintenance');
    }
  }

  async function handleDelete(id: string) {
    try {
      await api.deleteService(id);
      if (selectedServiceId === id) setSelectedServiceId(null);
      loadAll();
    } catch (err) {
      setBannerMsg(err instanceof Error ? err.message : 'Delete failed');
    }
  }

  return (
    <div className="min-h-screen bg-slate-950 text-slate-100">
      {/* Top Navbar */}
      <header className="border-b border-slate-800 bg-slate-900/80 backdrop-blur sticky top-0 z-30">
        <div className="max-w-7xl mx-auto px-4 py-3 flex items-center justify-between">
          <div className="flex items-center gap-3">
            <Shield className="w-6 h-6 text-rose-500" />
            <div>
              <h1 className="font-bold text-base leading-tight">RedKross Sentinel</h1>
              <p className="text-[11px] text-slate-400">
                Autonomous Infrastructure Monitoring & Self-Healing
              </p>
            </div>
          </div>

          <div className="flex items-center gap-3">
            <span className="text-xs px-2.5 py-1 rounded-md bg-slate-800 text-slate-300 border border-slate-700">
              {user.username} · <strong className="text-rose-400">{user.role}</strong>
            </span>
            <button
              onClick={loadAll}
              className="p-2 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-300"
              title="Refresh"
            >
              <RefreshCw className="w-4 h-4" />
            </button>
            <button
              onClick={() => {
                clearAuthSession();
                setUser(null);
              }}
              className="px-3 py-1.5 rounded-lg bg-slate-800 hover:bg-slate-700 text-xs text-slate-200 flex items-center gap-1.5"
            >
              <LogOut className="w-3.5 h-3.5" /> Logout
            </button>
          </div>
        </div>
      </header>

      <main className="max-w-7xl mx-auto px-4 py-6 space-y-6">
        {bannerMsg && (
          <div className="p-3 rounded-lg bg-slate-900 border border-slate-700 text-xs text-slate-200 flex items-center justify-between">
            <span>{bannerMsg}</span>
            <button onClick={() => setBannerMsg(null)} className="text-slate-400 hover:text-white">
              Dismiss
            </button>
          </div>
        )}

        {/* KPI Summary Cards */}
        <section className="grid grid-cols-2 md:grid-cols-5 gap-4">
          <KpiCard label="Total Services" value={services.length} icon={<Server className="w-4 h-4 text-slate-400" />} />
          <KpiCard label="Healthy" value={healthyCount} icon={<CheckCircle2 className="w-4 h-4 text-emerald-400" />} />
          <KpiCard label="Degraded" value={degradedCount} icon={<Activity className="w-4 h-4 text-amber-400" />} />
          <KpiCard label="Unavailable / Escalated" value={downCount} icon={<AlertTriangle className="w-4 h-4 text-rose-400" />} />
          <KpiCard label={`Open Incidents (${recoverySuccessRate}% Rec)`} value={openIncidents} icon={<RotateCcw className="w-4 h-4 text-sky-400" />} />
        </section>

        {/* Navigation Tabs */}
        <div className="flex items-center justify-between border-b border-slate-800 pb-2">
          <div className="flex gap-2">
            {(['services', 'incidents', 'recovery', ...(isAdmin ? ['audit'] : [])] as Tab[]).map((t) => (
              <button
                key={t}
                onClick={() => setTab(t)}
                className={`px-3.5 py-1.5 rounded-lg text-xs font-medium capitalize transition ${
                  tab === t
                    ? 'bg-rose-600 text-white'
                    : 'bg-slate-900 text-slate-300 hover:bg-slate-800'
                }`}
              >
                {t}
              </button>
            ))}
          </div>

          {isAdmin && (
            <button
              onClick={() => setShowRegisterModal(true)}
              className="px-3.5 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-500 text-white text-xs font-medium flex items-center gap-1.5"
            >
              <Plus className="w-4 h-4" /> Register Service
            </button>
          )}
        </div>

        {/* Tab 1: Services & Live Latency Chart */}
        {tab === 'services' && (
          <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
            <div className="lg:col-span-2 space-y-3">
              {services.length === 0 ? (
                <div className="p-8 text-center bg-slate-900 border border-slate-800 rounded-xl text-sm text-slate-400">
                  No services registered yet. {isAdmin && 'Click "Register Service" to begin monitoring.'}
                </div>
              ) : (
                services.map((svc) => (
                  <div
                    key={svc.id}
                    onClick={() => setSelectedServiceId(svc.id)}
                    className={`p-4 rounded-xl border cursor-pointer transition ${
                      selectedServiceId === svc.id
                        ? 'bg-slate-900 border-rose-500/60'
                        : 'bg-slate-900/60 border-slate-800 hover:border-slate-700'
                    }`}
                  >
                    <div className="flex items-start justify-between gap-4">
                      <div>
                        <div className="flex items-center gap-2.5">
                          <h3 className="font-semibold text-sm text-slate-100">{svc.name}</h3>
                          <StatusBadge status={svc.status} />
                        </div>
                        <p className="text-xs text-slate-400 font-mono mt-1">{svc.healthEndpoint}</p>
                        <div className="flex flex-wrap gap-4 mt-2 text-[11px] text-slate-400">
                          <span>Interval: {svc.monitoringIntervalSeconds}s</span>
                          <span>SLA: {svc.expectedResponseTimeMs}ms</span>
                          <span>Failures: {svc.consecutiveFailures}/{svc.failureThreshold}</span>
                          {svc.recoveryPolicy?.enabled && (
                            <span className="text-sky-400">
                              Auto-Heal: {svc.recoveryPolicy.targetContainerName || svc.recoveryPolicy.actionType}
                            </span>
                          )}
                        </div>
                      </div>

                      {canOperate && (
                        <div className="flex items-center gap-1.5" onClick={(e) => e.stopPropagation()}>
                          <button
                            onClick={() => handleRecover(svc.id)}
                            className="p-1.5 rounded-md bg-sky-500/10 hover:bg-sky-500/20 text-sky-400 border border-sky-500/30"
                            title="Trigger Controlled Recovery"
                          >
                            <RotateCcw className="w-3.5 h-3.5" />
                          </button>
                          <button
                            onClick={() => handleMaintenance(svc)}
                            className="p-1.5 rounded-md bg-slate-800 hover:bg-slate-700 text-slate-300 border border-slate-700"
                            title="Toggle Maintenance Mode"
                          >
                            <Wrench className="w-3.5 h-3.5" />
                          </button>
                          {isAdmin && (
                            <button
                              onClick={() => handleDelete(svc.id)}
                              className="p-1.5 rounded-md bg-rose-500/10 hover:bg-rose-500/20 text-rose-400 border border-rose-500/30"
                              title="Delete Service"
                            >
                              <Trash2 className="w-3.5 h-3.5" />
                            </button>
                          )}
                        </div>
                      )}
                    </div>
                  </div>
                ))
              )}
            </div>

            {/* Right Column: Selected Service Metrics & Live Events */}
            <div className="space-y-4">
              <div className="p-4 bg-slate-900 border border-slate-800 rounded-xl">
                <h3 className="text-sm font-semibold mb-2 flex items-center gap-2">
                  <Cpu className="w-4 h-4 text-rose-400" />
                  {stats ? `${stats.serviceName} Telemetry` : 'Service Telemetry'}
                </h3>

                {stats ? (
                  <>
                    <div className="grid grid-cols-2 gap-2 text-xs mb-4">
                      <div className="p-2 bg-slate-950 rounded-lg border border-slate-800">
                        <div className="text-slate-400">Uptime</div>
                        <div className="text-base font-bold text-emerald-400">{stats.uptimePercentage}%</div>
                      </div>
                      <div className="p-2 bg-slate-950 rounded-lg border border-slate-800">
                        <div className="text-slate-400">Avg / P95</div>
                        <div className="text-base font-bold text-slate-100">
                          {stats.avgLatencyMs} / {stats.p95LatencyMs} ms
                        </div>
                      </div>
                    </div>

                    <div className="h-44">
                      <ResponsiveContainer width="100%" height="100%">
                        <LineChart data={metrics}>
                          <CartesianGrid strokeDasharray="3 3" stroke="#1e293b" />
                          <XAxis dataKey="id" hide />
                          <YAxis tick={{ fontSize: 10, fill: '#94a3b8' }} width={35} />
                          <Tooltip
                            contentStyle={{
                              backgroundColor: '#0f172a',
                              borderColor: '#334155',
                              fontSize: '12px',
                            }}
                          />
                          <Line
                            type="monotone"
                            dataKey="latencyMs"
                            stroke="#f43f5e"
                            strokeWidth={2}
                            dot={false}
                          />
                        </LineChart>
                      </ResponsiveContainer>
                    </div>

                    {metrics.length > 0 && metrics[metrics.length - 1].cpuUsagePercent != null && (
                      <div className="mt-3 flex justify-between text-xs text-slate-400 border-t border-slate-800 pt-2">
                        <span>CPU: {metrics[metrics.length - 1].cpuUsagePercent?.toFixed(1)}%</span>
                        <span>Memory: {metrics[metrics.length - 1].memoryUsagePercent?.toFixed(1)}%</span>
                      </div>
                    )}
                  </>
                ) : (
                  <p className="text-xs text-slate-400">Select a service to inspect latency trends.</p>
                )}
              </div>

              <div className="p-4 bg-slate-900 border border-slate-800 rounded-xl">
                <h3 className="text-sm font-semibold mb-2">Recent SSE Events</h3>
                {recentEvents.length === 0 ? (
                  <p className="text-xs text-slate-400">Listening for live status transitions...</p>
                ) : (
                  <div className="space-y-2 max-h-56 overflow-y-auto">
                    {recentEvents.map((ev, idx) => (
                      <div key={idx} className="text-xs p-2 rounded-lg bg-slate-950 border border-slate-800">
                        <div className="flex justify-between font-medium">
                          <span>{ev.serviceName}</span>
                          <span className="text-slate-400">
                            {ev.previousStatus} → {ev.currentStatus}
                          </span>
                        </div>
                        <p className="text-slate-400 mt-0.5 text-[11px]">{ev.reason}</p>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            </div>
          </div>
        )}

        {/* Tab 2: Incidents */}
        {tab === 'incidents' && (
          <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-950 text-slate-400 border-b border-slate-800">
                <tr>
                  <th className="p-3">Service</th>
                  <th className="p-3">Severity</th>
                  <th className="p-3">Status</th>
                  <th className="p-3">Description</th>
                  <th className="p-3">Detected</th>
                  <th className="p-3">Downtime</th>
                  <th className="p-3">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800">
                {incidents.map((inc) => (
                  <tr key={inc.id} className="hover:bg-slate-800/40">
                    <td className="p-3 font-medium">{inc.serviceName}</td>
                    <td className="p-3">{inc.severity}</td>
                    <td className="p-3">{inc.status}</td>
                    <td className="p-3 max-w-xs truncate">{inc.description}</td>
                    <td className="p-3 text-slate-400">{new Date(inc.detectionTime).toLocaleString()}</td>
                    <td className="p-3">{inc.downtimeSeconds}s</td>
                    <td className="p-3 space-x-2">
                      {canOperate && inc.status !== 'RESOLVED' && (
                        <>
                          {inc.status !== 'ACKNOWLEDGED' && (
                            <button
                              onClick={() => api.acknowledgeIncident(inc.id).then(loadAll)}
                              className="px-2 py-1 rounded bg-amber-500/15 text-amber-300 border border-amber-500/30"
                            >
                              Ack
                            </button>
                          )}
                          <button
                            onClick={() => api.resolveIncident(inc.id).then(loadAll)}
                            className="px-2 py-1 rounded bg-emerald-500/15 text-emerald-300 border border-emerald-500/30"
                          >
                            Resolve
                          </button>
                        </>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {/* Tab 3: Recovery Logs */}
        {tab === 'recovery' && (
          <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-950 text-slate-400 border-b border-slate-800">
                <tr>
                  <th className="p-3">Service</th>
                  <th className="p-3">Action</th>
                  <th className="p-3">Target</th>
                  <th className="p-3">Attempt</th>
                  <th className="p-3">Status</th>
                  <th className="p-3">Initiated</th>
                  <th className="p-3">Reason / Notes</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800">
                {recoveryLogs.map((log) => (
                  <tr key={log.id} className="hover:bg-slate-800/40">
                    <td className="p-3 font-medium">{log.serviceName}</td>
                    <td className="p-3 font-mono">{log.actionType}</td>
                    <td className="p-3 font-mono">{log.targetIdentifier}</td>
                    <td className="p-3">{log.attemptNumber}</td>
                    <td className="p-3 font-semibold">{log.status}</td>
                    <td className="p-3 text-slate-400">{new Date(log.initiatedAt).toLocaleString()}</td>
                    <td className="p-3 text-slate-400">{log.failureReason || '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {/* Tab 4: Audit Logs (ADMIN only) */}
        {tab === 'audit' && isAdmin && (
          <div className="bg-slate-900 border border-slate-800 rounded-xl overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-950 text-slate-400 border-b border-slate-800">
                <tr>
                  <th className="p-3">Timestamp</th>
                  <th className="p-3">User</th>
                  <th className="p-3">Action</th>
                  <th className="p-3">Resource</th>
                  <th className="p-3">Details</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800">
                {auditLogs.map((a) => (
                  <tr key={a.id} className="hover:bg-slate-800/40">
                    <td className="p-3 text-slate-400">{new Date(a.timestamp).toLocaleString()}</td>
                    <td className="p-3 font-medium">{a.username || 'SYSTEM'}</td>
                    <td className="p-3 font-mono">{a.action}</td>
                    <td className="p-3">{a.resourceType}</td>
                    <td className="p-3 text-slate-400">{a.details}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </main>

      {showRegisterModal && (
        <RegisterServiceModal
          onClose={() => setShowRegisterModal(false)}
          onCreated={loadAll}
        />
      )}
    </div>
  );
}

function KpiCard({ label, value, icon }: { label: string; value: number; icon: React.ReactNode }) {
  return (
    <div className="p-4 rounded-xl bg-slate-900 border border-slate-800">
      <div className="flex items-center justify-between text-xs text-slate-400 mb-1">
        <span>{label}</span>
        {icon}
      </div>
      <div className="text-2xl font-bold text-slate-100">{value}</div>
    </div>
  );
}

export default App;
