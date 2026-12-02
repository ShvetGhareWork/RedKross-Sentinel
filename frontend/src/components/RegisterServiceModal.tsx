import { useState } from 'react';
import { X } from 'lucide-react';
import { api } from '../api/client';

interface Props {
  onClose: () => void;
  onCreated: () => void;
}

export function RegisterServiceModal({ onClose, onCreated }: Props) {
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [healthEndpoint, setHealthEndpoint] = useState('http://demo-healthy:8081/health');
  const [interval, setInterval] = useState(10);
  const [slaMs, setSlaMs] = useState(500);
  const [failureThreshold, setFailureThreshold] = useState(3);
  const [recoveryEnabled, setRecoveryEnabled] = useState(true);
  const [targetContainer, setTargetContainer] = useState('demo-healthy');
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      await api.createService({
        name,
        description,
        healthEndpoint,
        monitoringIntervalSeconds: interval,
        expectedResponseTimeMs: slaMs,
        failureThreshold,
        recoveryPolicy: {
          enabled: recoveryEnabled,
          actionType: 'RESTART_CONTAINER',
          targetContainerName: recoveryEnabled ? targetContainer : undefined,
          maxAttemptsPerWindow: 3,
          windowMinutes: 15,
          cooldownSeconds: 60,
          backoffStrategy: 'EXPONENTIAL',
        },
      });
      onCreated();
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to register service');
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 px-4">
      <div className="w-full max-w-lg bg-slate-900 border border-slate-700 rounded-xl p-6 shadow-2xl">
        <div className="flex items-center justify-between mb-4">
          <h2 className="text-lg font-semibold text-slate-100">Register Monitored Service</h2>
          <button onClick={onClose} className="text-slate-400 hover:text-slate-200">
            <X className="w-5 h-5" />
          </button>
        </div>

        {error && (
          <div className="mb-4 p-3 rounded-lg bg-rose-500/10 border border-rose-500/30 text-rose-300 text-xs">
            {error}
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-3 text-sm">
          <div>
            <label className="block text-xs text-slate-300 mb-1">Service Name</label>
            <input
              type="text"
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="e.g. Demo Crash Service"
              className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-slate-100"
              required
            />
          </div>
          <div>
            <label className="block text-xs text-slate-300 mb-1">Description</label>
            <input
              type="text"
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder="Optional description"
              className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-slate-100"
            />
          </div>
          <div>
            <label className="block text-xs text-slate-300 mb-1">Health Endpoint (SSRF Validated)</label>
            <input
              type="url"
              value={healthEndpoint}
              onChange={(e) => setHealthEndpoint(e.target.value)}
              className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-slate-100 font-mono text-xs"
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
                className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-slate-100"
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
                className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-slate-100"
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
                className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-slate-100"
              />
            </div>
          </div>

          <div className="pt-2 border-t border-slate-800">
            <label className="flex items-center gap-2 text-xs text-slate-200 mb-2">
              <input
                type="checkbox"
                checked={recoveryEnabled}
                onChange={(e) => setRecoveryEnabled(e.target.checked)}
              />
              Enable Controlled Self-Healing (Container Restart)
            </label>
            {recoveryEnabled && (
              <input
                type="text"
                value={targetContainer}
                onChange={(e) => setTargetContainer(e.target.value)}
                placeholder="demo-*"
                className="w-full px-3 py-2 bg-slate-950 border border-slate-700 rounded-lg text-slate-100 font-mono text-xs"
              />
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
              disabled={submitting}
              className="px-4 py-2 rounded-lg bg-rose-600 hover:bg-rose-500 text-white text-xs font-medium disabled:opacity-50"
            >
              {submitting ? 'Registering...' : 'Register Service'}
            </button>
          </div>
        </form>
      </div>
    </div>
  );
}
