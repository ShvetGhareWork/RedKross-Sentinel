import { useState } from 'react';
import {
  Activity,
  AlertTriangle,
  Copy,
  Cpu,
  Edit3,
  GitBranch,
  History,
  RotateCcw,
  Shield,
  Trash2,
  Wrench,
  X,
} from 'lucide-react';
import {
  Area,
  AreaChart,
  CartesianGrid,
  Line,
  LineChart,
  ReferenceLine,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import {
  HealthCheckItem,
  IncidentItem,
  MetricStats,
  RecoveryLogItem,
  ServiceItem,
} from '../types';
import { StatusBadge } from './StatusBadge';

interface Props {
  service: ServiceItem;
  allServices: ServiceItem[];
  metrics: HealthCheckItem[];
  stats: MetricStats | null;
  incidents: IncidentItem[];
  recoveryLogs: RecoveryLogItem[];
  canOperate: boolean;
  isAdmin: boolean;
  onClose: () => void;
  onSelectService: (id: string) => void;
  onRecover: (id: string) => void;
  onToggleMaintenance: (svc: ServiceItem) => void;
  onEdit: (svc: ServiceItem) => void;
  onDelete: (id: string) => void;
  onAckIncident: (id: string) => void;
  onResolveIncident: (id: string) => void;
  onCopyEndpoint: (url: string) => void;
}

type InspectorTab = 'telemetry' | 'probes' | 'incidents' | 'policy';

export function ServiceInspector({
  service,
  allServices,
  metrics,
  stats,
  incidents,
  recoveryLogs,
  canOperate,
  isAdmin,
  onClose,
  onSelectService,
  onRecover,
  onToggleMaintenance,
  onEdit,
  onDelete,
  onAckIncident,
  onResolveIncident,
  onCopyEndpoint,
}: Props) {
  const [subTab, setSubTab] = useState<InspectorTab>('telemetry');
  const [confirmDelete, setConfirmDelete] = useState(false);

  const serviceIncidents = incidents.filter((i) => i.serviceId === service.id);
  const serviceRecoveries = recoveryLogs.filter((r) => r.serviceId === service.id);
  const hasResourceMetrics = metrics.some(
    (m) => m.cpuUsagePercent != null || m.memoryUsagePercent != null
  );
  const chartData = metrics.map((m) => ({
    ...m,
    timeLabel: new Date(m.timestamp).toLocaleTimeString([], {
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
    }),
  }));

  const parentServices = (service.dependencies || [])
    .map((depId) => allServices.find((s) => s.id === depId))
    .filter((s): s is ServiceItem => Boolean(s));

  return (
    <div className="bg-[#111827] border border-slate-800 rounded-xl flex flex-col overflow-hidden">
      {/* Header */}
      <div className="p-5 border-b border-slate-800 bg-[#0F1623]">
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <div className="flex items-center gap-2.5 flex-wrap">
              <h2 className="text-base font-bold text-slate-100">{service.name}</h2>
              <StatusBadge status={service.status} />
            </div>
            {service.description && (
              <p className="text-xs text-slate-400 mt-1">{service.description}</p>
            )}
            <div className="flex items-center gap-2 mt-2">
              <code className="text-xs font-mono text-slate-300 bg-[#0B0F17] px-2 py-1 rounded border border-slate-800 truncate max-w-md">
                {service.healthEndpoint}
              </code>
              <button
                onClick={() => onCopyEndpoint(service.healthEndpoint)}
                className="p-1.5 rounded bg-slate-800 hover:bg-slate-700 text-slate-300"
                title="Copy endpoint"
              >
                <Copy className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>

          <button
            onClick={onClose}
            className="p-1.5 rounded-lg text-slate-400 hover:text-slate-100 hover:bg-slate-800"
            title="Close Inspector"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        {/* Action Toolbar */}
        {canOperate && (
          <div className="flex flex-wrap items-center gap-2 mt-4 pt-3 border-t border-slate-800/80">
            <button
              onClick={() => onRecover(service.id)}
              disabled={!service.recoveryPolicy?.enabled}
              title={
                service.recoveryPolicy?.enabled
                  ? 'Trigger Controlled Recovery'
                  : 'Enable Self-Healing in Edit Config first'
              }
              className="px-3 py-1.5 rounded-lg bg-sky-500/15 hover:bg-sky-500/25 disabled:opacity-40 disabled:cursor-not-allowed text-sky-300 border border-sky-500/30 text-xs font-medium inline-flex items-center gap-1.5"
            >
              <RotateCcw className="w-3.5 h-3.5" />
              {service.recoveryPolicy?.enabled ? 'Trigger Recovery' : 'Recovery Disabled'}
            </button>
            <button
              onClick={() => onToggleMaintenance(service)}
              className="px-3 py-1.5 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-200 border border-slate-700 text-xs font-medium inline-flex items-center gap-1.5"
            >
              <Wrench className="w-3.5 h-3.5" />
              {service.status === 'MAINTENANCE' ? 'Exit Maintenance' : 'Maintenance Mode'}
            </button>
            <button
              onClick={() => onEdit(service)}
              className="px-3 py-1.5 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-200 border border-slate-700 text-xs font-medium inline-flex items-center gap-1.5"
            >
              <Edit3 className="w-3.5 h-3.5" /> Edit Config
            </button>

            {isAdmin && (
              <div className="ml-auto">
                {!confirmDelete ? (
                  <button
                    onClick={() => setConfirmDelete(true)}
                    className="px-3 py-1.5 rounded-lg bg-rose-500/10 hover:bg-rose-500/20 text-rose-400 border border-rose-500/30 text-xs font-medium inline-flex items-center gap-1.5"
                  >
                    <Trash2 className="w-3.5 h-3.5" /> Delete
                  </button>
                ) : (
                  <div className="flex items-center gap-1.5">
                    <button
                      onClick={() => {
                        setConfirmDelete(false);
                        onDelete(service.id);
                      }}
                      className="px-2.5 py-1.5 rounded-lg bg-rose-600 hover:bg-rose-500 text-white text-xs font-medium"
                    >
                      Confirm Delete
                    </button>
                    <button
                      onClick={() => setConfirmDelete(false)}
                      className="px-2.5 py-1.5 rounded-lg bg-slate-800 text-slate-300 text-xs"
                    >
                      Cancel
                    </button>
                  </div>
                )}
              </div>
            )}
          </div>
        )}
      </div>

      {/* 30-Probe Availability Strip */}
      <div className="px-5 py-3 border-b border-slate-800 bg-[#0B0F17]">
        <div className="flex items-center justify-between text-[11px] text-slate-400 mb-1.5 tabular-nums">
          <span>Recent Availability (Last {metrics.length} Probes)</span>
          <span>
            Uptime:{' '}
            <strong className="text-emerald-400">
              {stats ? `${stats.uptimePercentage}%` : '—'}
            </strong>
          </span>
        </div>
        {metrics.length === 0 ? (
          <div className="h-5 flex items-center text-[11px] text-slate-500">
            Waiting for first health probe...
          </div>
        ) : (
          <div className="flex items-center gap-1 h-5">
            {metrics.map((m) => (
              <div
                key={m.id}
                title={`${new Date(m.timestamp).toLocaleTimeString()} · ${
                  m.available ? `HTTP ${m.statusCode}` : m.errorMessage || 'Failed'
                } · ${m.latencyMs.toFixed(1)} ms`}
                className={`flex-1 h-full rounded-sm transition-opacity hover:opacity-80 ${
                  m.available
                    ? m.latencyMs > service.expectedResponseTimeMs
                      ? 'bg-amber-500'
                      : 'bg-emerald-500'
                    : 'bg-rose-500'
                }`}
              />
            ))}
          </div>
        )}
      </div>

      {/* Inspector Sub-Tabs */}
      <div className="px-5 pt-3 border-b border-slate-800 flex gap-4 text-xs">
        {(
          [
            { id: 'telemetry', label: 'Telemetry Charts', icon: Activity },
            { id: 'probes', label: `Probe Logs (${metrics.length})`, icon: History },
            {
              id: 'incidents',
              label: `Incidents & Recovery (${serviceIncidents.length}/${serviceRecoveries.length})`,
              icon: AlertTriangle,
            },
            { id: 'policy', label: 'Policy & Dependencies', icon: Shield },
          ] as const
        ).map(({ id, label, icon: Icon }) => (
          <button
            key={id}
            onClick={() => setSubTab(id)}
            className={`pb-2.5 inline-flex items-center gap-1.5 border-b-2 font-medium transition ${
              subTab === id
                ? 'border-rose-500 text-slate-100'
                : 'border-transparent text-slate-400 hover:text-slate-200'
            }`}
          >
            <Icon className="w-3.5 h-3.5" />
            {label}
          </button>
        ))}
      </div>

      {/* Tab Body */}
      <div className="p-5 space-y-5">
        {subTab === 'telemetry' && (
          <>
            {/* Min / Avg / P95 / Max Strip */}
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 tabular-nums">
              <MiniStat label="Min Latency" value={stats ? `${stats.minLatencyMs} ms` : '—'} />
              <MiniStat label="Avg Latency" value={stats ? `${stats.avgLatencyMs} ms` : '—'} />
              <MiniStat label="P95 Latency" value={stats ? `${stats.p95LatencyMs} ms` : '—'} />
              <MiniStat label="Max Latency" value={stats ? `${stats.maxLatencyMs} ms` : '—'} />
            </div>

            {/* Latency Area Chart with SLA Threshold */}
            <div className="p-4 rounded-lg bg-[#0B0F17] border border-slate-800">
              <div className="flex items-center justify-between text-xs mb-3">
                <span className="font-medium text-slate-200">Response Latency (ms)</span>
                <span className="text-[11px] text-amber-400 tabular-nums">
                  --- SLA Ceiling: {service.expectedResponseTimeMs} ms
                </span>
              </div>
              <div className="h-48">
                <ResponsiveContainer width="100%" height="100%">
                  <AreaChart data={chartData}>
                    <defs>
                      <linearGradient id="latFill" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="5%" stopColor="#f43f5e" stopOpacity={0.35} />
                        <stop offset="95%" stopColor="#f43f5e" stopOpacity={0} />
                      </linearGradient>
                    </defs>
                    <CartesianGrid strokeDasharray="3 3" stroke="#1e293b" />
                    <XAxis dataKey="timeLabel" tick={{ fontSize: 10, fill: '#94a3b8' }} />
                    <YAxis tick={{ fontSize: 10, fill: '#94a3b8' }} width={40} />
                    <Tooltip
                      contentStyle={{
                        backgroundColor: '#111827',
                        borderColor: '#334155',
                        fontSize: '12px',
                      }}
                    />
                    <ReferenceLine
                      y={service.expectedResponseTimeMs}
                      stroke="#f59e0b"
                      strokeDasharray="4 4"
                    />
                    <Area
                      type="monotone"
                      dataKey="latencyMs"
                      name="Latency (ms)"
                      stroke="#f43f5e"
                      fillOpacity={1}
                      fill="url(#latFill)"
                      strokeWidth={2}
                    />
                  </AreaChart>
                </ResponsiveContainer>
              </div>
            </div>

            {/* CPU & Memory Utilization Chart */}
            {hasResourceMetrics && (
              <div className="p-4 rounded-lg bg-[#0B0F17] border border-slate-800">
                <div className="flex items-center justify-between text-xs mb-3">
                  <span className="font-medium text-slate-200 flex items-center gap-1.5">
                    <Cpu className="w-3.5 h-3.5 text-sky-400" />
                    CPU & Memory Utilization (%)
                  </span>
                  <div className="flex gap-3 text-[11px]">
                    <span className="text-sky-400">● CPU %</span>
                    <span className="text-emerald-400">● Memory %</span>
                  </div>
                </div>
                <div className="h-44">
                  <ResponsiveContainer width="100%" height="100%">
                    <LineChart data={chartData}>
                      <CartesianGrid strokeDasharray="3 3" stroke="#1e293b" />
                      <XAxis dataKey="timeLabel" tick={{ fontSize: 10, fill: '#94a3b8' }} />
                      <YAxis domain={[0, 100]} tick={{ fontSize: 10, fill: '#94a3b8' }} width={35} />
                      <Tooltip
                        contentStyle={{
                          backgroundColor: '#111827',
                          borderColor: '#334155',
                          fontSize: '12px',
                        }}
                      />
                      <Line
                        type="monotone"
                        dataKey="cpuUsagePercent"
                        name="CPU %"
                        stroke="#38bdf8"
                        strokeWidth={2}
                        dot={false}
                      />
                      <Line
                        type="monotone"
                        dataKey="memoryUsagePercent"
                        name="Memory %"
                        stroke="#10b981"
                        strokeWidth={2}
                        dot={false}
                      />
                    </LineChart>
                  </ResponsiveContainer>
                </div>
              </div>
            )}
          </>
        )}

        {subTab === 'probes' && (
          <div className="overflow-x-auto rounded-lg border border-slate-800">
            <table className="w-full text-left text-xs tabular-nums">
              <thead className="bg-[#0B0F17] text-slate-400 border-b border-slate-800">
                <tr>
                  <th className="p-2.5">Timestamp</th>
                  <th className="p-2.5">Status</th>
                  <th className="p-2.5">Latency</th>
                  <th className="p-2.5">CPU</th>
                  <th className="p-2.5">Memory</th>
                  <th className="p-2.5">Error</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-800/80">
                {[...metrics].reverse().map((m) => (
                  <tr key={m.id} className="hover:bg-slate-800/30">
                    <td className="p-2.5 text-slate-400">
                      {new Date(m.timestamp).toLocaleTimeString()}
                    </td>
                    <td className="p-2.5 font-mono">
                      <span className={m.available ? 'text-emerald-400' : 'text-rose-400'}>
                        {m.statusCode ?? 'ERR'}
                      </span>
                    </td>
                    <td className="p-2.5">{m.latencyMs.toFixed(1)} ms</td>
                    <td className="p-2.5 text-slate-300">
                      {m.cpuUsagePercent != null ? `${m.cpuUsagePercent.toFixed(1)}%` : '—'}
                    </td>
                    <td className="p-2.5 text-slate-300">
                      {m.memoryUsagePercent != null ? `${m.memoryUsagePercent.toFixed(1)}%` : '—'}
                    </td>
                    <td className="p-2.5 text-rose-300 truncate max-w-[200px]">
                      {m.errorMessage || '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {subTab === 'incidents' && (
          <div className="space-y-4">
            <div>
              <h4 className="text-xs font-semibold text-slate-300 mb-2">Service Incidents</h4>
              {serviceIncidents.length === 0 ? (
                <p className="text-xs text-slate-500">No incidents recorded for this service.</p>
              ) : (
                <div className="space-y-2">
                  {serviceIncidents.map((inc) => (
                    <div
                      key={inc.id}
                      className="p-3 rounded-lg bg-[#0B0F17] border border-slate-800 text-xs flex items-start justify-between gap-3"
                    >
                      <div>
                        <div className="flex items-center gap-2 font-medium">
                          <span className="text-rose-400">{inc.severity}</span>
                          <span className="text-slate-300">· {inc.status}</span>
                          <span className="text-slate-500 tabular-nums">
                            · {inc.downtimeSeconds}s downtime
                          </span>
                        </div>
                        <p className="text-slate-400 mt-1">{inc.description}</p>
                        <p className="text-[11px] text-slate-500 mt-1">
                          Detected: {new Date(inc.detectionTime).toLocaleString()}
                        </p>
                      </div>
                      {canOperate && inc.status !== 'RESOLVED' && (
                        <div className="flex gap-1.5 shrink-0">
                          {inc.status !== 'ACKNOWLEDGED' && (
                            <button
                              onClick={() => onAckIncident(inc.id)}
                              className="px-2 py-1 rounded bg-amber-500/15 text-amber-300 border border-amber-500/30"
                            >
                              Ack
                            </button>
                          )}
                          <button
                            onClick={() => onResolveIncident(inc.id)}
                            className="px-2 py-1 rounded bg-emerald-500/15 text-emerald-300 border border-emerald-500/30"
                          >
                            Resolve
                          </button>
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div>
              <h4 className="text-xs font-semibold text-slate-300 mb-2">Recovery Attempts</h4>
              {serviceRecoveries.length === 0 ? (
                <p className="text-xs text-slate-500">No recovery actions executed yet.</p>
              ) : (
                <div className="space-y-2">
                  {serviceRecoveries.map((rec) => (
                    <div
                      key={rec.id}
                      className="p-3 rounded-lg bg-[#0B0F17] border border-slate-800 text-xs flex justify-between gap-3"
                    >
                      <div>
                        <span className="font-mono text-slate-200">{rec.actionType}</span>{' '}
                        <span className="text-slate-400">({rec.targetIdentifier})</span>
                        <p className="text-[11px] text-slate-500 mt-0.5">
                          Attempt #{rec.attemptNumber} · {new Date(rec.initiatedAt).toLocaleString()}
                        </p>
                        {rec.failureReason && (
                          <p className="text-rose-300 mt-1">{rec.failureReason}</p>
                        )}
                      </div>
                      <span className="font-semibold text-slate-200 shrink-0">{rec.status}</span>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>
        )}

        {subTab === 'policy' && (
          <div className="space-y-4 text-xs">
            <div className="grid grid-cols-2 gap-3 p-4 rounded-lg bg-[#0B0F17] border border-slate-800 tabular-nums">
              <div>
                <span className="text-slate-400">Monitoring Interval</span>
                <p className="text-slate-100 font-medium mt-0.5">
                  {service.monitoringIntervalSeconds} seconds
                </p>
              </div>
              <div>
                <span className="text-slate-400">Expected SLA</span>
                <p className="text-slate-100 font-medium mt-0.5">
                  {service.expectedResponseTimeMs} ms
                </p>
              </div>
              <div>
                <span className="text-slate-400">Failure Threshold</span>
                <p className="text-slate-100 font-medium mt-0.5">
                  {service.failureThreshold} consecutive checks
                </p>
              </div>
              <div>
                <span className="text-slate-400">Self-Healing Policy</span>
                <p className="text-slate-100 font-medium mt-0.5">
                  {service.recoveryPolicy?.enabled
                    ? `${service.recoveryPolicy.actionType} (${service.recoveryPolicy.backoffStrategy})`
                    : 'Disabled'}
                </p>
              </div>
              {service.recoveryPolicy?.enabled && (
                <>
                  <div>
                    <span className="text-slate-400">Target Container</span>
                    <p className="text-sky-300 font-mono mt-0.5">
                      {service.recoveryPolicy.targetContainerName || '—'}
                    </p>
                  </div>
                  <div>
                    <span className="text-slate-400">Circuit Breaker Cap</span>
                    <p className="text-slate-100 font-medium mt-0.5">
                      {service.recoveryPolicy.maxAttemptsPerWindow} restarts /{' '}
                      {service.recoveryPolicy.windowMinutes} min
                    </p>
                  </div>
                </>
              )}
            </div>

            <div className="p-4 rounded-lg bg-[#0B0F17] border border-slate-800">
              <div className="flex items-center gap-1.5 font-medium text-slate-200 mb-2">
                <GitBranch className="w-3.5 h-3.5 text-sky-400" />
                Upstream Dependencies
              </div>
              {parentServices.length === 0 ? (
                <p className="text-slate-500">No upstream dependencies configured.</p>
              ) : (
                <div className="flex flex-wrap gap-2">
                  {parentServices.map((parent) => (
                    <button
                      key={parent.id}
                      onClick={() => onSelectService(parent.id)}
                      className="px-2.5 py-1.5 rounded-md bg-[#111827] hover:bg-slate-800 border border-slate-700 inline-flex items-center gap-2"
                    >
                      <span className="text-slate-200">{parent.name}</span>
                      <StatusBadge status={parent.status} />
                    </button>
                  ))}
                </div>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}

function MiniStat({ label, value }: { label: string; value: string }) {
  return (
    <div className="p-3 rounded-lg bg-[#0B0F17] border border-slate-800">
      <div className="text-[11px] text-slate-400">{label}</div>
      <div className="text-sm font-bold text-slate-100 mt-0.5">{value}</div>
    </div>
  );
}
