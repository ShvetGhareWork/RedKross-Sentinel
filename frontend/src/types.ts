export type UserRole = 'ADMIN' | 'OPERATOR' | 'VIEWER';

export type ServiceStatus =
  | 'HEALTHY'
  | 'DEGRADED'
  | 'UNAVAILABLE'
  | 'RECOVERING'
  | 'MAINTENANCE'
  | 'ESCALATED';

export type IncidentSeverity = 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL';
export type IncidentStatus = 'TRIGGERED' | 'INVESTIGATING' | 'ACKNOWLEDGED' | 'RESOLVED';
export type RecoveryStatus = 'INITIATED' | 'SUCCESS' | 'FAILED' | 'SUPPRESSED' | 'DEPENDENCY_ABORT';

export interface UserProfile {
  id: string;
  username: string;
  role: UserRole;
  active: boolean;
}

export interface LoginResponse {
  accessToken: string;
  tokenType: string;
  expiresInMs: number;
  user: UserProfile;
}

export interface RecoveryPolicy {
  enabled: boolean;
  actionType: 'RESTART_CONTAINER' | 'HTTP_RETRY' | 'WEBHOOK';
  targetContainerName: string | null;
  maxAttemptsPerWindow: number;
  windowMinutes: number;
  cooldownSeconds: number;
  backoffStrategy: 'FIXED' | 'EXPONENTIAL';
}

export interface ServiceItem {
  id: string;
  name: string;
  description: string | null;
  healthEndpoint: string;
  monitoringIntervalSeconds: number;
  expectedResponseTimeMs: number;
  failureThreshold: number;
  consecutiveFailures: number;
  status: ServiceStatus;
  dependencies: string[];
  active: boolean;
  recoveryPolicy: RecoveryPolicy | null;
  createdAt: string;
  updatedAt: string;
}

export interface IncidentItem {
  id: string;
  serviceId: string;
  serviceName: string;
  severity: IncidentSeverity;
  status: IncidentStatus;
  description: string;
  consecutiveFailuresAtTrigger: number;
  detectionTime: string;
  acknowledgedByUsername: string | null;
  acknowledgedAt: string | null;
  resolutionTime: string | null;
  downtimeSeconds: number;
  recoveryAttempts: number;
}

export interface HealthCheckItem {
  id: number;
  timestamp: string;
  statusCode: number | null;
  latencyMs: number;
  available: boolean;
  cpuUsagePercent: number | null;
  memoryUsagePercent: number | null;
  errorMessage: string | null;
}

export interface MetricStats {
  serviceId: string;
  serviceName: string;
  totalSamples: number;
  avgLatencyMs: number;
  minLatencyMs: number;
  maxLatencyMs: number;
  p95LatencyMs: number;
  uptimePercentage: number;
}

export interface RecoveryLogItem {
  id: string;
  incidentId: string | null;
  serviceId: string;
  serviceName: string;
  actionType: string;
  targetIdentifier: string;
  attemptNumber: number;
  status: RecoveryStatus;
  failureReason: string | null;
  initiatedAt: string;
  completedAt: string | null;
  details: string;
}

export interface AuditLogItem {
  id: number;
  userId: string | null;
  username: string | null;
  action: string;
  resourceType: string;
  resourceId: string | null;
  timestamp: string;
  ipAddress: string | null;
  details: string;
}

export interface StatusChangeEvent {
  serviceId: string;
  serviceName: string;
  previousStatus: ServiceStatus;
  currentStatus: ServiceStatus;
  consecutiveFailures: number;
  lastLatencyMs: number;
  reason: string;
  timestamp: string;
}

export interface PageResponse<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}
