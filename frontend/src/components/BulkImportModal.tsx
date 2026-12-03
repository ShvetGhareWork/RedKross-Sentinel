import { useMemo, useState } from 'react';
import { CheckCircle2, AlertCircle, Layers, X, Loader2 } from 'lucide-react';
import { api } from '../api/client';

interface Props {
  onClose: () => void;
  onImported: (createdCount: number) => void;
}

interface ParsedRow {
  rawUrl: string;
  name: string;
  targetContainer: string;
  validUrl: boolean;
  error?: string;
}

interface ImportResult {
  name: string;
  url: string;
  ok: boolean;
  message: string;
}

function deriveServiceName(rawUrl: string, usedNames: Set<string>): { name: string; targetContainer: string; valid: boolean } {
  try {
    const u = new URL(rawUrl.trim());
    if (u.protocol !== 'http:' && u.protocol !== 'https:') {
      return { name: '', targetContainer: '', valid: false };
    }

    const host = u.hostname.toLowerCase();
    const port = u.port;
    const pathParts = u.pathname
      .split('/')
      .map((p) => p.trim())
      .filter((p) => p && p.toLowerCase() !== 'health' && p.toLowerCase() !== 'status');

    const isIp = /^\d{1,3}(\.\d{1,3}){3}$/.test(host);
    let base = '';

    if (host.startsWith('demo-')) {
      base = host;
    } else if (isIp) {
      base = pathParts.length > 0 ? pathParts.slice(0, 2).join('-') : 'service';
      if (port) base += `-${port}`;
    } else {
      base = host.replace(/^www\./, '').replace(/\./g, '-');
      if (pathParts.length > 0) {
        base += `-${pathParts[0]}`;
      } else if (port) {
        base += `-${port}`;
      }
    }

    base = base.replace(/[^a-zA-Z0-9_-]/g, '-').replace(/-+/g, '-').replace(/^-|-$/g, '');
    if (base.length < 2) base = `svc-${port || 'endpoint'}`;
    if (base.length > 90) base = base.slice(0, 90);

    let candidate = base;
    let suffix = 2;
    while (usedNames.has(candidate.toLowerCase())) {
      candidate = `${base}-${suffix++}`;
    }
    usedNames.add(candidate.toLowerCase());

    const targetContainer = candidate.startsWith('demo-') ? candidate : '';
    return { name: candidate, targetContainer, valid: true };
  } catch {
    return { name: '', targetContainer: '', valid: false };
  }
}

export function BulkImportModal({ onClose, onImported }: Props) {
  const [rawInput, setRawInput] = useState(
    'http://192.168.0.100:8081/health\nhttp://192.168.0.100:8082/health\nhttp://192.168.0.100:8083/health'
  );
  const [interval, setInterval] = useState(10);
  const [slaMs, setSlaMs] = useState(500);
  const [failureThreshold, setFailureThreshold] = useState(3);
  const [nameOverrides, setNameOverrides] = useState<Record<number, string>>({});
  const [submitting, setSubmitting] = useState(false);
  const [results, setResults] = useState<ImportResult[] | null>(null);

  const parsedRows: ParsedRow[] = useMemo(() => {
    const lines = rawInput
      .split(/[\r\n,\s]+/)
      .map((l) => l.trim())
      .filter(Boolean);

    const usedNames = new Set<string>();
    return lines.map((line, idx) => {
      const derived = deriveServiceName(line, usedNames);
      const override = nameOverrides[idx];
      return {
        rawUrl: line,
        name: override !== undefined ? override : derived.name,
        targetContainer: derived.targetContainer,
        validUrl: derived.valid,
        error: derived.valid ? undefined : 'Invalid HTTP/HTTPS URL',
      };
    });
  }, [rawInput, nameOverrides]);

  const validRows = parsedRows.filter((r) => r.validUrl && r.name.trim().length >= 2);

  async function handleImportAll() {
    if (validRows.length === 0) return;
    setSubmitting(true);
    setResults(null);

    const settled = await Promise.allSettled(
      validRows.map((row) =>
        api.createService({
          name: row.name.trim(),
          description: `Bulk imported from ${row.rawUrl}`,
          healthEndpoint: row.rawUrl,
          monitoringIntervalSeconds: interval,
          expectedResponseTimeMs: slaMs,
          failureThreshold,
          recoveryPolicy: {
            enabled: row.targetContainer.startsWith('demo-'),
            actionType: 'RESTART_CONTAINER',
            targetContainerName: row.targetContainer.startsWith('demo-')
              ? row.targetContainer
              : undefined,
            maxAttemptsPerWindow: 3,
            windowMinutes: 15,
            cooldownSeconds: 60,
            backoffStrategy: 'EXPONENTIAL',
          },
        })
      )
    );

    const out: ImportResult[] = settled.map((res, idx) => {
      const row = validRows[idx];
      if (res.status === 'fulfilled') {
        return { name: row.name, url: row.rawUrl, ok: true, message: 'Registered & monitoring started' };
      }
      return {
        name: row.name,
        url: row.rawUrl,
        ok: false,
        message: res.reason instanceof Error ? res.reason.message : 'Registration failed',
      };
    });

    setResults(out);
    setSubmitting(false);
    const createdCount = out.filter((r) => r.ok).length;
    if (createdCount > 0) {
      onImported(createdCount);
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 px-4">
      <div className="w-full max-w-2xl bg-[#111827] border border-slate-700 rounded-xl p-6 shadow-2xl max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between mb-4">
          <div className="flex items-center gap-2.5">
            <Layers className="w-5 h-5 text-rose-400" />
            <div>
              <h2 className="text-base font-semibold text-slate-100">Bulk Import Endpoints</h2>
              <p className="text-xs text-slate-400">
                Paste URLs (one per line) — names are auto-extracted and editable before launch.
              </p>
            </div>
          </div>
          <button onClick={onClose} className="text-slate-400 hover:text-slate-200">
            <X className="w-5 h-5" />
          </button>
        </div>

        <div className="space-y-4 text-xs">
          <div>
            <label className="block text-slate-300 font-medium mb-1">
              Endpoints (newline, space, or comma separated)
            </label>
            <textarea
              rows={4}
              value={rawInput}
              onChange={(e) => {
                setRawInput(e.target.value);
                setResults(null);
              }}
              placeholder="http://192.168.0.100:8081/health&#10;https://api.github.com/zen"
              className="w-full px-3 py-2 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 font-mono text-xs focus:outline-none focus:border-rose-500"
            />
          </div>

          <div className="grid grid-cols-3 gap-3">
            <div>
              <label className="block text-slate-400 mb-1">Default Interval (s)</label>
              <input
                type="number"
                min={1}
                max={300}
                value={interval}
                onChange={(e) => setInterval(Number(e.target.value))}
                className="w-full px-3 py-1.5 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 tabular-nums"
              />
            </div>
            <div>
              <label className="block text-slate-400 mb-1">Default SLA (ms)</label>
              <input
                type="number"
                min={50}
                max={10000}
                value={slaMs}
                onChange={(e) => setSlaMs(Number(e.target.value))}
                className="w-full px-3 py-1.5 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 tabular-nums"
              />
            </div>
            <div>
              <label className="block text-slate-400 mb-1">Fail Threshold</label>
              <input
                type="number"
                min={1}
                max={20}
                value={failureThreshold}
                onChange={(e) => setFailureThreshold(Number(e.target.value))}
                className="w-full px-3 py-1.5 bg-[#0B0F17] border border-slate-700 rounded-lg text-slate-100 tabular-nums"
              />
            </div>
          </div>

          {/* Live Preview Table */}
          {parsedRows.length > 0 && (
            <div className="rounded-lg border border-slate-800 overflow-hidden">
              <div className="bg-[#0B0F17] px-3 py-2 border-b border-slate-800 flex justify-between text-slate-400">
                <span>Preview ({validRows.length} valid endpoints)</span>
                <span>Names auto-generated from URLs</span>
              </div>
              <div className="max-h-48 overflow-y-auto divide-y divide-slate-800/80">
                {parsedRows.map((row, idx) => (
                  <div key={idx} className="px-3 py-2 flex items-center gap-3 bg-[#0D131F]/60">
                    <input
                      type="text"
                      value={row.name}
                      disabled={!row.validUrl}
                      onChange={(e) =>
                        setNameOverrides((prev) => ({ ...prev, [idx]: e.target.value }))
                      }
                      className="w-44 px-2 py-1 rounded bg-[#0B0F17] border border-slate-700 text-slate-100 text-xs"
                    />
                    <span className="flex-1 font-mono text-slate-400 truncate">{row.rawUrl}</span>
                    {!row.validUrl && (
                      <span className="text-rose-400 shrink-0">{row.error}</span>
                    )}
                  </div>
                ))}
              </div>
            </div>
          )}

          {/* Per-item Import Results */}
          {results && (
            <div className="rounded-lg border border-slate-800 bg-[#0B0F17] p-3 space-y-1.5 max-h-40 overflow-y-auto">
              {results.map((r, i) => (
                <div key={i} className="flex items-center gap-2 text-xs">
                  {r.ok ? (
                    <CheckCircle2 className="w-4 h-4 text-emerald-400 shrink-0" />
                  ) : (
                    <AlertCircle className="w-4 h-4 text-rose-400 shrink-0" />
                  )}
                  <span className="font-medium text-slate-200">{r.name}:</span>
                  <span className={r.ok ? 'text-emerald-300' : 'text-rose-300'}>{r.message}</span>
                </div>
              ))}
            </div>
          )}

          <div className="flex justify-end gap-2 pt-2">
            <button
              type="button"
              onClick={onClose}
              className="px-4 py-2 rounded-lg bg-slate-800 hover:bg-slate-700 text-slate-200 font-medium"
            >
              Close
            </button>
            <button
              type="button"
              disabled={submitting || validRows.length === 0}
              onClick={handleImportAll}
              className="px-4 py-2 rounded-lg bg-rose-600 hover:bg-rose-500 text-white font-medium disabled:opacity-50 inline-flex items-center gap-2"
            >
              {submitting && <Loader2 className="w-3.5 h-3.5 animate-spin" />}
              {submitting ? 'Launching...' : `Launch All (${validRows.length})`}
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
