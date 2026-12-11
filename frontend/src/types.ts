export type Role = 'ORGANIZATION_OWNER' | 'ADMIN' | 'ENGINEER' | 'VIEWER';
export type WorkspaceTab =
  | 'overview'
  | 'applications'
  | 'services'
  | 'topology'
  | 'telemetry'
  | 'alerts'
  | 'incidents'
  | 'intelligence'
  | 'runbooks'
  | 'analytics'
  | 'team';
export type ServiceHealthStatus = 'UNKNOWN' | 'HEALTHY' | 'DEGRADED' | 'DOWN';
export type IncidentStatus = 'OPEN' | 'ACKNOWLEDGED' | 'INVESTIGATING' | 'RESOLVED';
export type IncidentSeverity = 'CRITICAL' | 'HIGH' | 'MEDIUM' | 'LOW';
export type IncidentSource =
  | 'HEALTH_CHECK'
  | 'WEBHOOK'
  | 'ALERTMANAGER'
  | 'TELEMETRY_ALERT'
  | 'ANOMALY_DETECTION'
  | 'MANUAL';
export type IncidentEventType =
  | 'CREATED'
  | 'ACKNOWLEDGED'
  | 'INVESTIGATION_STARTED'
  | 'ASSIGNED'
  | 'RESOLVED'
  | 'REOPENED'
  | 'ALERT_CORRELATED'
  | 'SEVERITY_ESCALATED'
  | 'NOTE_ADDED'
  | 'ESCALATED'
  | 'SLA_BREACHED'
  | 'STATUS_CHANGED'
  | 'CHAT_MESSAGE'
  | 'PARTICIPANT_JOINED'
  | 'PARTICIPANT_LEFT'
  | 'SHARED_NOTES_UPDATED';

export interface UserView {
  id: string;
  tenantId: string;
  tenantName: string;
  tenantSlug: string;
  email: string;
  fullName: string;
  role: Role;
}

export interface AuthResponse {
  token: string;
  refreshToken: string;
  expiresAt: string;
  user: UserView;
}

export interface TeamView {
  id: string;
  name: string;
  description: string | null;
  memberCount: number;
  createdAt: string;
}

export interface ApplicationView {
  id: string;
  name: string;
  slug: string;
  environment: string;
  repoUrl: string | null;
  ownerTeamId: string | null;
  ownerTeamName: string | null;
  createdAt: string;
}

export interface ApiKeyMetadata {
  id: string;
  applicationId: string;
  name: string;
  keyPrefix: string;
  active: boolean;
  lastUsedAt: string | null;
  revokedAt: string | null;
  createdAt: string;
}

export interface CreatedApiKeyView {
  metadata: ApiKeyMetadata;
  rawKey: string;
}

export interface ServiceView {
  id: string;
  tenantId: string;
  name: string;
  serviceKey: string;
  healthUrl: string;
  checkIntervalSeconds: number;
  failureThreshold: number;
  consecutiveFailures: number;
  currentStatus: ServiceHealthStatus;
  lastCheckedAt: string | null;
  lastError: string | null;
  enabled: boolean;
  githubRepo: string | null;
  applicationId: string | null;
  tier: string;
  runtime: string | null;
  versionTag: string | null;
  prometheusScrapeUrl: string | null;
  metadataJson: string | null;
  createdAt: string;
}

export interface MetricSampleView {
  id: string;
  tenantId: string;
  applicationId: string;
  serviceId: string;
  metricName: string;
  value: number;
  unit: string;
  labelsJson: string;
  recordedAt: string;
  ingestedAt: string;
}

export interface ServiceLogView {
  id: string;
  tenantId: string;
  applicationId: string;
  serviceId: string;
  level: 'TRACE' | 'DEBUG' | 'INFO' | 'WARN' | 'ERROR' | 'FATAL';
  message: string;
  traceId: string | null;
  spanId: string | null;
  attributesJson: string;
  loggedAt: string;
  ingestedAt: string;
}

export interface AlertRecordView {
  id: string;
  tenantId: string;
  applicationId: string | null;
  serviceId: string | null;
  incidentId: string | null;
  idempotencyKey: string;
  fingerprint: string;
  source: string;
  status: 'FIRING' | 'RESOLVED';
  severity: IncidentSeverity;
  alertName: string;
  summary: string | null;
  description: string | null;
  labelsJson: string;
  annotationsJson: string;
  generatorUrl: string | null;
  startsAt: string;
  endsAt: string | null;
  receivedAt: string;
  duplicate: boolean;
  groupKey: string | null;
}

export interface DeadLetterEventView {
  id: string;
  outboxEventId: string | null;
  topic: string;
  aggregateId: string | null;
  eventType: string;
  failureReason: string | null;
  retryCount: number;
  replayedAt: string | null;
  createdAt: string;
}

export interface AnomalyDetectionView {
  id: string;
  tenantId: string;
  applicationId: string;
  serviceId: string;
  metricName: string;
  anomalyScore: number;
  isAnomaly: boolean;
  confidence: number;
  detectorType: string;
  modelVersion: string;
  contributingFeaturesJson: string;
  fallbackUsed: boolean;
  detectedAt: string;
}

export interface BatchIngestionResult {
  receivedCount: number;
  acceptedCount: number;
  rejectedCount: number;
  acceptedIds: string[];
  errors: Array<{ index: number; message: string }>;
  correlationId: string;
}

export interface HealthCheckLogView {
  id: string;
  serviceId: string;
  healthy: boolean;
  statusCode: number | null;
  latencyMs: number;
  message: string;
  checkedAt: string;
}

export interface IncidentView {
  id: string;
  tenantId: string;
  serviceId: string | null;
  serviceName: string | null;
  title: string;
  description: string | null;
  severity: IncidentSeverity;
  status: IncidentStatus;
  source: IncidentSource;
  fingerprint: string | null;
  groupKey: string | null;
  assignedToId: string | null;
  assignedToName: string | null;
  createdById: string | null;
  alertCount: number;
  reopenedCount: number;
  acknowledgedAt: string | null;
  investigatingAt: string | null;
  resolvedAt: string | null;
  lastReopenedAt: string | null;
  ackDueAt: string | null;
  resolveDueAt: string | null;
  escalated: boolean;
  slaBreached: boolean;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface IncidentEventView {
  id: string;
  incidentId: string;
  actorId: string | null;
  actorName: string;
  eventType: IncidentEventType;
  message: string;
  createdAt: string;
}

export interface RealtimeIncidentMessage {
  action: string;
  incident: IncidentView;
  latestEvent: IncidentEventView | null;
}

export interface AnalyticsView {
  totalIncidents: number;
  openIncidents: number;
  acknowledgedIncidents: number;
  resolvedIncidents: number;
  slaBreachedIncidents: number;
  slaCompliancePercent: number;
  meanTimeToAckSeconds: number;
  meanTimeToResolveSeconds: number;
  totalAlertsIngested: number;
  deduplicatedAlertsSaved: number;
  healthCheckUptimePercent: number;
  outboxPendingCount: number;
  outboxPublishedCount: number;
  outboxFailedCount: number;
}

export interface EscalationPolicyView {
  id: string;
  name: string;
  ackTimeoutMinutes: number;
  resolveSlaMinutes: number;
  escalateToUserId: string | null;
  escalateToName: string | null;
  webhookUrl: string | null;
  enabled: boolean;
  githubRepo: string | null;
  createdAt: string;
}

export interface OutboxEventView {
  id: string;
  aggregateType: string;
  aggregateId: string;
  eventType: string;
  topic: string;
  status: 'PENDING' | 'PUBLISHED' | 'FAILED';
  retryCount: number;
  nextRetryAt: string;
  publishedAt: string | null;
  lastError: string | null;
  createdAt: string;
}

export interface ServiceDependencyView {
  id: string;
  sourceServiceId: string;
  sourceServiceName: string;
  dependsOnServiceId: string;
  dependsOnServiceName: string;
  createdAt: string;
}

export interface BlastRadiusView {
  rootServiceId: string;
  rootServiceName: string;
  impactedServices: Array<{
    serviceId: string;
    serviceName: string;
    status: string;
  }>;
}

export interface OnlineResponderView {
  userId: string;
  fullName: string;
  role: string;
  lastSeenAt: string;
}

export interface GitHubActivityView {
  id: string;
  serviceId: string;
  eventType: string;
  repoName: string;
  actor: string;
  title: string;
  refOrSha: string | null;
  url: string | null;
  occurredAt: string;
}

export interface RunbookView {
  id: string;
  serviceId: string | null;
  serviceName: string | null;
  title: string;
  markdownSteps: string;
  actionLabel: string | null;
  actionWebhookUrl: string | null;
  createdAt: string;
}

export interface NotificationChannelView {
  id: string;
  name: string;
  channelType: 'WEBHOOK' | 'SLACK' | 'EMAIL';
  target: string;
  minSeverity: IncidentSeverity;
  enabled: boolean;
  createdAt: string;
}

export interface NotificationLogView {
  id: string;
  incidentId: string;
  channel: string;
  target: string;
  status: string;
  detail: string | null;
  createdAt: string;
}

export interface FingerprintResponse {
  fingerprintHash: string;
  normalizedSignature: string;
  topTokens: string[];
  featureSummary: Record<string, string>;
  modelVersion: string;
}

export interface AnnotatedSimilarIncidentView {
  incidentId: string;
  serviceName: string;
  title: string;
  similarityScore: number;
  sharedTokens: string[];
  resolutionNote?: string | null;
  evidence?: string[];
  clusterId?: string | null;
  rationale: string;
  feedbackHelpful: boolean | null;
  feedbackNote: string | null;
}

export interface RootCauseCandidateView {
  serviceId: string | null;
  serviceName: string;
  hypothesis: string;
  score: number;
  rankingReason?: string;
  evidence: string[];
  caveat: string;
}

export interface RecurrenceRiskView {
  recurrenceProbability: number | null;
  confidenceInterval: number[] | null;
  riskBand: 'HIGH' | 'MEDIUM' | 'LOW' | 'INSUFFICIENT_DATA' | string;
  scoringMode?: string;
  ruleBasedScore?: number | null;
  ruleBasedBand?: string | null;
  insufficientData: boolean;
  fallbackUsed: boolean;
  contributingFactors: string[];
  disclaimer: string;
  modelVersion: string;
}

export interface RankedRemediationActionView {
  runbookId: string;
  title: string;
  actionLabel: string | null;
  score: number;
  historicalSampleCount: number;
  historicalSuccessRate: number | null;
  insufficientHistory?: boolean;
  rationale: string;
}

export interface IncidentIntelligenceReportView {
  snapshotId: string;
  incidentId: string;
  serviceId: string | null;
  serviceName: string;
  fingerprint: FingerprintResponse;
  similarIncidents: AnnotatedSimilarIncidentView[];
  similarClusterCount?: number;
  similarInsufficientData: boolean;
  similarUncertainty: number;
  rootCauseCandidates: RootCauseCandidateView[];
  rootCauseInsufficientData: boolean;
  rootCauseUncertainty: number;
  recurrenceRisk: RecurrenceRiskView;
  rankedRemediations: RankedRemediationActionView[];
  modelVersion: string;
  fallbackUsed: boolean;
  insufficientData: boolean;
  computedAt: string;
}

export interface IntelligenceHistorySummaryView {
  snapshotId: string;
  incidentId: string;
  fingerprintHash: string;
  modelVersion: string;
  fallbackUsed: boolean;
  insufficientData: boolean;
  recurrenceRiskScore: number | null;
  recurrenceRiskBand: string;
  computedAt: string;
}

export interface SimilarityFeedbackView {
  id: string;
  incidentId: string;
  similarIncidentId: string;
  helpful: boolean;
  note: string | null;
  submittedById: string | null;
  createdAt: string;
}

export interface RoomParticipantView {
  tenantId: string;
  incidentId: string;
  userId: string;
  fullName: string;
  role: string;
  sessionId: string;
  joinedAt: string;
  lastSeenAt: string;
}

export interface SharedNotesView {
  incidentId: string;
  content: string;
  updatedById: string | null;
  updatedByName: string | null;
  version: number;
  updatedAt: string | null;
}

export interface RoomStateView {
  incident: IncidentView;
  events: IncidentEventView[];
  sharedNotes: SharedNotesView;
  participants: RoomParticipantView[];
  serverTime: string;
}

export interface RoomEventBroadcast {
  action: string;
  incidentId: string;
  incident: IncidentView | null;
  latestEvent: IncidentEventView | null;
  sharedNotes: SharedNotesView | null;
  participants: RoomParticipantView[] | null;
  actor: RoomParticipantView | null;
  timestamp: string;
}

export interface EvaluateReleaseRiskRequest {
  serviceId?: string | null;
  versionTag?: string;
  commitSha?: string | null;
  changedFiles: string[];
  totalTests: number;
  passedTests: number;
  failedTests: number;
  regressionSuitePassed: boolean | null;
  warnThreshold: number;
  blockThreshold: number;
  requireRegressionPass: boolean;
}

export interface ReleaseRiskResponseView {
  riskScore: number;
  decision: 'ALLOW' | 'WARN' | 'BLOCK' | string;
  confidence: number;
  uncertainty: number;
  scoringMode: string;
  matchedHistoricalIncidents: AnnotatedSimilarIncidentView[];
  evidence: string[];
  policyViolations: string[];
  modelVersion: string;
}

