import { useState } from 'react';
import { X } from 'lucide-react';
import { api } from '../api/client';
import { ServiceItem } from '../types';

interface Props {
  service: ServiceItem;
  allServices: ServiceItem[];
  onClose: () => void;
  onUpdated: (updated: ServiceItem) => void;
}

export function EditServiceModal({ service, allServices, onClose, onUpdated }: Props) {
  const [name, setName] = useState(service.name);
  const [description, setDescription] = useState(service.description || '');
  const [healthEndpoint, setHealthEndpoint] = useState(service.healthEndpoint);
  const [interval, setInterval] = useState(service.monitoringIntervalSeconds);
  const [slaMs, setSlaMs] = useState(service.expectedResponseTimeMs);
  const [failureThreshold, setFailureThreshold] = useState(service.failureThreshold);
  const [dependencies, setDependencies] = useState<string[]>(service.dependencies || []);

  const [recoveryEnabled, setRecoveryEnabled] = useState(service.recoveryPolicy?.enabled ?? true);
  const [actionType, setActionType] = useState<'RESTART_CONTAINER' | 'HTTP_RETRY' | 'WEBHOOK'>(
    service.recoveryPolicy?.actionType ?? 'RESTART_CONTAINER'
  );
  const [targetContainer, setTargetContainer] = useState(
    service.recoveryPolicy?.targetContainerName || ''
  );
  const [maxAttempts, setMaxAttempts] = useState(service.recoveryPolicy?.maxAttemptsPerWindow ?? 3);
  const [windowMinutes, setWindowMinutes] = useState(service.recoveryPolicy?.windowMinutes ?? 15);
  const [backoff, setBackoff] = useState<'FIXED' | 'EXPONENTIAL'>(
    service.recoveryPolicy?.backoffStrategy ?? 'EXPONENTIAL'
  );

  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);

  const candidateParents = allServices.filter((s) => s.id !== service.id);

  function toggleDep(depId: string) {
    setDependencies((prev) =>
      prev.includes(depId) ? prev.filter((id) => id !== depId) : [...prev, depId]
    );
  }

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError(null);
    setSaving(true);
    try {
      const updated = await api.updateService(service.id, {
        name,
        description,
        healthEndpoint,
        monitoringIntervalSeconds: interval,
        expectedResponseTimeMs: slaMs,
        failureThreshold,
        dependencies,
        recoveryPolicy: {
          enabled: recoveryEnabled,
          actionType,
          targetContainerName: recoveryEnabled && actionType === 'RESTART_CONTAINER' ? targetContainer : null,
          maxAttemptsPerWindow: maxAttempts,
          windowMinutes,
          cooldownSeconds: service.recoveryPolicy?.cooldownSeconds ?? 60,
          backoffStrategy: backoff,
        },
      });
      onUpdated(updated);
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update service');
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 px-4">
      <div className="w-full max-w-xl bg-[#111827] border border-slate-700 rounded-xl p-6 shadow-2xl max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between mb-4">
          <h2 className="text-base font-semibold text-slate-100">Edit Service Configuration</h2>
          <button onClick={onClose} className="text-slate-400 hover:text-slate-200">
            <X className="w-5 h-5" />
          </button>
        </div>

        {error && (
          <div className="mb-4 p-3 rounded-lg bg-rose-500/10 border border-rose-500/30 text-rose-300 text-xs">
            {error}
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-3.5 text-sm">
          <div>
            <label className="block text-xs text-slate-300 mb-1">Service Name</label>
            <input
              type="text"
              value={name}
              onChange={(e) => setName(e.target.value)}
              className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100"
              required
            />
          </div>

          <div>
            <label className="block text-xs text-slate-300 mb-1">Description</label>
            <input
              type="text"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100"
            />
          </div>

          <div>
            <label className="block text-xs text-slate-300 mb-1">Health Endpoint</label>
            <input
              type="url"
              value={healthEndpoint}
              onChange={(e) => setHealthEndpoint(e.target.value)}
              className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 font-mono text-xs"
              required
            />
          </div>

          <div className="grid grid-cols-3 gap-3">
            <div>
              <label className="block text-xs text-slate-300 mb-1">Interval (s)</label>
              <input
                type="number"
                min={1}
                max={300}
                value={interval}
                onChange={(e) => setInterval(Number(e.target.value))}
                className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 tabular-nums"
              />
            </div>
            <div>
              <label className="block text-xs text-slate-300 mb-1">SLA (ms)</label>
              <input
                type="number"
                min={50}
                max={10000}
                value={slaMs}
                onChange={(e) => setSlaMs(Number(e.target.value))}
                className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 tabular-nums"
              />
            </div>
            <div>
              <label className="block text-xs text-slate-300 mb-1">Fail Threshold</label>
              <input
                type="number"
                min={1}
                max={20}
                value={failureThreshold}
                onChange={(e) => setFailureThreshold(Number(e.target.value))}
                className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 tabular-nums"
              />
            </div>
          </div>

          {candidateParents.length > 0 && (
            <div className="pt-2 border-t border-slate-800">
              <label className="block text-xs text-slate-300 mb-1.5">
                Upstream Dependencies (prevent cascading restarts)
              </label>
              <div className="flex flex-wrap gap-2">
                {candidateParents.map((p) => (
                  <button
                    key={p.id}
                    type="button"
                    onClick={() => toggleDep(p.id)}
                    className={`px-2.5 py-1 rounded-md text-xs border transition ${
                      dependencies.includes(p.id)
                        ? 'bg-sky-500/20 border-sky-500/50 text-sky-300'
                        : 'bg-[#0B0F17] border-slate-700 text-slate-400 hover:text-slate-200'
                    }`}
                  >
                    {p.name}
                  </button>
                ))}
              </div>
            </div>
          )}

          <div className="pt-2 border-t border-slate-800 space-y-2.5">
            <label className="flex items-center gap-2 text-xs text-slate-200">
              <input
                type="checkbox"
                checked={recoveryEnabled}
                onChange={(e) => setRecoveryEnabled(e.target.checked)}
              />
              Enable Controlled Self-Healing
            </label>

            {recoveryEnabled && (
              <div className="grid grid-cols-2 gap-3">
                <div className="col-span-2">
                  <label className="block text-xs text-slate-400 mb-1">Recovery Action Type</label>
                  <select
                    value={actionType}
                    onChange={(e) =>
                      setActionType(e.target.value as 'RESTART_CONTAINER' | 'HTTP_RETRY' | 'WEBHOOK')
                    }
                    className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 text-xs"
                  >
                    <option value="RESTART_CONTAINER">RESTART_CONTAINER (Docker Proxy)</option>
                    <option value="HTTP_RETRY">HTTP_RETRY (Verify &amp; Auto-Resolve)</option>
                  </select>
                </div>
                {actionType === 'RESTART_CONTAINER' && (
                  <div className="col-span-2">
                    <label className="block text-xs text-slate-400 mb-1">
                      Target Container (<code>demo-*</code>)
                    </label>
                    <input
                      type="text"
                      value={targetContainer}
                      onChange={(e) => setTargetContainer(e.target.value)}
                      className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 font-mono text-xs"
                    />
                  </div>
                )}
                <div>
                  <label className="block text-xs text-slate-400 mb-1">Max Attempts / {windowMinutes}m</label>
                  <input
                    type="number"
                    min={1}
                    max={10}
                    value={maxAttempts}
                    onChange={(e) => setMaxAttempts(Number(e.target.value))}
                    className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 tabular-nums"
                  />
                </div>
                <div>
                  <label className="block text-xs text-slate-400 mb-1">Backoff Strategy</label>
                  <select
                    value={backoff}
                    onChange={(e) => setBackoff(e.target.value as 'FIXED' | 'EXPONENTIAL')}
                    className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 text-xs"
                  >
                    <option value="EXPONENTIAL">EXPONENTIAL</option>
                    <option value="FIXED">FIXED</option>
                  </select>
                </div>
              </div>
            )}
          </div>

          <div className="flex justify-end gap-2 pt-3">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-200 text-xs font-medium"
            >
              Cancel
            </button>
            <button
              type="submit"
              disabled={saving}
              className="px-4 py-2 rounded-lg bg-rose-600 hover:bg-rose-500 text-white text-xs font-medium disabled:opacity-50"
            >
              {saving ? 'Saving...' : 'Save Changes'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
