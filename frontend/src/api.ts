import type {
  AnalyticsView,
  AuthResponse,
  BlastRadiusView,
  EscalationPolicyView,
  HealthCheckLogView,
  IncidentEventView,
  IncidentSeverity,
  IncidentStatus,
  IncidentView,
  OnlineResponderView,
  OutboxEventView,
  Role,
  ServiceDependencyView,
  ServiceView,
  UserView,
} from './types';

async function request<T>(
  path: string,
  options: RequestInit = {},
  token?: string | null
): Promise<T> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...(options.headers as Record<string, string> | undefined),
  };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }

  const res = await fetch(path, { ...options, headers });
  if (!res.ok) {
    let message = `HTTP ${res.status}`;
    try {
      const errBody = await res.json();
      if (errBody?.message) message = errBody.message;
    } catch {
      // ignore non-json error bodies
    }
    throw new Error(message);
  }
  if (res.status === 204) {
    return undefined as T;
  }
  return res.json() as Promise<T>;
}

export const api = {
  register: (body: {
    organizationName: string;
    fullName: string;
    email: string;
    password: string;
  }) =>
    request<AuthResponse>('/api/auth/register', {
      method: 'POST',
      body: JSON.stringify(body),
    }),

  login: (body: { email: string; password: string }) =>
    request<AuthResponse>('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify(body),
    }),

  me: (token: string) => request<UserView>('/api/auth/me', {}, token),

  members: (token: string) => request<UserView[]>('/api/auth/members', {}, token),

  createMember: (
    token: string,
    body: { fullName: string; email: string; password: string; role: Role }
  ) =>
    request<UserView>(
      '/api/auth/members',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  listServices: (token: string) =>
    request<ServiceView[]>('/api/services', {}, token),

  createService: (
    token: string,
    body: {
      name: string;
      healthUrl: string;
      checkIntervalSeconds: number;
      failureThreshold: number;
    }
  ) =>
    request<ServiceView>(
      '/api/services',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  probeService: (token: string, serviceId: string) =>
    request<ServiceView>(
      `/api/services/${serviceId}/probe`,
      { method: 'POST' },
      token
    ),

  toggleService: (token: string, serviceId: string, enabled: boolean) =>
    request<ServiceView>(
      `/api/services/${serviceId}/toggle`,
      { method: 'PATCH', body: JSON.stringify({ enabled }) },
      token
    ),

  listServiceChecks: (token: string, serviceId: string) =>
    request<HealthCheckLogView[]>(`/api/services/${serviceId}/checks`, {}, token),

  listIncidents: (token: string, status?: IncidentStatus) =>
    request<IncidentView[]>(
      status ? `/api/incidents?status=${status}` : '/api/incidents',
      {},
      token
    ),

  createIncident: (
    token: string,
    body: {
      serviceId?: string | null;
      title: string;
      description?: string;
      severity: IncidentSeverity;
      fingerprint?: string;
    }
  ) =>
    request<IncidentView>(
      '/api/incidents',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  acknowledgeIncident: (token: string, incidentId: string) =>
    request<IncidentView>(
      `/api/incidents/${incidentId}/acknowledge`,
      { method: 'POST' },
      token
    ),

  assignIncident: (token: string, incidentId: string, assigneeId: string) =>
    request<IncidentView>(
      `/api/incidents/${incidentId}/assign`,
      { method: 'POST', body: JSON.stringify({ assigneeId }) },
      token
    ),

  resolveIncident: (token: string, incidentId: string) =>
    request<IncidentView>(
      `/api/incidents/${incidentId}/resolve`,
      { method: 'POST' },
      token
    ),

  listIncidentEvents: (token: string, incidentId: string) =>
    request<IncidentEventView[]>(`/api/incidents/${incidentId}/events`, {}, token),

  sendIncidentChat: (token: string, incidentId: string, message: string) =>
    request<IncidentEventView>(
      `/api/incidents/${incidentId}/chat`,
      { method: 'POST', body: JSON.stringify({ message }) },
      token
    ),

  sendWebhookAlert: (
    serviceKey: string,
    body: {
      title: string;
      description?: string;
      severity: IncidentSeverity;
      fingerprint?: string;
    }
  ) =>
    request<IncidentView>(`/api/webhooks/alerts/${serviceKey}`, {
      method: 'POST',
      body: JSON.stringify(body),
    }),

  analytics: (token: string) =>
    request<AnalyticsView>('/api/analytics', {}, token),

  listPolicies: (token: string) =>
    request<EscalationPolicyView[]>('/api/escalation-policies', {}, token),

  createPolicy: (
    token: string,
    body: {
      name: string;
      ackTimeoutMinutes: number;
      resolveSlaMinutes: number;
      escalateToUserId?: string | null;
      webhookUrl?: string | null;
    }
  ) =>
    request<EscalationPolicyView>(
      '/api/escalation-policies',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  togglePolicy: (token: string, policyId: string, enabled: boolean) =>
    request<EscalationPolicyView>(
      `/api/escalation-policies/${policyId}/toggle?enabled=${enabled}`,
      { method: 'PATCH' },
      token
    ),

  listOutbox: (token: string) =>
    request<OutboxEventView[]>('/api/outbox', {}, token),

  listDependencies: (token: string) =>
    request<ServiceDependencyView[]>('/api/services/dependencies', {}, token),

  addDependency: (
    token: string,
    body: { sourceServiceId: string; dependsOnServiceId: string }
  ) =>
    request<ServiceDependencyView>(
      '/api/services/dependencies',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  deleteDependency: (token: string, dependencyId: string) =>
    request<void>(
      `/api/services/dependencies/${dependencyId}`,
      { method: 'DELETE' },
      token
    ),

  blastRadius: (token: string, serviceId: string) =>
    request<BlastRadiusView>(`/api/services/${serviceId}/blast-radius`, {}, token),

  heartbeat: (token: string) =>
    request<void>('/api/presence/heartbeat', { method: 'POST' }, token),

  listOnline: (token: string) =>
    request<OnlineResponderView[]>('/api/presence', {}, token),
};
