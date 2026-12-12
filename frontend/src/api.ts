import type {
  AlertRecordView,
  AnalyticsView,
  AnomalyDetectionView,
  ApiKeyMetadata,
  ApplicationView,
  AuditPageView,
  AuthResponse,
  OrganizationView,
  ReliabilityAnalyticsView,
  TeamMemberView,
  BatchIngestionResult,
  BlastRadiusView,
  CreatedApiKeyView,
  DeadLetterEventView,
  EscalationPolicyView,
  EvaluateReleaseRiskRequest,
  GitHubActivityView,
  HealthCheckLogView,
  IncidentEventView,
  AllowlistedActionCatalogItem,
  DeploymentAssessmentView,
  DeploymentPolicyView,
  DeploymentSummaryView,
  ExperimentExecutionView,
  ExperimentFailureType,
  FailureScenarioView,
  FaultParametersSpec,
  GitHubAuthMode,
  GitHubConnectionView,
  GitHubOAuthAuthorizeView,
  GitHubWebhookDeliveryView,
  RemediationActionType,
  RemediationExecutionView,
  RemediationStatsSummaryView,
  IncidentIntelligenceReportView,
  RegressionSuiteSummaryView,
  ResourceLimitsSpec,
  ScenarioStatus,
  VerificationCriteriaSpec,
  IncidentSeverity,
  IncidentStatus,
  IncidentView,
  IntelligenceHistorySummaryView,
  MetricSampleView,
  NotificationChannelView,
  NotificationLogView,
  OnlineResponderView,
  OutboxEventView,
  ReleaseRiskResponseView,
  Role,
  RoomParticipantView,
  RoomStateView,
  RunbookView,
  ServiceDependencyView,
  ServiceLogView,
  ServiceView,
  SharedNotesView,
  SimilarityFeedbackView,
  TeamView,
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
    request<AuthResponse>('/api/v1/auth/register', {
      method: 'POST',
      body: JSON.stringify(body),
    }),

  login: (body: { email: string; password: string }) =>
    request<AuthResponse>('/api/v1/auth/login', {
      method: 'POST',
      body: JSON.stringify(body),
    }),

  refresh: (refreshToken: string) =>
    request<AuthResponse>('/api/v1/auth/refresh', {
      method: 'POST',
      body: JSON.stringify({ refreshToken }),
    }),

  logout: (refreshToken: string | null) =>
    request<void>('/api/v1/auth/logout', {
      method: 'POST',
      body: JSON.stringify({ refreshToken }),
    }),

  me: (token: string) => request<UserView>('/api/v1/auth/me', {}, token),

  members: (token: string) => request<UserView[]>('/api/auth/members', {}, token),

  createMember: (
    token: string,
    body: { fullName: string; email: string; password: string; role: Role }
  ) =>
    request<UserView>(
      '/api/v1/organizations/current/members',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  updateMemberRole: (token: string, userId: string, role: Role) =>
    request<{ id: string; role: Role }>(
      `/api/v1/organizations/current/members/${userId}/role`,
      { method: 'PATCH', body: JSON.stringify({ role }) },
      token
    ),

  removeMember: (token: string, userId: string) =>
    request<void>(
      `/api/v1/organizations/current/members/${userId}`,
      { method: 'DELETE' },
      token
    ),

  listTeams: (token: string) => request<TeamView[]>('/api/v1/teams', {}, token),

  createTeam: (token: string, body: { name: string; description?: string }) =>
    request<TeamView>(
      '/api/v1/teams',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  getOrganization: (token: string) =>
    request<OrganizationView>('/api/v1/organizations/current', {}, token),

  updateOrganization: (token: string, name: string) =>
    request<OrganizationView>(
      '/api/v1/organizations/current',
      { method: 'PATCH', body: JSON.stringify({ name }) },
      token
    ),

  listTeamMembers: (token: string, teamId: string) =>
    request<TeamMemberView[]>(`/api/v1/teams/${teamId}/members`, {}, token),

  addTeamMember: (token: string, teamId: string, body: { userId: string; role?: string }) =>
    request<TeamMemberView>(
      `/api/v1/teams/${teamId}/members`,
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  removeTeamMember: (token: string, teamId: string, userId: string) =>
    request<void>(`/api/v1/teams/${teamId}/members/${userId}`, { method: 'DELETE' }, token),

  listAuditLogs: (token: string, filters?: { action?: string; page?: number; size?: number }) => {
    const qs = new URLSearchParams({
      page: String(filters?.page ?? 0),
      size: String(filters?.size ?? 25),
    });
    if (filters?.action && filters.action.trim()) {
      qs.set('action', filters.action.trim());
    }
    return request<AuditPageView>(`/api/v1/audit-logs?${qs.toString()}`, {}, token);
  },

  reliabilityAnalytics: (
    token: string,
    filters?: {
      organizationId?: string;
      from?: string;
      to?: string;
      applicationId?: string;
      serviceId?: string;
      severity?: IncidentSeverity;
    }
  ) => {
    const qs = new URLSearchParams();
    if (filters?.organizationId) qs.set('organizationId', filters.organizationId);
    if (filters?.from) qs.set('from', filters.from);
    if (filters?.to) qs.set('to', filters.to);
    if (filters?.applicationId) qs.set('applicationId', filters.applicationId);
    if (filters?.serviceId) qs.set('serviceId', filters.serviceId);
    if (filters?.severity) qs.set('severity', filters.severity);
    const query = qs.toString();
    return request<ReliabilityAnalyticsView>(
      `/api/v1/analytics/reliability${query ? `?${query}` : ''}`,
      {},
      token
    );
  },

  listApplications: (token: string) =>
    request<ApplicationView[]>('/api/v1/applications', {}, token),

  createApplication: (
    token: string,
    body: {
      name: string;
      environment?: string;
      repoUrl?: string;
      ownerTeamId?: string | null;
    }
  ) =>
    request<ApplicationView>(
      '/api/v1/applications',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  listApiKeys: (token: string, appId: string) =>
    request<ApiKeyMetadata[]>(`/api/v1/applications/${appId}/api-keys`, {}, token),

  createApiKey: (token: string, appId: string, name: string) =>
    request<CreatedApiKeyView>(
      `/api/v1/applications/${appId}/api-keys`,
      { method: 'POST', body: JSON.stringify({ name }) },
      token
    ),

  rotateApiKey: (token: string, appId: string, keyId: string) =>
    request<CreatedApiKeyView>(
      `/api/v1/applications/${appId}/api-keys/${keyId}/rotate`,
      { method: 'POST' },
      token
    ),

  revokeApiKey: (token: string, appId: string, keyId: string) =>
    request<void>(
      `/api/v1/applications/${appId}/api-keys/${keyId}`,
      { method: 'DELETE' },
      token
    ),

  listServices: (token: string, applicationId?: string) =>
    request<ServiceView[]>(
      applicationId ? `/api/services?applicationId=${encodeURIComponent(applicationId)}` : '/api/services',
      {},
      token
    ),

  getService: (token: string, serviceId: string) =>
    request<ServiceView>(`/api/services/${serviceId}`, {}, token),

  createService: (
    token: string,
    body: {
      name: string;
      healthUrl: string;
      checkIntervalSeconds: number;
      failureThreshold: number;
      githubRepo?: string | null;
      githubWebhookSecret?: string | null;
      applicationId?: string | null;
      tier?: string | null;
      runtime?: string | null;
      versionTag?: string | null;
      prometheusScrapeUrl?: string | null;
      metadata?: Record<string, string>;
    }
  ) =>
    request<ServiceView>(
      '/api/services',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  updateService: (
    token: string,
    serviceId: string,
    body: {
      name?: string;
      healthUrl?: string;
      checkIntervalSeconds?: number;
      failureThreshold?: number;
      applicationId?: string | null;
      githubRepo?: string | null;
      tier?: string;
      runtime?: string;
      versionTag?: string;
      prometheusScrapeUrl?: string;
      metadata?: Record<string, string>;
    }
  ) =>
    request<ServiceView>(
      `/api/services/${serviceId}`,
      { method: 'PATCH', body: JSON.stringify(body) },
      token
    ),

  scrapeServicePrometheus: (token: string, serviceId: string) =>
    request<BatchIngestionResult>(
      `/api/services/${serviceId}/scrape-prometheus`,
      { method: 'POST' },
      token
    ),

  listMetricNames: (token: string, serviceId: string) =>
    request<string[]>(`/api/v1/telemetry/metrics/names?serviceId=${encodeURIComponent(serviceId)}`, {}, token),

  listMetrics: (
    token: string,
    params: { serviceId: string; metricName?: string; from?: string; to?: string; limit?: number }
  ) => {
    const qs = new URLSearchParams({ serviceId: params.serviceId });
    if (params.metricName) qs.set('metricName', params.metricName);
    if (params.from) qs.set('from', params.from);
    if (params.to) qs.set('to', params.to);
    if (params.limit) qs.set('limit', String(params.limit));
    return request<MetricSampleView[]>(`/api/v1/telemetry/metrics?${qs.toString()}`, {}, token);
  },

  listTelemetryLogs: (
    token: string,
    params: { serviceId: string; level?: string; from?: string; to?: string; limit?: number }
  ) => {
    const qs = new URLSearchParams({ serviceId: params.serviceId });
    if (params.level) qs.set('level', params.level);
    if (params.from) qs.set('from', params.from);
    if (params.to) qs.set('to', params.to);
    if (params.limit) qs.set('limit', String(params.limit));
    return request<ServiceLogView[]>(`/api/v1/telemetry/logs?${qs.toString()}`, {}, token);
  },

  listTelemetryAlerts: (token: string, serviceId?: string, limit = 50) => {
    const qs = new URLSearchParams({ limit: String(limit) });
    if (serviceId) qs.set('serviceId', serviceId);
    return request<AlertRecordView[]>(`/api/v1/telemetry/alerts?${qs.toString()}`, {}, token);
  },

  listAnomalies: (token: string, serviceId: string, limit = 50) =>
    request<AnomalyDetectionView[]>(
      `/api/v1/telemetry/anomalies?serviceId=${encodeURIComponent(serviceId)}&limit=${limit}`,
      {},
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

  listAlerts: (
    token: string,
    params?: { serviceId?: string; status?: 'FIRING' | 'RESOLVED'; severity?: IncidentSeverity; limit?: number }
  ) => {
    const qs = new URLSearchParams({ limit: String(params?.limit ?? 80) });
    if (params?.serviceId) qs.set('serviceId', params.serviceId);
    if (params?.status) qs.set('status', params.status);
    if (params?.severity) qs.set('severity', params.severity);
    return request<AlertRecordView[]>(`/api/v1/alerts?${qs.toString()}`, {}, token);
  },

  getAlert: (token: string, alertId: string) =>
    request<AlertRecordView>(`/api/v1/alerts/${alertId}`, {}, token),

  listIncidents: (
    token: string,
    params?: { status?: IncidentStatus; severity?: IncidentSeverity; serviceId?: string; search?: string }
  ) => {
    const qs = new URLSearchParams();
    if (params?.status) qs.set('status', params.status);
    if (params?.severity) qs.set('severity', params.severity);
    if (params?.serviceId) qs.set('serviceId', params.serviceId);
    if (params?.search) qs.set('search', params.search);
    const suffix = qs.toString();
    return request<IncidentView[]>(suffix ? `/api/incidents?${suffix}` : '/api/incidents', {}, token);
  },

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

  investigateIncident: (token: string, incidentId: string, note?: string) =>
    request<IncidentView>(
      `/api/incidents/${incidentId}/investigate`,
      { method: 'POST', body: JSON.stringify(note ? { note } : {}) },
      token
    ),

  assignIncident: (token: string, incidentId: string, assigneeId: string) =>
    request<IncidentView>(
      `/api/incidents/${incidentId}/assign`,
      { method: 'POST', body: JSON.stringify({ assigneeId }) },
      token
    ),

  resolveIncident: (token: string, incidentId: string, resolutionNote?: string) =>
    request<IncidentView>(
      `/api/incidents/${incidentId}/resolve`,
      { method: 'POST', body: JSON.stringify(resolutionNote ? { resolutionNote } : {}) },
      token
    ),

  reopenIncident: (token: string, incidentId: string, reason?: string) =>
    request<IncidentView>(
      `/api/incidents/${incidentId}/reopen`,
      { method: 'POST', body: JSON.stringify(reason ? { reason } : {}) },
      token
    ),

  addInvestigationNote: (
    token: string,
    incidentId: string,
    note: string,
    clientMessageId?: string
  ) =>
    request<IncidentEventView>(
      `/api/incidents/${incidentId}/notes`,
      { method: 'POST', body: JSON.stringify({ note, clientMessageId }) },
      token
    ),

  listIncidentAlerts: (token: string, incidentId: string) =>
    request<AlertRecordView[]>(`/api/incidents/${incidentId}/alerts`, {}, token),

  listIncidentNotifications: (token: string, incidentId: string) =>
    request<NotificationLogView[]>(`/api/incidents/${incidentId}/notifications`, {}, token),

  listIncidentEvents: (token: string, incidentId: string, after?: string) => {
    const suffix = after ? `?after=${encodeURIComponent(after)}` : '';
    return request<IncidentEventView[]>(`/api/incidents/${incidentId}/events${suffix}`, {}, token);
  },

  sendIncidentChat: (
    token: string,
    incidentId: string,
    message: string,
    clientMessageId?: string
  ) =>
    request<IncidentEventView>(
      `/api/incidents/${incidentId}/chat`,
      { method: 'POST', body: JSON.stringify({ message, clientMessageId }) },
      token
    ),

  getIncidentRoom: (token: string, incidentId: string, after?: string) => {
    const suffix = after ? `?after=${encodeURIComponent(after)}` : '';
    return request<RoomStateView>(`/api/v1/incidents/${incidentId}/room${suffix}`, {}, token);
  },

  joinIncidentRoom: (token: string, incidentId: string, sessionId?: string) =>
    request<RoomParticipantView[]>(
      `/api/v1/incidents/${incidentId}/room/join`,
      { method: 'POST', body: JSON.stringify({ sessionId }) },
      token
    ),

  leaveIncidentRoom: (token: string, incidentId: string, sessionId?: string) =>
    request<RoomParticipantView[]>(
      `/api/v1/incidents/${incidentId}/room/leave`,
      { method: 'POST', body: JSON.stringify({ sessionId }) },
      token
    ),

  updateSharedNotes: (
    token: string,
    incidentId: string,
    body: { content: string; expectedVersion?: number | null; clientMessageId?: string }
  ) =>
    request<SharedNotesView>(
      `/api/v1/incidents/${incidentId}/room/shared-notes`,
      { method: 'PUT', body: JSON.stringify(body) },
      token
    ),

  sendWebhookAlert: (
    serviceKey: string,
    body: {
      title: string;
      description?: string;
      severity: IncidentSeverity;
      fingerprint?: string;
    },
    token?: string
  ) =>
    request<IncidentView>(
      `/api/webhooks/alerts/${serviceKey}`,
      {
        method: 'POST',
        body: JSON.stringify(body),
      },
      token
    ),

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

  listDeadLetters: (token: string) =>
    request<DeadLetterEventView[]>('/api/outbox/dead-letters', {}, token),

  replayDeadLetter: (token: string, dlqId: string) =>
    request<DeadLetterEventView>(`/api/outbox/dead-letters/${dlqId}/replay`, { method: 'POST' }, token),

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

  listGithubActivities: (token: string) =>
    request<GitHubActivityView[]>('/api/github/activities', {}, token),

  simulateGithubPush: (serviceKey: string, repoName: string, actor: string, token?: string) =>
    request<GitHubActivityView[]>(
      `/api/webhooks/github/${serviceKey}`,
      {
        method: 'POST',
        headers: { 'X-GitHub-Event': 'push' },
        body: JSON.stringify({
          ref: 'refs/heads/main',
          repository: { full_name: repoName },
          pusher: { name: actor },
          commits: [
            {
              id: Math.random().toString(16).slice(2, 10) + 'deadbeef',
              message: 'deploy: update connection pool and retry config',
              url: `https://github.com/${repoName}`,
              author: { name: actor },
            },
          ],
        }),
      },
      token
    ),

  listRunbooks: (token: string) =>
    request<RunbookView[]>('/api/runbooks', {}, token),

  createRunbook: (
    token: string,
    body: {
      serviceId?: string | null;
      title: string;
      markdownSteps: string;
      actionLabel?: string | null;
      actionWebhookUrl?: string | null;
    }
  ) =>
    request<RunbookView>(
      '/api/runbooks',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  deleteRunbook: (token: string, runbookId: string) =>
    request<void>(`/api/runbooks/${runbookId}`, { method: 'DELETE' }, token),

  executeRunbook: (token: string, runbookId: string, incidentId: string) =>
    request<NotificationLogView>(
      `/api/runbooks/${runbookId}/execute`,
      { method: 'POST', body: JSON.stringify({ incidentId }) },
      token
    ),

  listNotificationChannels: (token: string) =>
    request<NotificationChannelView[]>('/api/notification-channels', {}, token),

  createNotificationChannel: (
    token: string,
    body: {
      name: string;
      channelType: 'WEBHOOK' | 'SLACK' | 'EMAIL';
      target: string;
      minSeverity: IncidentSeverity;
    }
  ) =>
    request<NotificationChannelView>(
      '/api/notification-channels',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  toggleNotificationChannel: (token: string, channelId: string, enabled: boolean) =>
    request<NotificationChannelView>(
      `/api/notification-channels/${channelId}/toggle?enabled=${enabled}`,
      { method: 'PATCH' },
      token
    ),

  listNotifications: (token: string) =>
    request<NotificationLogView[]>('/api/notifications', {}, token),

  getIncidentIntelligence: (token: string, incidentId: string) =>
    request<IncidentIntelligenceReportView>(
      `/api/v1/incidents/${incidentId}/intelligence`,
      {},
      token
    ),

  refreshIncidentIntelligence: (token: string, incidentId: string) =>
    request<IncidentIntelligenceReportView>(
      `/api/v1/incidents/${incidentId}/intelligence/refresh`,
      { method: 'POST' },
      token
    ),

  submitSimilarityFeedback: (
    token: string,
    incidentId: string,
    body: { similarIncidentId: string; helpful: boolean; note?: string | null }
  ) =>
    request<SimilarityFeedbackView>(
      `/api/v1/incidents/${incidentId}/intelligence/feedback`,
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  getIntelligenceModels: (token: string) =>
    request<Record<string, unknown>>('/api/v1/intelligence/models', {}, token),

  listIntelligenceHistory: (token: string) =>
    request<IntelligenceHistorySummaryView[]>('/api/v1/intelligence/history', {}, token),

  evaluateReleaseRisk: (token: string, body: EvaluateReleaseRiskRequest) =>
    request<ReleaseRiskResponseView>(
      '/api/v1/intelligence/release-risk',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  getRegressionSummary: (token: string) =>
    request<RegressionSuiteSummaryView>('/api/v1/regression/summary', {}, token),

  listRegressionScenarios: (
    token: string,
    filters?: { verifiedOnly?: boolean; serviceId?: string; failureType?: ExperimentFailureType; status?: ScenarioStatus }
  ) => {
    const qs = new URLSearchParams();
    if (filters?.verifiedOnly) qs.set('verifiedOnly', 'true');
    if (filters?.serviceId) qs.set('serviceId', filters.serviceId);
    if (filters?.failureType) qs.set('failureType', filters.failureType);
    if (filters?.status) qs.set('status', filters.status);
    const suffix = qs.toString() ? `?${qs.toString()}` : '';
    return request<FailureScenarioView[]>(`/api/v1/regression/scenarios${suffix}`, {}, token);
  },

  getRegressionScenario: (token: string, scenarioId: string) =>
    request<FailureScenarioView>(`/api/v1/regression/scenarios/${scenarioId}`, {}, token),

  generateScenarioFromIncident: (
    token: string,
    incidentId: string,
    body?: { targetEnvironment?: string; failureTypeOverride?: ExperimentFailureType | null; customTitle?: string }
  ) =>
    request<FailureScenarioView>(
      `/api/v1/regression/incidents/${incidentId}/generate`,
      { method: 'POST', body: JSON.stringify(body ?? {}) },
      token
    ),

  createRegressionScenario: (
    token: string,
    body: {
      targetServiceId: string;
      sourceIncidentId?: string | null;
      title: string;
      description?: string;
      failureType: ExperimentFailureType;
      targetEnvironment: string;
      faultParameters?: FaultParametersSpec;
      expectedSystemBehaviour: string;
      expectedRecoveryBehaviour: string;
      resourceLimits?: ResourceLimitsSpec;
      timeoutSeconds: number;
      cleanupProcedure?: string;
      verificationCriteria?: VerificationCriteriaSpec;
    }
  ) =>
    request<FailureScenarioView>(
      '/api/v1/regression/scenarios',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  updateRegressionScenario: (
    token: string,
    scenarioId: string,
    body: {
      title: string;
      description?: string;
      failureType: ExperimentFailureType;
      targetEnvironment: string;
      faultParameters: FaultParametersSpec;
      expectedSystemBehaviour: string;
      expectedRecoveryBehaviour: string;
      resourceLimits?: ResourceLimitsSpec;
      timeoutSeconds: number;
      cleanupProcedure?: string;
      verificationCriteria?: VerificationCriteriaSpec;
      changeSummary?: string;
    }
  ) =>
    request<FailureScenarioView>(
      `/api/v1/regression/scenarios/${scenarioId}`,
      { method: 'PUT', body: JSON.stringify(body) },
      token
    ),

  approveRegressionScenario: (token: string, scenarioId: string, comment?: string) =>
    request<FailureScenarioView>(
      `/api/v1/regression/scenarios/${scenarioId}/approve`,
      { method: 'POST', body: JSON.stringify({ comment: comment || null }) },
      token
    ),

  archiveRegressionScenario: (token: string, scenarioId: string) =>
    request<FailureScenarioView>(
      `/api/v1/regression/scenarios/${scenarioId}/archive`,
      { method: 'POST' },
      token
    ),

  cloneRegressionScenario: (
    token: string,
    scenarioId: string,
    body?: { targetServiceId?: string; targetEnvironment?: string; title?: string }
  ) =>
    request<FailureScenarioView>(
      `/api/v1/regression/scenarios/${scenarioId}/clone`,
      { method: 'POST', body: JSON.stringify(body ?? {}) },
      token
    ),

  executeRegressionScenario: (
    token: string,
    scenarioId: string,
    body?: { versionNumber?: number; executionTargetBaseUrl?: string | null }
  ) =>
    request<ExperimentExecutionView>(
      `/api/v1/regression/scenarios/${scenarioId}/execute`,
      { method: 'POST', body: JSON.stringify(body ?? {}) },
      token
    ),

  listRegressionExecutions: (token: string, scenarioId?: string, limit = 25) => {
    const qs = new URLSearchParams({ limit: String(limit) });
    if (scenarioId) qs.set('scenarioId', scenarioId);
    return request<ExperimentExecutionView[]>(`/api/v1/regression/executions?${qs.toString()}`, {}, token);
  },

  getRegressionExecution: (token: string, executionId: string) =>
    request<ExperimentExecutionView>(`/api/v1/regression/executions/${executionId}`, {}, token),

  cancelRegressionExecution: (token: string, executionId: string) =>
    request<ExperimentExecutionView>(
      `/api/v1/regression/executions/${executionId}/cancel`,
      { method: 'POST' },
      token
    ),

  getGitHubOAuthConfig: (token: string) =>
    request<GitHubOAuthAuthorizeView>('/api/v1/github/oauth/config', {}, token),

  exchangeGitHubOAuthCode: (
    token: string,
    body: {
      serviceId?: string | null;
      repoFullName: string;
      code: string;
      redirectUri?: string;
      webhookSecret?: string;
      defaultBranch?: string;
    }
  ) =>
    request<GitHubConnectionView>(
      '/api/v1/github/oauth/exchange',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  listGitHubConnections: (token: string) =>
    request<GitHubConnectionView[]>('/api/v1/github/connections', {}, token),

  upsertGitHubConnection: (
    token: string,
    body: {
      serviceId?: string | null;
      repoFullName: string;
      authMode: GitHubAuthMode;
      oauthClientId?: string;
      installationId?: string;
      accessToken?: string;
      webhookSecret?: string;
      grantedScopes?: string;
      defaultBranch?: string;
    }
  ) =>
    request<GitHubConnectionView>(
      '/api/v1/github/connections',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  verifyGitHubConnection: (token: string, connectionId: string) =>
    request<GitHubConnectionView>(
      `/api/v1/github/connections/${connectionId}/verify`,
      { method: 'POST' },
      token
    ),

  listGitHubDeliveries: (token: string, limit = 25) =>
    request<GitHubWebhookDeliveryView[]>(`/api/v1/github/deliveries?limit=${limit}`, {}, token),

  getDeploymentSummary: (token: string) =>
    request<DeploymentSummaryView>('/api/v1/deployments/summary', {}, token),

  listDeploymentPolicies: (token: string) =>
    request<DeploymentPolicyView[]>('/api/v1/deployments/policies', {}, token),

  upsertDeploymentPolicy: (
    token: string,
    body: {
      name: string;
      serviceId?: string | null;
      warnRiskThreshold: number;
      blockRiskThreshold: number;
      requireRegressionExecution: boolean;
      blockOnFailedExperiment: boolean;
      warnOnMissingHistory: boolean;
      warnOnIncompleteGithubPerms: boolean;
      autoExecuteVerifiedScenarios: boolean;
      maxExperimentsPerRelease: number;
      enabled: boolean;
    }
  ) =>
    request<DeploymentPolicyView>(
      '/api/v1/deployments/policies',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  evaluateDeployment: (
    token: string,
    body: {
      serviceId?: string | null;
      repoFullName?: string;
      prNumber?: number | null;
      commitSha?: string;
      releaseTag?: string;
      eventSource?: string;
      targetEnvironment?: string;
      changedFiles: string[];
      executionTargetBaseUrl?: string | null;
    }
  ) =>
    request<DeploymentAssessmentView>(
      '/api/v1/deployments/evaluate',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  listDeployments: (token: string, serviceId?: string, limit = 25) => {
    const qs = new URLSearchParams({ limit: String(limit) });
    if (serviceId) qs.set('serviceId', serviceId);
    return request<DeploymentAssessmentView[]>(`/api/v1/deployments?${qs.toString()}`, {}, token);
  },

  getDeployment: (token: string, assessmentId: string) =>
    request<DeploymentAssessmentView>(`/api/v1/deployments/${assessmentId}`, {}, token),

  listRemediationActions: (token: string) =>
    request<AllowlistedActionCatalogItem[]>('/api/v1/remediation/actions', {}, token),

  getRemediationStats: (token: string) =>
    request<RemediationStatsSummaryView>('/api/v1/remediation/stats', {}, token),

  configureRunbookRemediation: (
    token: string,
    runbookId: string,
    body: {
      actionType: RemediationActionType;
      defaultParameters?: Record<string, unknown>;
      requiresApproval: boolean;
      timeoutSeconds: number;
      maxRetries: number;
      rollbackActionType?: string | null;
      allowProduction: boolean;
    }
  ) =>
    request<Record<string, unknown>>(
      `/api/v1/remediation/runbooks/${runbookId}/config`,
      { method: 'PUT', body: JSON.stringify(body) },
      token
    ),

  requestRemediation: (
    token: string,
    body: {
      runbookId?: string | null;
      incidentId?: string | null;
      serviceId: string;
      actionType: RemediationActionType;
      targetComponent?: string;
      targetBaseUrl?: string | null;
      inputParameters?: Record<string, unknown>;
      requiresApprovalOverride?: boolean;
      timeoutSeconds?: number;
      maxRetries?: number;
      executeImmediatelyIfApproved?: boolean;
    }
  ) =>
    request<RemediationExecutionView>(
      '/api/v1/remediation/executions',
      { method: 'POST', body: JSON.stringify(body) },
      token
    ),

  approveRemediation: (
    token: string,
    executionId: string,
    body?: { comment?: string | null; executeAfterApproval?: boolean }
  ) =>
    request<RemediationExecutionView>(
      `/api/v1/remediation/executions/${executionId}/approve`,
      { method: 'POST', body: JSON.stringify(body ?? { executeAfterApproval: true }) },
      token
    ),

  rejectRemediation: (token: string, executionId: string, comment?: string | null) =>
    request<RemediationExecutionView>(
      `/api/v1/remediation/executions/${executionId}/reject`,
      { method: 'POST', body: JSON.stringify({ comment: comment ?? null, executeAfterApproval: false }) },
      token
    ),

  executeRemediation: (token: string, executionId: string) =>
    request<RemediationExecutionView>(
      `/api/v1/remediation/executions/${executionId}/execute`,
      { method: 'POST' },
      token
    ),

  cancelRemediation: (token: string, executionId: string) =>
    request<RemediationExecutionView>(
      `/api/v1/remediation/executions/${executionId}/cancel`,
      { method: 'POST' },
      token
    ),

  rollbackRemediation: (token: string, executionId: string) =>
    request<RemediationExecutionView>(
      `/api/v1/remediation/executions/${executionId}/rollback`,
      { method: 'POST' },
      token
    ),

  listRemediations: (token: string, filters?: { incidentId?: string; serviceId?: string; limit?: number }) => {
    const qs = new URLSearchParams({ limit: String(filters?.limit ?? 25) });
    if (filters?.incidentId) qs.set('incidentId', filters.incidentId);
    if (filters?.serviceId) qs.set('serviceId', filters.serviceId);
    return request<RemediationExecutionView[]>(`/api/v1/remediation/executions?${qs.toString()}`, {}, token);
  },

  getRemediation: (token: string, executionId: string) =>
    request<RemediationExecutionView>(`/api/v1/remediation/executions/${executionId}`, {}, token),
};
