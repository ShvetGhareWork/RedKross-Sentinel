import { ServiceStatus } from '../types';

const STATUS_STYLES: Record<ServiceStatus, string> = {
  HEALTHY: 'bg-emerald-500/15 text-emerald-400 border-emerald-500/30',
  DEGRADED: 'bg-amber-500/15 text-amber-400 border-amber-500/30',
  UNAVAILABLE: 'bg-rose-500/15 text-rose-400 border-rose-500/30',
  RECOVERING: 'bg-sky-500/15 text-sky-400 border-sky-500/30 animate-pulse',
  MAINTENANCE: 'bg-slate-500/15 text-slate-300 border-slate-500/30',
  ESCALATED: 'bg-fuchsia-500/15 text-fuchsia-400 border-fuchsia-500/30',
};

export function StatusBadge({ status }: { status: ServiceStatus }) {
  return (
    <span
      className={`inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-semibold border ${STATUS_STYLES[status]}`}
    >
      {status}
    </span>
  );
}
