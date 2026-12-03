import {
  AuditLogItem,
  HealthCheckItem,
  IncidentItem,
  LoginResponse,
  MetricStats,
  PageResponse,
  RecoveryLogItem,
  ServiceItem,
  StatusChangeEvent,
} from '../types';

const TOKEN_KEY = 'sentinel_jwt';
const USER_KEY = 'sentinel_user';

export function getStoredToken(): string | null {
  return localStorage.getItem(TOKEN_KEY);
}

export function setAuthSession(auth: LoginResponse) {
  localStorage.setItem(TOKEN_KEY, auth.accessToken);
  localStorage.setItem(USER_KEY, JSON.stringify(auth.user));
}

export function clearAuthSession() {
  localStorage.removeItem(TOKEN_KEY);
  localStorage.removeItem(USER_KEY);
}

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const token = getStoredToken();
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...(options.headers as Record<string, string> | undefined),
  };
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  const res = await fetch(`/api/v1${path}`, { ...options, headers });
  if (res.status === 401) {
    clearAuthSession();
    throw new Error('Session expired or unauthorized. Please sign in again.');
  }
  if (!res.ok) {
    let message = `Request failed (${res.status})`;
    try {
      const errBody = await res.json();
      message = errBody.message || errBody.error || message;
    } catch {
      // ignore non-JSON error body
    }
    throw new Error(message);
  }
  if (res.status === 204) {
    return undefined as T;
  }
  return res.json();
}

export const api = {
  login: (username: string, password: string) =>
    request<LoginResponse>('/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    }),

  getServices: () => request<PageResponse<ServiceItem>>('/services?size=100'),

  getServiceById: (id: string) => request<ServiceItem>(`/services/${id}`),

  createService: (payload: {
    name: string;
    description?: string;
    healthEndpoint: string;
    monitoringIntervalSeconds: number;
    expectedResponseTimeMs: number;
    failureThreshold: number;
    dependencies?: string[];
    recoveryPolicy?: {
      enabled: boolean;
      actionType: 'RESTART_CONTAINER' | 'HTTP_RETRY';
      targetContainerName?: string;
      maxAttemptsPerWindow: number;
      windowMinutes: number;
      cooldownSeconds: number;
      backoffStrategy: 'FIXED' | 'EXPONENTIAL';
    };
  }) =>
    request<ServiceItem>('/services', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  updateService: (
    id: string,
    payload: {
      name?: string;
      description?: string;
      healthEndpoint?: string;
      monitoringIntervalSeconds?: number;
      expectedResponseTimeMs?: number;
      failureThreshold?: number;
      dependencies?: string[];
      recoveryPolicy?: {
        enabled: boolean;
        actionType: 'RESTART_CONTAINER' | 'HTTP_RETRY' | 'WEBHOOK';
        targetContainerName?: string | null;
        maxAttemptsPerWindow: number;
        windowMinutes: number;
        cooldownSeconds: number;
        backoffStrategy: 'FIXED' | 'EXPONENTIAL';
      };
    }
  ) =>
    request<ServiceItem>(`/services/${id}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),

  deleteService: (id: string) =>
    request<void>(`/services/${id}`, { method: 'DELETE' }),

  toggleMaintenance: (id: string, enabled: boolean) =>
    request<ServiceItem>(`/services/${id}/maintenance?enabled=${enabled}`, {
      method: 'POST',
    }),

  triggerRecovery: (id: string) =>
    request<RecoveryLogItem>(`/services/${id}/recover`, { method: 'POST' }),

  getIncidents: () => request<PageResponse<IncidentItem>>('/incidents?size=50'),

  acknowledgeIncident: (id: string) =>
    request<IncidentItem>(`/incidents/${id}/acknowledge`, { method: 'POST' }),

  resolveIncident: (id: string) =>
    request<IncidentItem>(`/incidents/${id}/resolve`, { method: 'POST' }),

  getServiceMetrics: (serviceId: string) =>
    request<PageResponse<HealthCheckItem>>(`/metrics/${serviceId}?size=30`),

  getServiceStats: (serviceId: string) =>
    request<MetricStats>(`/metrics/${serviceId}/stats`),

  getRecoveryLogs: () =>
    request<PageResponse<RecoveryLogItem>>('/recovery-logs?size=50'),

  getAuditLogs: () => request<PageResponse<AuditLogItem>>('/audit?size=50'),
};

/**
 * Fetch-based Server-Sent Events subscriber that sends the Authorization Bearer header.
 */
export function subscribeToStatusEvents(
  onStatusChange: (event: StatusChangeEvent) => void,
  onConnectionChange?: (connected: boolean) => void,
  onError?: (err: unknown) => void
): () => void {
  const controller = new AbortController();
  const token = getStoredToken();
  if (!token) return () => {};

  (async () => {
    try {
      const response = await fetch('/api/v1/events', {
        headers: { Authorization: `Bearer ${token}` },
        signal: controller.signal,
      });
      if (!response.body || !response.ok) {
        onConnectionChange?.(false);
        return;
      }
      onConnectionChange?.(true);

      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';

      while (true) {
        const { value, done } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });

        const frames = buffer.split('\n\n');
        buffer = frames.pop() || '';

        for (const frame of frames) {
          const lines = frame.split('\n');
          let eventName = 'message';
          let dataLine = '';
          for (const line of lines) {
            if (line.startsWith('event:')) eventName = line.slice(6).trim();
            if (line.startsWith('data:')) dataLine += line.slice(5).trim();
          }
          if (eventName === 'STATUS_CHANGE' && dataLine) {
            try {
              onStatusChange(JSON.parse(dataLine));
            } catch {
              // ignore malformed frame
            }
          }
        }
      }
      onConnectionChange?.(false);
    } catch (err) {
      if (!controller.signal.aborted) {
        onConnectionChange?.(false);
        onError?.(err);
      }
    }
  })();

  return () => controller.abort();
}
