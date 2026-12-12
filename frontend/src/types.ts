export type Role = 'ORGANIZATION_OWNER' | 'ADMIN' | 'ENGINEER' | 'VIEWER';
export type WorkspaceTab =
  | 'overview'
  | 'applications'
  | 'services'
  | 'topology'
  | 'telemetry'
  | 'alerts'
  | 'incidents'
  | 'incident-details'
  | 'incident-room'
  | 'historical-incidents'
  | 'intelligence'
  | 'regression'
  | 'experiments'
  | 'deployments'
  | 'integrations'
  | 'runbooks'
  | 'analytics'
  | 'org-settings'
  | 'team'
  | 'audit-logs';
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

export type ExperimentFailureType =
  | 'SERVICE_LATENCY'
  | 'HTTP_FAILURE'
  | 'PAYMENT_TIMEOUT'
  | 'QUEUE_BACKLOG'
  | 'DB_POOL_STRESS';

export type ScenarioStatus = 'CANDIDATE' | 'APPROVED' | 'VERIFIED' | 'ARCHIVED';
export type ExperimentStatus = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'FAILED' | 'TIMED_OUT' | 'CANCELLED';
export type ExperimentOutcome =
  | 'PASSED'
  | 'FAILED_NOT_REPRODUCED'
  | 'FAILED_RECOVERY_UNVERIFIED'
  | 'PRECONDITION_FAILED'
  | 'TIMED_OUT'
  | 'CANCELLED'
  | 'ERROR';

export interface PreconditionsSpec {
  targetHealthEndpoint: string;
  maxBaselineErrorRatePct: number;
  maxBaselineLatencyMs: number;
  requireHealthyStart: boolean;
}

export interface FaultParametersSpec {
  latencyMs: number | null;
  http500Rate: number | null;
  paymentTimeout: boolean | null;
  dbPoolExhaustion: boolean | null;
  queueBacklog: boolean | null;
  faultDurationSeconds: number;
  probeRequests: number;
  targetComponent: string;
}

export interface ResourceLimitsSpec {
  maxConcurrentProbes: number;
  maxProbeRequests: number;
  maxLatencyInjectedMs: number;
  maxFaultRate: number;
  cpuBudgetPct: number;
  memoryLimitMb: number;
}

export interface VerificationCriteriaSpec {
  requireFailureReproduced: boolean;
  requireRecoveryVerified: boolean;
  requireFaultResetVerified: boolean;
  minErrorRateDeltaPct: number;
  minLatencyDeltaMs: number;
  maxPostCleanupErrorRatePct: number;
  maxPostCleanupLatencyMs: number;
  recoveryGraceSeconds: number;
}

export interface SelectedMetricEvidence {
  metricName: string;
  peakValue: number;
  baselineValue: number;
  unit: string;
  recordedAt: string;
}

export interface SelectedEventEvidence {
  eventId: string;
  eventType: string;
  actorName: string;
  message: string;
  createdAt: string;
}

export interface FailureScenarioVersionView {
  id: string;
  scenarioId: string;
  versionNumber: number;
  title: string;
  description: string | null;
  targetServiceId: string;
  targetEnvironment: string;
  failureType: ExperimentFailureType;
  allowlistedAction: string;
  preconditions: PreconditionsSpec;
  faultParameters: FaultParametersSpec;
  expectedSystemBehaviour: string;
  expectedRecoveryBehaviour: string;
  resourceLimits: ResourceLimitsSpec;
  timeoutSeconds: number;
  cleanupProcedure: string;
  verificationCriteria: VerificationCriteriaSpec;
  selectedMetrics: SelectedMetricEvidence[];
  selectedEvents: SelectedEventEvidence[];
  historicalIncidentIds: string[];
  failureSignature: string | null;
  generationSource: string;
  changeSummary: string | null;
  createdById: string | null;
  createdAt: string;
}

export interface FailureScenarioView {
  id: string;
  tenantId: string;
  sourceIncidentId: string | null;
  targetServiceId: string;
  targetServiceName: string;
  title: string;
  failureType: ExperimentFailureType;
  targetEnvironment: string;
  status: ScenarioStatus;
  latestVersion: number;
  verifiedVersion: number | null;
  verifiedAt: string | null;
  lastExecutionId: string | null;
  lastOutcome: ExperimentOutcome | null;
  failureSignature: string | null;
  historicalIncidentIds: string[];
  clonedFromScenarioId: string | null;
  reuseCount: number;
  reviewedById: string | null;
  reviewedAt: string | null;
  reviewComment: string | null;
  createdAt: string;
  updatedAt: string;
  currentVersion: FailureScenarioVersionView;
  versions: FailureScenarioVersionView[];
}

export interface MetricSnapshotView {
  healthy: boolean;
  healthHttpStatus: number;
  errorRatePct: number;
  avgLatencyMs: number;
  dbPoolUsagePct: number;
  queueDepth: number;
  probeTotal: number;
  probeFailures: number;
  activeFaults: string[];
  serviceMetrics: Record<string, number>;
  capturedAt: string;
}

export interface MetricsDeltaView {
  errorRateDeltaPct: number;
  latencyDeltaMs: number;
  dbPoolDeltaPct: number;
  queueDepthDelta: number;
  postCleanupErrorRatePct: number;
  postCleanupLatencyMs: number;
}

export interface CriteriaEvaluationView {
  failureReproduced: boolean;
  cleanupVerified: boolean;
  recoveryVerified: boolean;
  passed: boolean;
  checksPassed: string[];
  checksFailed: string[];
  summary: string;
}

export interface ExecutionLogEntry {
  timestamp: string;
  phase: string;
  level: string;
  message: string;
}

export interface ExperimentExecutionView {
  id: string;
  tenantId: string;
  scenarioId: string;
  scenarioTitle: string;
  scenarioVersionId: string;
  versionNumber: number;
  targetServiceId: string;
  targetServiceName: string;
  targetEnvironment: string;
  targetBaseUrl: string;
  failureType: ExperimentFailureType;
  status: ExperimentStatus;
  outcome: ExperimentOutcome | null;
  failureReproduced: boolean;
  recoveryVerified: boolean;
  cleanupVerified: boolean;
  startedById: string | null;
  cancelledById: string | null;
  startedAt: string;
  completedAt: string | null;
  durationMs: number | null;
  beforeMetrics: MetricSnapshotView | null;
  duringMetrics: MetricSnapshotView | null;
  afterMetrics: MetricSnapshotView | null;
  metricsDelta: MetricsDeltaView | null;
  criteriaEvaluation: CriteriaEvaluationView | null;
  executionLogs: ExecutionLogEntry[];
  evidenceSummary: string | null;
  errorMessage: string | null;
}

export interface RegressionSuiteSummaryView {
  totalScenarios: number;
  candidateCount: number;
  approvedCount: number;
  verifiedCount: number;
  archivedCount: number;
  totalExecutions: number;
  passedExecutions: number;
  coveredServiceCount: number;
}

export type DeploymentDecision = 'PASS' | 'WARNING' | 'BLOCK';
export type GitHubAuthMode = 'OAUTH_APP' | 'GITHUB_APP' | 'WEBHOOK_ONLY';
export type GitHubPermissionStatus = 'CONNECTED' | 'INCOMPLETE_PERMISSIONS' | 'TOKEN_MISSING' | 'UNAUTHORIZED';

export interface GitHubConnectionView {
  id: string;
  serviceId: string | null;
  serviceName: string | null;
  repoFullName: string;
  authMode: GitHubAuthMode;
  oauthClientId: string | null;
  installationId: string | null;
  hasAccessToken: boolean;
  tokenHint: string | null;
  hasWebhookSecret: boolean;
  grantedScopes: string[];
  permissionStatus: GitHubPermissionStatus;
  defaultBranch: string;
  lastVerifiedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface GitHubOAuthAuthorizeView {
  oauthConfigured: boolean;
  appSlug: string;
  authorizeUrl: string | null;
  setupInstructions: string;
}

export interface GitHubWebhookDeliveryView {
  id: string;
  serviceId: string | null;
  deliveryId: string;
  eventType: string;
  repoFullName: string;
  signatureValid: boolean;
  payloadSummary: string | null;
  receivedAt: string;
}

export interface DeploymentPolicyView {
  id: string | null;
  tenantId: string;
  serviceId: string | null;
  serviceName: string;
  name: string;
  warnRiskThreshold: number;
  blockRiskThreshold: number;
  requireRegressionExecution: boolean;
  blockOnFailedExperiment: boolean;
  warnOnMissingHistory: boolean;
  warnOnIncompleteGithubPerms: boolean;
  autoExecuteVerifiedScenarios: boolean;
  maxExperimentsPerRelease: number;
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface ConfigChangeFinding {
  filePath: string;
  category: string;
  riskSignal: string;
  detail: string;
}

export interface MatchedIncidentEvidence {
  incidentId: string;
  serviceName: string;
  title: string;
  severity: string;
  status: string;
  similarityScore: number;
  rationale: string;
  resolutionNote: string | null;
}

export interface ExecutedExperimentSummary {
  scenarioId: string;
  scenarioTitle: string;
  executionId: string;
  failureType: string;
  executionStatus: string;
  outcome: string;
  failureReproduced: boolean;
  cleanupVerified: boolean;
  recoveryVerified: boolean;
  summary: string | null;
  beforeMetrics: MetricSnapshotView | null;
  duringMetrics: MetricSnapshotView | null;
  afterMetrics: MetricSnapshotView | null;
}

export interface DeploymentAssessmentView {
  id: string;
  tenantId: string;
  serviceId: string | null;
  serviceName: string;
  githubConnectionId: string | null;
  policyId: string | null;
  eventSource: string;
  repoFullName: string | null;
  prNumber: number | null;
  commitSha: string | null;
  releaseTag: string | null;
  targetEnvironment: string;
  changedFiles: string[];
  changedComponents: string[];
  configChanges: ConfigChangeFinding[];
  matchedIncidents: MatchedIncidentEvidence[];
  selectedScenarioIds: string[];
  experimentResults: ExecutedExperimentSummary[];
  measuredMetrics: string[];
  experimentsActuallyExecuted: boolean;
  riskScore: number;
  mlRiskScore: number | null;
  decision: DeploymentDecision;
  riskFactors: string[];
  policyApplied: DeploymentPolicyView | null;
  evidenceExplanation: string;
  missingHistoricalData: boolean;
  githubPermissionsComplete: boolean;
  createdAt: string;
}

export interface DeploymentSummaryView {
  totalAssessments: number;
  passCount: number;
  warningCount: number;
  blockCount: number;
  experimentTestedCount: number;
  githubConnectionsCount: number;
}

export type RemediationActionType =
  | 'RESTART_DEMO_SERVICE'
  | 'PAUSE_CONTROLLED_WORKER'
  | 'CLEAR_CONTROLLED_TEST_QUEUE'
  | 'SCALE_DEMO_WORKER'
  | 'SIMULATED_ROLLBACK'
  | 'DIAGNOSTIC_HEALTH_CHECK';

export type RemediationStatus =
  | 'PENDING_APPROVAL'
  | 'APPROVED'
  | 'REJECTED'
  | 'RUNNING'
  | 'COMPLETED'
  | 'FAILED'
  | 'TIMED_OUT'
  | 'CANCELLED'
  | 'ROLLED_BACK';

export interface AllowlistedActionCatalogItem {
  actionType: RemediationActionType;
  displayName: string;
  riskyByDefault: boolean;
  rollbackSupported: boolean;
  safeToRetry: boolean;
  description: string;
  inputSchema: Record<string, string>;
}

export interface RemediationLogEntry {
  timestamp: string;
  phase: string;
  level: string;
  message: string;
}

export interface RemediationExecutionView {
  id: string;
  tenantId: string;
  runbookId: string | null;
  runbookTitle: string | null;
  incidentId: string | null;
  serviceId: string;
  serviceName: string;
  actionType: RemediationActionType;
  targetComponent: string;
  targetBaseUrl: string;
  inputParameters: Record<string, unknown>;
  requiresApproval: boolean;
  status: RemediationStatus;
  requestedById: string | null;
  requestedByEmail: string | null;
  approvedById: string | null;
  approvedByEmail: string | null;
  approvalComment: string | null;
  approvedAt: string | null;
  attemptCount: number;
  maxRetries: number;
  timeoutSeconds: number;
  commandSucceeded: boolean;
  recoveryVerified: boolean;
  rollbackSupported: boolean;
  rollbackExecuted: boolean;
  rollbackState: Record<string, unknown>;
  beforeHealth: MetricSnapshotView | null;
  afterHealth: MetricSnapshotView | null;
  executionLogs: RemediationLogEntry[];
  resultSummary: string | null;
  errorMessage: string | null;
  startedAt: string | null;
  completedAt: string | null;
  durationMs: number | null;
  createdAt: string;
}

export interface ActionSuccessStat {
  actionType: RemediationActionType;
  totalRuns: number;
  completedAndVerified: number;
  failedRuns: number;
  timedOutRuns: number;
  cancelledRuns: number;
  rolledBackRuns: number;
  recoverySuccessRatePct: number | null;
}

export interface RemediationStatsSummaryView {
  totalExecutions: number;
  pendingApprovalCount: number;
  completedVerifiedCount: number;
  failedOrTimedOutCount: number;
  rolledBackCount: number;
  overallSuccessRatePct: number | null;
  byAction: ActionSuccessStat[];
}

export interface OrganizationView {
  id: string;
  name: string;
  slug: string;
  memberCount: number;
  createdAt: string;
}

export interface TeamMemberView {
  id: string;
  teamId: string;
  userId: string;
  fullName: string;
  email: string;
  role: string;
  joinedAt: string;
}

export interface AuditLogView {
  id: string;
  actorUserId: string | null;
  actorEmail: string | null;
  action: string;
  resourceType: string;
  resourceId: string | null;
  details: string | null;
  correlationId: string | null;
  createdAt: string;
}

export interface AuditPageView {
  content: AuditLogView[];
  totalElements: number;
  totalPages: number;
  number: number;
  size: number;
}

export interface ReliabilityFilterSummary {
  organizationId: string;
  organizationName: string;
  from: string;
  to: string;
  applicationId: string | null;
  serviceId: string | null;
  severity: IncidentSeverity | null;
  servicesMatchedCount: number;
}

export interface ReliabilitySummaryMetrics {
  totalIncidents: number;
  openIncidents: number;
  acknowledgedOrInvestigatingIncidents: number;
  resolvedIncidents: number;
  slaBreachedIncidents: number;
  slaCompliancePercent: number;
  meanTimeToAckSeconds: number;
  meanTimeToResolveSeconds: number;
  overallAvailabilityPercent: number;
  recurringIncidentCount: number;
  recurrenceRatePercent: number;
  totalAlertsInPeriod: number;
  deduplicatedAlertsSaved: number;
  remediationExecutionsCount: number;
  remediationVerificationRatePercent: number | null;
}

export interface IncidentFrequencyPoint {
  date: string;
  total: number;
  critical: number;
  high: number;
  medium: number;
  low: number;
  resolved: number;
}

export interface SeverityLatencyStat {
  severity: string;
  incidentCount: number;
  meanTimeToAckSeconds: number;
  meanTimeToResolveSeconds: number;
  slaBreachedCount: number;
}

export interface ServiceAvailabilityPoint {
  serviceId: string;
  serviceName: string;
  status: string;
  totalChecks: number;
  healthyChecks: number;
  availabilityPercent: number;
  avgLatencyMs: number;
  incidentCount: number;
  scenarioCount: number;
  verifiedScenarioCount: number;
}

export interface RecurringPatternView {
  fingerprint: string;
  sampleTitle: string;
  occurrenceCount: number;
  lastSeenAt: string;
  latestIncidentId: string;
}

export interface AnomalyFrequencyPoint {
  date: string;
  evaluatedCount: number;
  anomalousCount: number;
  avgAnomalyScore: number;
}

export interface AnomalySummaryView {
  totalEvaluated: number;
  totalAnomalous: number;
  anomalyRatePercent: number;
  dailySeries: AnomalyFrequencyPoint[];
}

export interface FalsePositiveSummary {
  feedbackFalsePositiveRatePercent: number | null;
  unhelpfulFeedbackCount: number;
  totalFeedbackCount: number;
  nonEscalatedAnomalyCount: number;
  totalAnomalousReadingsCount: number;
  nonEscalatedAnomalyRatioPercent: number;
  deduplicatedAlertsSaved: number;
  insufficientFeedbackData: boolean;
  methodologyNote: string;
}

export interface RootCausePerformanceView {
  snapshotsComputed: number;
  mlEngineSnapshots: number;
  heuristicFallbackSnapshots: number;
  averageTopCandidateScorePercent: number;
  operatorHelpfulRatePercent: number | null;
  helpfulFeedbackCount: number;
  totalFeedbackCount: number;
}

export interface RegressionCoverageView {
  totalServicesInScope: number;
  servicesWithVerifiedScenarios: number;
  serviceCoveragePercent: number;
  totalScenarios: number;
  verifiedScenarios: number;
  approvedScenarios: number;
  candidateScenarios: number;
}

export interface ExperimentOutcomeTrendPoint {
  date: string;
  total: number;
  passed: number;
  failed: number;
}

export interface ExperimentSuccessSummary {
  totalExecutions: number;
  passedExecutions: number;
  failedExecutions: number;
  cancelledOrTimedOutExecutions: number;
  passRatePercent: number | null;
  dailyTrend: ExperimentOutcomeTrendPoint[];
}

export interface DeploymentRiskHistoryPoint {
  assessmentId: string;
  serviceId: string | null;
  serviceName: string;
  repoFullName: string | null;
  prNumber: number | null;
  commitSha: string | null;
  riskScore: number;
  decision: DeploymentDecision;
  experimentExecuted: boolean;
  evaluatedAt: string;
}

export interface DeploymentRiskSummary {
  totalAssessments: number;
  passCount: number;
  warningCount: number;
  blockCount: number;
  averageRiskScore: number;
  experimentsExecutedCount: number;
  history: DeploymentRiskHistoryPoint[];
}

export interface ReliabilityAnalyticsView {
  filters: ReliabilityFilterSummary;
  summary: ReliabilitySummaryMetrics;
  incidentFrequency: IncidentFrequencyPoint[];
  latencyBySeverity: SeverityLatencyStat[];
  serviceAvailability: ServiceAvailabilityPoint[];
  recurringPatterns: RecurringPatternView[];
  anomalyFrequency: AnomalySummaryView;
  falsePositiveMetrics: FalsePositiveSummary;
  rootCausePerformance: RootCausePerformanceView;
  regressionCoverage: RegressionCoverageView;
  experimentSuccess: ExperimentSuccessSummary;
  deploymentRisk: DeploymentRiskSummary;
}

