from __future__ import annotations

from pydantic import BaseModel, Field


class HistoryPoint(BaseModel):
    value: float
    recordedAt: str | None = None
    metricName: str | None = None


class AnomalyDetectRequest(BaseModel):
    correlationId: str = ""
    tenantId: str
    serviceId: str
    metricName: str
    unit: str = "count"
    timestamp: str | None = None
    latencyMs: float | None = Field(default=None, ge=0.0)
    errorRate: float | None = Field(default=None, ge=0.0)
    requestVolume: float | None = Field(default=None, ge=0.0)
    cpuUsage: float | None = Field(default=None, ge=0.0, le=100.0)
    memoryUsage: float | None = Field(default=None, ge=0.0, le=100.0)
    history: list[HistoryPoint] = Field(default_factory=list)
    currentSample: HistoryPoint
    auxFeatures: dict[str, float] = Field(default_factory=dict)


class ContributingFeature(BaseModel):
    feature: str
    observedValue: float
    baselineMean: float
    zScore: float


class AnomalyDetectResponse(BaseModel):
    isAnomaly: bool
    anomalyScore: float
    confidence: float
    detectorType: str
    modelVersion: str
    insufficientData: bool
    fallbackUsed: bool
    message: str
    contributingFeatures: list[ContributingFeature] = Field(default_factory=list)


class FingerprintInput(BaseModel):
    incidentId: str | None = None
    serviceName: str = "unknown-service"
    title: str
    description: str | None = None
    severity: str = "HIGH"
    source: str = "MANUAL"
    logMessages: list[str] = Field(default_factory=list)
    alertLabels: dict[str, str] = Field(default_factory=dict)


class FingerprintResponse(BaseModel):
    fingerprintHash: str
    normalizedSignature: str
    topTokens: list[str] = Field(default_factory=list)
    featureSummary: dict[str, str] = Field(default_factory=dict)
    modelVersion: str


class CandidateHistoricalIncident(BaseModel):
    incidentId: str
    serviceName: str = "unknown-service"
    title: str
    description: str | None = None
    severity: str = "HIGH"
    fingerprint: str | None = None
    resolvedAt: str | None = None
    resolutionNote: str | None = None


class SimilarIncidentsRequest(BaseModel):
    correlationId: str = ""
    tenantId: str
    target: FingerprintInput
    candidates: list[CandidateHistoricalIncident] = Field(default_factory=list)
    topK: int = Field(default=5, ge=1, le=20)


class SimilarIncidentMatch(BaseModel):
    incidentId: str
    serviceName: str
    title: str
    similarityScore: float
    sharedTokens: list[str] = Field(default_factory=list)
    resolutionNote: str | None = None
    evidence: list[str] = Field(default_factory=list)
    clusterId: str | None = None
    rationale: str


class SimilarIncidentsResponse(BaseModel):
    matches: list[SimilarIncidentMatch] = Field(default_factory=list)
    clusterCount: int = 0
    insufficientData: bool
    uncertainty: float
    modelVersion: str


class DependencyEdgeInput(BaseModel):
    sourceServiceId: str
    sourceServiceName: str
    dependsOnServiceId: str
    dependsOnServiceName: str


class AnomalySignalInput(BaseModel):
    serviceId: str
    serviceName: str
    metricName: str
    anomalyScore: float
    detectedAt: str | None = None


class CommitSignalInput(BaseModel):
    serviceId: str
    serviceName: str
    commitSha: str | None = None
    title: str
    author: str | None = None
    occurredAt: str | None = None


class LogSignalInput(BaseModel):
    serviceId: str | None = None
    serviceName: str
    level: str = "ERROR"
    message: str
    loggedAt: str | None = None


class AlertSignalInput(BaseModel):
    serviceId: str | None = None
    serviceName: str
    alertName: str
    severity: str = "HIGH"
    status: str = "FIRING"
    receivedAt: str | None = None


class RootCauseRequest(BaseModel):
    correlationId: str = ""
    tenantId: str
    incidentId: str
    incidentServiceId: str | None = None
    incidentServiceName: str | None = None
    incidentTitle: str
    dependencies: list[DependencyEdgeInput] = Field(default_factory=list)
    anomalies: list[AnomalySignalInput] = Field(default_factory=list)
    logSignals: list[LogSignalInput] = Field(default_factory=list)
    alertSignals: list[AlertSignalInput] = Field(default_factory=list)
    recentCommits: list[CommitSignalInput] = Field(default_factory=list)
    similarIncidents: list[SimilarIncidentMatch] = Field(default_factory=list)


class RootCauseCandidate(BaseModel):
    serviceId: str | None = None
    serviceName: str
    hypothesis: str
    score: float
    rankingReason: str = ""
    evidence: list[str] = Field(default_factory=list)
    caveat: str


class RootCauseResponse(BaseModel):
    candidates: list[RootCauseCandidate] = Field(default_factory=list)
    insufficientData: bool
    uncertainty: float
    modelVersion: str


class RecurrenceRiskRequest(BaseModel):
    correlationId: str = ""
    tenantId: str
    serviceId: str | None = None
    pastIncidentCount30d: int = Field(default=0, ge=0)
    resolvedCount30d: int = Field(default=0, ge=0)
    meanTimeToResolveMinutes: float = Field(default=0.0, ge=0.0)
    slaBreachedCount: int = Field(default=0, ge=0)
    reopenedCount: int = Field(default=0, ge=0)
    recentConfigChangesCount: int = Field(default=0, ge=0)
    anomalyCount24h: int = Field(default=0, ge=0)


class RecurrenceRiskResponse(BaseModel):
    recurrenceProbability: float | None = None
    confidenceInterval: list[float] | None = None
    riskBand: str
    scoringMode: str = "ML_LOGISTIC_REGRESSION"
    ruleBasedScore: float | None = None
    ruleBasedBand: str | None = None
    insufficientData: bool
    fallbackUsed: bool
    contributingFactors: list[str] = Field(default_factory=list)
    disclaimer: str
    modelVersion: str


class CandidateRunbookInput(BaseModel):
    runbookId: str
    title: str
    markdownSteps: str = ""
    actionLabel: str | None = None
    serviceId: str | None = None
    serviceName: str | None = None
    pastSuccessCount: int = Field(default=0, ge=0)
    pastFailureCount: int = Field(default=0, ge=0)


class RemediationRankRequest(BaseModel):
    correlationId: str = ""
    tenantId: str
    serviceId: str | None = None
    incidentTitle: str
    incidentDescription: str | None = None
    faultSignals: list[str] = Field(default_factory=list)
    candidateRunbooks: list[CandidateRunbookInput] = Field(default_factory=list)


class RankedRemediationAction(BaseModel):
    runbookId: str
    title: str
    actionLabel: str | None = None
    score: float
    historicalSampleCount: int
    historicalSuccessRate: float | None = None
    insufficientHistory: bool = False
    rationale: str


class RemediationRankResponse(BaseModel):
    rankedActions: list[RankedRemediationAction] = Field(default_factory=list)
    insufficientData: bool
    approvalRequired: bool = True
    executionMode: str = "RECOMMENDATION_ONLY"
    modelVersion: str


class ReleaseTestResultsInput(BaseModel):
    totalTests: int = Field(default=0, ge=0)
    passedTests: int = Field(default=0, ge=0)
    failedTests: int = Field(default=0, ge=0)
    regressionSuitePassed: bool | None = None


class ReleasePolicyInput(BaseModel):
    warnThreshold: float = Field(default=40.0, ge=0.0, le=100.0)
    blockThreshold: float = Field(default=70.0, ge=0.0, le=100.0)
    requireRegressionPass: bool = True


class ReleaseRiskRequest(BaseModel):
    correlationId: str = ""
    tenantId: str
    applicationId: str | None = None
    serviceId: str | None = None
    serviceName: str = "unknown-service"
    versionTag: str = "unreleased"
    commitSha: str | None = None
    changedServices: list[str] = Field(default_factory=list)
    changedFiles: list[str] = Field(default_factory=list)
    historicalIncidents: list[CandidateHistoricalIncident] = Field(default_factory=list)
    activeAnomaliesCount: int = Field(default=0, ge=0)
    testResults: ReleaseTestResultsInput = Field(default_factory=ReleaseTestResultsInput)
    policy: ReleasePolicyInput = Field(default_factory=ReleasePolicyInput)


class ReleaseRiskResponse(BaseModel):
    riskScore: float
    decision: str
    confidence: float
    uncertainty: float
    scoringMode: str
    matchedHistoricalIncidents: list[SimilarIncidentMatch] = Field(default_factory=list)
    evidence: list[str] = Field(default_factory=list)
    policyViolations: list[str] = Field(default_factory=list)
    modelVersion: str


class TrainModelsRequest(BaseModel):
    seed: int = Field(default=42, ge=1, le=99999)
    numEpisodes: int = Field(default=60, ge=20, le=200)
