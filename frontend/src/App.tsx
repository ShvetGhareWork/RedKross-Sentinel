import { useEffect, useState, useCallback, useMemo } from 'react';
import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  FileText,
  Layers,
  LogOut,
  Plus,
  RefreshCw,
  RotateCcw,
  Search,
  Server,
  Shield,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { api, clearAuthSession, subscribeToStatusEvents } from './api/client';
import {
  AuditLogItem,
  HealthCheckItem,
  IncidentItem,
  MetricStats,
  RecoveryLogItem,
  ServiceItem,
  ServiceStatus,
  StatusChangeEvent,
  UserProfile,
} from './types';
import { LoginScreen } from './components/LoginScreen';
import { RegisterServiceModal } from './components/RegisterServiceModal';
import { BulkImportModal } from './components/BulkImportModal';
import { EditServiceModal } from './components/EditServiceModal';
import { ServiceCard } from './components/ServiceCard';
import { ServiceInspector } from './components/ServiceInspector';
import { ToastContainer, ToastItem } from './components/ToastContainer';

type NavSection = 'services' | 'incidents' | 'recovery' | 'audit';

export function App() {
  const [user, setUser] = useState<UserProfile | null>(() => {
    const raw = localStorage.getItem('sentinel_user');
    return raw ? JSON.parse(raw) : null;
  });

  const [section, setSection] = useState<NavSection>('services');
  const [services, setServices] = useState<ServiceItem[]>([]);
  const [incidents, setIncidents] = useState<IncidentItem[]>([]);
  const [recoveryLogs, setRecoveryLogs] = useState<RecoveryLogItem[]>([]);
  const [auditLogs, setAuditLogs] = useState<AuditLogItem[]>([]);
  const [recentEvents, setRecentEvents] = useState<StatusChangeEvent[]>([]);
  const [sseConnected, setSseConnected] = useState(false);

  const [searchQuery, setSearchQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState<ServiceStatus | 'ALL'>('ALL');
  const [selectedServiceId, setSelectedServiceId] = useState<string | null>(null);
  const [metrics, setMetrics] = useState<HealthCheckItem[]>([]);
  const [stats, setStats] = useState<MetricStats | null>(null);

  const [showRegisterModal, setShowRegisterModal] = useState(false);
  const [showBulkModal, setShowBulkModal] = useState(false);
  const [editingService, setEditingService] = useState<ServiceItem | null>(null);
  const [toasts, setToasts] = useState<ToastItem[]>([]);

  const canOperate = user?.role === 'ADMIN' || user?.role === 'OPERATOR';
  const isAdmin = user?.role === 'ADMIN';

  const pushToast = useCallback((type: ToastItem['type'], message: string) => {
    const id = `${Date.now()}-${Math.random()}`;
    setToasts((prev) => [...prev, { id, type, message }]);
    setTimeout(() => {
      setToasts((prev) => prev.filter((t) => t.id !== id));
    }, 4500);
  }, []);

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

      if (user.role === 'ADMIN') {
        const audRes = await api.getAuditLogs();
        setAuditLogs(audRes.content);
      }
    } catch (err) {
      pushToast('error', err instanceof Error ? err.message : 'Failed to load data');
    }
  }, [user, pushToast]);

  const loadServiceDetails = useCallback(async (serviceId: string) => {
    try {
      const [mRes, sRes] = await Promise.all([
        api.getServiceMetrics(serviceId),
        api.getServiceStats(serviceId),
      ]);
      setMetrics([...mRes.content].reverse());
      setStats(sRes);
    } catch {
      // ignore transient telemetry fetch error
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
    const unsubscribe = subscribeToStatusEvents(
      (ev) => {
        setRecentEvents((prev) => [ev, ...prev].slice(0, 12));
        setServices((prev) =>
          prev.map((s) =>
            s.id === ev.serviceId
              ? { ...s, status: ev.currentStatus, consecutiveFailures: ev.consecutiveFailures }
              : s
          )
        );
        pushToast('info', `${ev.serviceName}: ${ev.previousStatus} → ${ev.currentStatus}`);
        loadAll();
        if (selectedServiceId === ev.serviceId) {
          loadServiceDetails(ev.serviceId);
        }
      },
      (connected) => setSseConnected(connected)
    );
    return unsubscribe;
  }, [user, selectedServiceId, loadAll, loadServiceDetails, pushToast]);

  const filteredServices = useMemo(() => {
    return services.filter((s) => {
      const matchesStatus = statusFilter === 'ALL' || s.status === statusFilter;
      const q = searchQuery.trim().toLowerCase();
      const matchesQuery =
        !q ||
        s.name.toLowerCase().includes(q) ||
        s.healthEndpoint.toLowerCase().includes(q) ||
        (s.description || '').toLowerCase().includes(q);
      return matchesStatus && matchesQuery;
    });
  }, [services, statusFilter, searchQuery]);

  const selectedService = useMemo(
    () => services.find((s) => s.id === selectedServiceId) || null,
    [services, selectedServiceId]
  );

  if (!user) {
    return <LoginScreen onLoginSuccess={setUser} />;
  }

  const healthyCount = services.filter((s) => s.status === 'HEALTHY').length;
  const degradedCount = services.filter((s) => s.status === 'DEGRADED').length;
  const downCount = services.filter(
    (s) => s.status === 'UNAVAILABLE' || s.status === 'ESCALATED'
  ).length;
  const openIncidents = incidents.filter((i) => i.status !== 'RESOLVED').length;

  async function handleRecover(id: string) {
    try {
      const res = await api.triggerRecovery(id);
      pushToast(
        res.status === 'SUCCESS' ? 'success' : 'info',
        `Recovery ${res.status} for ${res.serviceName}`
      );
      loadAll();
      if (selectedServiceId === id) loadServiceDetails(id);
    } catch (err) {
      pushToast('error', err instanceof Error ? err.message : 'Recovery request failed');
    }
  }

  async function handleMaintenance(svc: ServiceItem) {
    try {
      const enable = svc.status !== 'MAINTENANCE';
      await api.toggleMaintenance(svc.id, enable);
      pushToast('info', `${svc.name} ${enable ? 'entered' : 'exited'} maintenance mode`);
      loadAll();
    } catch (err) {
      pushToast('error', err instanceof Error ? err.message : 'Failed to toggle maintenance');
    }
  }

  async function handleDelete(id: string) {
    try {
      await api.deleteService(id);
      if (selectedServiceId === id) setSelectedServiceId(null);
      pushToast('success', 'Service deregistered');
      loadAll();
    } catch (err) {
      pushToast('error', err instanceof Error ? err.message : 'Delete failed');
    }
  }

  return (
    <div className="min-h-screen bg-[#0B0F17] text-slate-100 flex">
      {/* Sidebar Navigation */}
      <aside className="w-60 shrink-0 border-r border-slate-800/90 bg-[#0D131F] hidden md:flex flex-col justify-between">
        <div>
          <div className="p-5 border-b border-slate-800/80 flex items-center gap-3">
            <div className="p-2 rounded-lg bg-rose-500/10 border border-rose-500/30 text-rose-400">
              <Shield className="w-5 h-5" />
            </div>
            <div>
              <div className="font-bold text-sm text-slate-100 leading-tight">RedKross Sentinel</div>
              <div className="text-[11px] text-slate-400">Self-Healing Console</div>
            </div>
          </div>

          <nav className="p-3 space-y-1 text-xs">
            <SidebarNavItem
              active={section === 'services'}
              onClick={() => setSection('services')}
              icon={<Server className="w-4 h-4" />}
              label="Services"
              badge={services.length}
            />
            <SidebarNavItem
              active={section === 'incidents'}
              onClick={() => setSection('incidents')}
              icon={<AlertTriangle className="w-4 h-4" />}
              label="Incidents"
              badge={openIncidents > 0 ? openIncidents : undefined}
              badgeTone="rose"
            />
            <SidebarNavItem
              active={section === 'recovery'}
              onClick={() => setSection('recovery')}
              icon={<RotateCcw className="w-4 h-4" />}
              label="Recovery History"
            />
            {isAdmin && (
              <SidebarNavItem
                active={section === 'audit'}
                onClick={() => setSection('audit')}
                icon={<FileText className="w-4 h-4" />}
                label="Audit Trail"
              />
            )}
          </nav>

          {/* Live Event Feed in Sidebar */}
          <div className="px-4 py-3 mt-4 border-t border-slate-800/80">
            <div className="flex items-center justify-between text-[11px] text-slate-400 mb-2">
              <span className="font-semibold uppercase tracking-wider">Live Stream</span>
              <span className="inline-flex items-center gap-1">
                {sseConnected ? (
                  <>
                    <Wifi className="w-3 h-3 text-emerald-400" />
                    <span className="text-emerald-400">Live</span>
                  </>
                ) : (
                  <>
                    <WifiOff className="w-3 h-3 text-amber-400" />
                    <span className="text-amber-400">Idle</span>
                  </>
                )}
              </span>
            </div>
            <div className="space-y-1.5 max-h-48 overflow-y-auto">
              {recentEvents.length === 0 ? (
                <p className="text-[11px] text-slate-500">Awaiting state transitions...</p>
              ) : (
                recentEvents.slice(0, 5).map((ev, i) => (
                  <div
                    key={i}
                    className="p-2 rounded bg-[#0B0F17] border border-slate-800/80 text-[11px]"
                  >
                    <div className="font-medium text-slate-200 truncate">{ev.serviceName}</div>
                    <div className="text-slate-400">
                      {ev.previousStatus} → {ev.currentStatus}
                    </div>
                  </div>
                ))
              )}
            </div>
          </div>
        </div>

        {/* User Footer */}
        <div className="p-4 border-t border-slate-800/80 text-xs flex items-center justify-between">
          <div>
            <div className="font-medium text-slate-200">{user.username}</div>
            <div className="text-[11px] text-rose-400 font-semibold">{user.role}</div>
          </div>
          <button
            onClick={() => {
              clearAuthSession();
              setUser(null);
            }}
            className="p-2 rounded-lg bg-slate-800/80 hover:bg-slate-700 text-slate-300"
            title="Sign Out"
          >
            <LogOut className="w-4 h-4" />
          </button>
        </div>
      </aside>

      {/* Main Content Area */}
      <div className="flex-1 flex flex-col min-w-0">
        {/* Top Bar */}
        <header className="h-14 border-b border-slate-800/90 bg-[#0D131F]/80 backdrop-blur px-6 flex items-center justify-between sticky top-0 z-20">
          <div className="flex items-center gap-3">
            <h1 className="text-sm font-semibold text-slate-100 capitalize">{section}</h1>
            <div className="hidden sm:flex items-center gap-3 text-xs text-slate-400 pl-3 border-l border-slate-800 tabular-nums">
              <span className="inline-flex items-center gap-1 text-emerald-400">
                <CheckCircle2 className="w-3.5 h-3.5" /> {healthyCount} Healthy
              </span>
              <span className="inline-flex items-center gap-1 text-amber-400">
                <Activity className="w-3.5 h-3.5" /> {degradedCount} Degraded
              </span>
              <span className="inline-flex items-center gap-1 text-rose-400">
                <AlertTriangle className="w-3.5 h-3.5" /> {downCount} Down
              </span>
            </div>
          </div>

          <div className="flex items-center gap-2">
            <button
              onClick={() => {
                loadAll();
                if (selectedServiceId) loadServiceDetails(selectedServiceId);
              }}
              className="p-2 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-300"
              title="Refresh Data"
            >
              <RefreshCw className="w-4 h-4" />
            </button>
            {isAdmin && (
              <>
                <button
                  onClick={() => setShowBulkModal(true)}
                  className="px-3 py-1.5 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-200 border border-slate-700 text-xs font-medium inline-flex items-center gap-1.5"
                >
                  <Layers className="w-3.5 h-3.5" /> Bulk Import
                </button>
                <button
                  onClick={() => setShowRegisterModal(true)}
                  className="px-3.5 py-1.5 rounded-lg bg-rose-600 hover:bg-rose-500 text-white text-xs font-medium inline-flex items-center gap-1.5"
                >
                  <Plus className="w-4 h-4" /> Register Service
                </button>
              </>
            )}
          </div>
        </header>

        {/* Mobile Nav */}
        <div className="md:hidden flex gap-1 p-2 border-b border-slate-800 bg-[#0D131F] overflow-x-auto text-xs">
          {(['services', 'incidents', 'recovery', ...(isAdmin ? ['audit'] : [])] as NavSection[]).map(
            (s) => (
              <button
                key={s}
                onClick={() => setSection(s)}
                className={`px-3 py-1.5 rounded-md capitalize ${
                  section === s ? 'bg-rose-600 text-white' : 'text-slate-300 bg-slate-800/60'
                }`}
              >
                {s}
              </button>
            )
          )}
        </div>

        {/* Workspace Body */}
        <main className="p-6 flex-1 overflow-y-auto">
          {section === 'services' && (
            <div className="space-y-4">
              {/* Search & Status Filter Strip */}
              <div className="flex flex-col sm:flex-row gap-3 items-stretch sm:items-center justify-between">
                <div className="relative flex-1 max-w-sm">
                  <Search className="w-4 h-4 text-slate-500 absolute left-3 top-1/2 -translate-y-1/2" />
                  <input
                    type="text"
                    value={searchQuery}
                    onChange={(e) => setSearchQuery(e.target.value)}
                    placeholder="Filter services by name or endpoint..."
                    className="w-full pl-9 pr-3 py-1.5 bg-[#111827] border border-slate-800 rounded-lg text-xs text-slate-100 focus:outline-none focus:border-rose-500"
                  />
                </div>

                <div className="flex flex-wrap gap-1.5 text-[11px]">
                  {(
                    [
                      'ALL',
                      'HEALTHY',
                      'DEGRADED',
                      'UNAVAILABLE',
                      'ESCALATED',
                      'MAINTENANCE',
                    ] as const
                  ).map((st) => (
                    <button
                      key={st}
                      onClick={() => setStatusFilter(st)}
                      className={`px-2.5 py-1 rounded-md border transition ${
                        statusFilter === st
                          ? 'bg-slate-800 border-slate-600 text-slate-100 font-medium'
                          : 'bg-[#111827] border-slate-800 text-slate-400 hover:text-slate-200'
                      }`}
                    >
                      {st}
                    </button>
                  ))}
                </div>
              </div>

              {/* Master-Detail Grid */}
              <div
                className={`grid gap-6 ${
                  selectedService ? 'grid-cols-1 xl:grid-cols-12' : 'grid-cols-1 md:grid-cols-2 xl:grid-cols-3'
                }`}
              >
                <div className={selectedService ? 'xl:col-span-5 space-y-3' : 'contents'}>
                  {filteredServices.length === 0 ? (
                    <div className="col-span-full p-10 text-center rounded-xl bg-[#111827] border border-slate-800 text-xs text-slate-400">
                      No matching services found.{' '}
                      {isAdmin && services.length === 0 && 'Click "Register Service" to add one.'}
                    </div>
                  ) : (
                    filteredServices.map((svc) => (
                      <ServiceCard
                        key={svc.id}
                        service={svc}
                        selected={selectedServiceId === svc.id}
                        onSelect={() => setSelectedServiceId(svc.id)}
                      />
                    ))
                  )}
                </div>

                {selectedService && (
                  <div className="xl:col-span-7">
                    <ServiceInspector
                      service={selectedService}
                      allServices={services}
                      metrics={metrics}
                      stats={stats}
                      incidents={incidents}
                      recoveryLogs={recoveryLogs}
                      canOperate={canOperate}
                      isAdmin={isAdmin}
                      onClose={() => setSelectedServiceId(null)}
                      onSelectService={(id) => setSelectedServiceId(id)}
                      onRecover={handleRecover}
                      onToggleMaintenance={handleMaintenance}
                      onEdit={(svc) => setEditingService(svc)}
                      onDelete={handleDelete}
                      onAckIncident={(id) =>
                        api.acknowledgeIncident(id).then(() => {
                          pushToast('success', 'Incident acknowledged');
                          loadAll();
                        })
                      }
                      onResolveIncident={(id) =>
                        api.resolveIncident(id).then(() => {
                          pushToast('success', 'Incident resolved');
                          loadAll();
                        })
                      }
                      onCopyEndpoint={(url) => {
                        navigator.clipboard?.writeText(url);
                        pushToast('info', 'Endpoint copied to clipboard');
                      }}
                    />
                  </div>
                )}
              </div>
            </div>
          )}

          {section === 'incidents' && (
            <div className="bg-[#111827] border border-slate-800 rounded-xl overflow-x-auto">
              <table className="w-full text-left text-xs tabular-nums">
                <thead className="bg-[#0D131F] text-slate-400 border-b border-slate-800">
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
                    <tr key={inc.id} className="hover:bg-slate-800/30">
                      <td className="p-3 font-medium">
                        <button
                          onClick={() => {
                            setSelectedServiceId(inc.serviceId);
                            setSection('services');
                          }}
                          className="text-sky-400 hover:underline"
                        >
                          {inc.serviceName}
                        </button>
                      </td>
                      <td className="p-3 font-semibold">{inc.severity}</td>
                      <td className="p-3">{inc.status}</td>
                      <td className="p-3 max-w-xs truncate text-slate-300">{inc.description}</td>
                      <td className="p-3 text-slate-400">
                        {new Date(inc.detectionTime).toLocaleString()}
                      </td>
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

          {section === 'recovery' && (
            <div className="bg-[#111827] border border-slate-800 rounded-xl overflow-x-auto">
              <table className="w-full text-left text-xs tabular-nums">
                <thead className="bg-[#0D131F] text-slate-400 border-b border-slate-800">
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
                    <tr key={log.id} className="hover:bg-slate-800/30">
                      <td className="p-3 font-medium">{log.serviceName}</td>
                      <td className="p-3 font-mono">{log.actionType}</td>
                      <td className="p-3 font-mono text-sky-300">{log.targetIdentifier}</td>
                      <td className="p-3">{log.attemptNumber}</td>
                      <td className="p-3 font-semibold">{log.status}</td>
                      <td className="p-3 text-slate-400">
                        {new Date(log.initiatedAt).toLocaleString()}
                      </td>
                      <td className="p-3 text-slate-400">{log.failureReason || '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}

          {section === 'audit' && isAdmin && (
            <div className="bg-[#111827] border border-slate-800 rounded-xl overflow-x-auto">
              <table className="w-full text-left text-xs tabular-nums">
                <thead className="bg-[#0D131F] text-slate-400 border-b border-slate-800">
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
                    <tr key={a.id} className="hover:bg-slate-800/30">
                      <td className="p-3 text-slate-400">
                        {new Date(a.timestamp).toLocaleString()}
                      </td>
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
      </div>

      {showRegisterModal && (
        <RegisterServiceModal
          onClose={() => setShowRegisterModal(false)}
          onCreated={() => {
            pushToast('success', 'Service registered');
            loadAll();
          }}
        />
      )}

      {showBulkModal && (
        <BulkImportModal
          onClose={() => setShowBulkModal(false)}
          onImported={(count) => {
            pushToast('success', `Launched ${count} monitored services`);
            loadAll();
          }}
        />
      )}

      {editingService && (
        <EditServiceModal
          service={editingService}
          allServices={services}
          onClose={() => setEditingService(null)}
          onUpdated={() => {
            pushToast('success', 'Service configuration updated');
            loadAll();
          }}
        />
      )}

      <ToastContainer
        toasts={toasts}
        onDismiss={(id) => setToasts((prev) => prev.filter((t) => t.id !== id))}
      />
    </div>
  );
}

function SidebarNavItem({
  active,
  onClick,
  icon,
  label,
  badge,
  badgeTone = 'slate',
}: {
  active: boolean;
  onClick: () => void;
  icon: React.ReactNode;
  label: string;
  badge?: number;
  badgeTone?: 'slate' | 'rose';
}) {
  return (
    <button
      onClick={onClick}
      className={`w-full flex items-center justify-between px-3 py-2 rounded-lg transition ${
        active
          ? 'bg-rose-600/15 text-rose-300 border border-rose-500/30 font-medium'
          : 'text-slate-400 hover:text-slate-200 hover:bg-slate-800/50 border border-transparent'
      }`}
    >
      <span className="inline-flex items-center gap-2.5">
        {icon}
        {label}
      </span>
      {badge !== undefined && (
        <span
          className={`px-1.5 py-0.5 rounded text-[10px] tabular-nums font-semibold ${
            badgeTone === 'rose'
              ? 'bg-rose-500/20 text-rose-300'
              : 'bg-slate-800 text-slate-300'
          }`}
        >
          {badge}
        </span>
      )}
    </button>
  );
}

export default App;
