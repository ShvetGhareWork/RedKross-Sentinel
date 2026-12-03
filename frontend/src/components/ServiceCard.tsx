import { ChevronRight, Clock, ShieldCheck, AlertTriangle } from 'lucide-react';
import { ServiceItem } from '../types';
import { StatusBadge } from './StatusBadge';

interface Props {
  service: ServiceItem;
  selected: boolean;
  onSelect: () => void;
}

export function ServiceCard({ service, selected, onSelect }: Props) {
  const failureRatio = `${service.consecutiveFailures}/${service.failureThreshold}`;

  return (
    <div
      onClick={onSelect}
      className={`group rounded-lg border p-4 cursor-pointer transition-colors ${
        selected
          ? 'bg-[#131C2E] border-rose-500/70'
          : 'bg-[#111827] border-slate-800 hover:border-slate-700 hover:bg-[#151E30]'
      }`}
    >
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0 flex-1">
          <div className="flex items-center gap-2.5 flex-wrap">
            <h3 className="font-semibold text-sm text-slate-100 truncate">{service.name}</h3>
            <StatusBadge status={service.status} />
            {service.recoveryPolicy?.enabled && (
              <span className="inline-flex items-center gap-1 text-[11px] px-2 py-0.5 rounded bg-slate-800/80 text-sky-300 border border-slate-700/80">
                <ShieldCheck className="w-3 h-3" />
                {service.recoveryPolicy.targetContainerName || service.recoveryPolicy.actionType}
              </span>
            )}
          </div>

          {service.description && (
            <p className="text-xs text-slate-400 mt-1 line-clamp-1">{service.description}</p>
          )}

          <p className="text-xs font-mono text-slate-400 mt-1.5 truncate">{service.healthEndpoint}</p>
        </div>

        <ChevronRight
          className={`w-4 h-4 shrink-0 mt-1 transition-transform ${
            selected ? 'text-rose-400 translate-x-0.5' : 'text-slate-500 group-hover:text-slate-300'
          }`}
        />
      </div>

      <div className="mt-3 pt-3 border-t border-slate-800/80 flex items-center justify-between text-[11px] text-slate-400 tabular-nums">
        <div className="flex items-center gap-4">
          <span className="inline-flex items-center gap-1">
            <Clock className="w-3 h-3 text-slate-500" />
            Every {service.monitoringIntervalSeconds}s
          </span>
          <span>SLA ≤ {service.expectedResponseTimeMs} ms</span>
          <span
            className={`inline-flex items-center gap-1 ${
              service.consecutiveFailures > 0 ? 'text-amber-400 font-medium' : ''
            }`}
          >
            {service.consecutiveFailures > 0 && <AlertTriangle className="w-3 h-3" />}
            Failures: {failureRatio}
          </span>
        </div>
        <span className="text-slate-500 group-hover:text-slate-300">Inspect →</span>
      </div>
    </div>
  );
}
