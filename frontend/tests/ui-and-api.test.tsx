import test from 'node:test';
import assert from 'node:assert/strict';
import React from 'react';
import { renderToStaticMarkup } from 'react-dom/server';

import { api } from '../src/api';
import { AuthScreen } from '../src/components/AuthScreen';
import { OverviewBento } from '../src/components/OverviewBento';
import { AnalyticsPanel } from '../src/components/AnalyticsPanel';
import { AuditLogsPanel } from '../src/components/AuditLogsPanel';
import { HistoricalIncidentsPanel } from '../src/components/HistoricalIncidentsPanel';
import { OrgSettingsPanel } from '../src/components/OrgSettingsPanel';
import type { IncidentView, ReliabilityAnalyticsView, ServiceView, UserView } from '../src/types';

const sampleUser: UserView = {
  id: 'u-1',
  tenantId: 'org-1',
  tenantName: 'Acme SRE',
  tenantSlug: 'acme-sre',
  email: 'owner@acme.io',
  fullName: 'Priya Nair',
  role: 'ORGANIZATION_OWNER',
};

const sampleService: ServiceView = {
  id: 'svc-1',
  tenantId: 'org-1',
  name: 'payment-service',
  serviceKey: 'payment-service',
  healthUrl: 'http://127.0.0.1:8095/health',
  checkIntervalSeconds: 30,
  failureThreshold: 3,
  consecutiveFailures: 0,
  currentStatus: 'HEALTHY',
  lastCheckedAt: null,
  lastError: null,
  enabled: true,
  githubRepo: 'org/payments',
  applicationId: 'app-1',
  tier: 'CRITICAL',
  runtime: 'python',
  versionTag: '1.0.0',
  prometheusScrapeUrl: null,
  metadataJson: null,
  createdAt: '2026-12-01T10:00:00Z',
};

const openIncident: IncidentView = {
  id: 'inc-open',
  tenantId: 'org-1',
  serviceId: 'svc-1',
  serviceName: 'payment-service',
  title: 'Active queue delay',
  description: 'High queue depth',
  severity: 'HIGH',
  status: 'OPEN',
  source: 'ALERTMANAGER',
  fingerprint: 'fp-active',
  groupKey: null,
  assignedToId: null,
  assignedToName: null,
  createdById: 'u-1',
  alertCount: 1,
  reopenedCount: 0,
  acknowledgedAt: null,
  investigatingAt: null,
  resolvedAt: null,
  lastReopenedAt: null,
  ackDueAt: null,
  resolveDueAt: null,
  escalated: false,
  slaBreached: false,
  version: 0,
  createdAt: '2026-12-10T10:00:00Z',
  updatedAt: '2026-12-10T10:00:00Z',
};

const resolvedIncident: IncidentView = {
  ...openIncident,
  id: 'inc-res',
  title: 'Payment DB connection exhaustion',
  description: 'Connection pool limit raised and verified',
  severity: 'CRITICAL',
  status: 'RESOLVED',
  fingerprint: 'fp-db-pool',
  acknowledgedAt: '2026-12-09T10:01:00Z',
  resolvedAt: '2026-12-09T10:08:00Z',
  updatedAt: '2026-12-09T10:08:00Z',
};

const sampleReliability: ReliabilityAnalyticsView = {
  filters: {
    organizationId: 'org-1',
    organizationName: 'Acme SRE',
    from: '2026-11-12T00:00:00Z',
    to: '2026-12-12T00:00:00Z',
    applicationId: null,
    serviceId: null,
    severity: null,
    servicesMatchedCount: 1,
  },
  summary: {
    totalIncidents: 2,
    openIncidents: 1,
    acknowledgedOrInvestigatingIncidents: 0,
    resolvedIncidents: 1,
    slaBreachedIncidents: 0,
    slaCompliancePercent: 100,
    meanTimeToAckSeconds: 60,
    meanTimeToResolveSeconds: 420,
    overallAvailabilityPercent: 99.5,
    recurringIncidentCount: 0,
    recurrenceRatePercent: 0,
    totalAlertsInPeriod: 2,
    deduplicatedAlertsSaved: 0,
    remediationExecutionsCount: 1,
    remediationVerificationRatePercent: 100,
  },
  incidentFrequency: [
    { date: '2026-12-09', total: 1, critical: 1, high: 0, medium: 0, low: 0, resolved: 1 },
    { date: '2026-12-10', total: 1, critical: 0, high: 1, medium: 0, low: 0, resolved: 0 },
  ],
  latencyBySeverity: [],
  serviceAvailability: [],
  recurringPatterns: [],
  anomalyFrequency: { totalEvaluated: 0, totalAnomalous: 0, anomalyRatePercent: 0, dailySeries: [] },
  falsePositiveMetrics: {
    feedbackFalsePositiveRatePercent: null,
    unhelpfulFeedbackCount: 0,
    totalFeedbackCount: 0,
    nonEscalatedAnomalyCount: 0,
    totalAnomalousReadingsCount: 0,
    nonEscalatedAnomalyRatioPercent: 0,
    deduplicatedAlertsSaved: 0,
    insufficientFeedbackData: true,
    methodologyNote: 'No operator feedback yet.',
  },
  rootCausePerformance: {
    snapshotsComputed: 1,
    mlEngineSnapshots: 1,
    heuristicFallbackSnapshots: 0,
    averageTopCandidateScorePercent: 85,
    operatorHelpfulRatePercent: null,
    helpfulFeedbackCount: 0,
    totalFeedbackCount: 0,
  },
  regressionCoverage: {
    totalServicesInScope: 1,
    servicesWithVerifiedScenarios: 1,
    serviceCoveragePercent: 100,
    totalScenarios: 1,
    verifiedScenarios: 1,
    approvedScenarios: 0,
    candidateScenarios: 0,
  },
  experimentSuccess: {
    totalExecutions: 1,
    passedExecutions: 1,
    failedExecutions: 0,
    cancelledOrTimedOutExecutions: 0,
    passRatePercent: 100,
    dailyTrend: [],
  },
  deploymentRisk: {
    totalAssessments: 1,
    passCount: 1,
    warningCount: 0,
    blockCount: 0,
    averageRiskScore: 15,
    experimentsExecutedCount: 1,
    history: [],
  },
};

test('api client maps analytics, audit-logs, and organization endpoints accurately', async () => {
  const calls: Array<{ url: string; method: string; headers: Record<string, string>; body?: string }> = [];
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    calls.push({
      url: String(input),
      method: init?.method ?? 'GET',
      headers: (init?.headers as Record<string, string>) ?? {},
      body: typeof init?.body === 'string' ? init.body : undefined,
    });
    return new Response(JSON.stringify({ ok: true }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    });
  }) as typeof fetch;

  try {
    await api.reliabilityAnalytics('jwt-123', {
      organizationId: 'org-1',
      from: '2026-12-01T00:00:00Z',
      to: '2026-12-12T23:59:59Z',
      applicationId: 'app-1',
      serviceId: 'svc-1',
      severity: 'CRITICAL',
    });
    await api.listAuditLogs('jwt-123', { action: 'ORG_UPDATED', page: 2, size: 25 });
    await api.updateOrganization('jwt-123', 'Acme SRE Updated');
    await api.addTeamMember('jwt-123', 'team-9', { userId: 'u-2', role: 'LEAD' });

    assert.equal(calls.length, 4);
    assert.ok(calls[0].url.startsWith('/api/v1/analytics/reliability?'));
    assert.ok(calls[0].url.includes('organizationId=org-1'));
    assert.ok(calls[0].url.includes('applicationId=app-1'));
    assert.ok(calls[0].url.includes('serviceId=svc-1'));
    assert.ok(calls[0].url.includes('severity=CRITICAL'));
    assert.equal(calls[0].headers.Authorization, 'Bearer jwt-123');

    assert.equal(calls[1].url, '/api/v1/audit-logs?page=2&size=25&action=ORG_UPDATED');
    assert.equal(calls[2].url, '/api/v1/organizations/current');
    assert.equal(calls[2].method, 'PATCH');
    assert.equal(calls[2].body, JSON.stringify({ name: 'Acme SRE Updated' }));
    assert.equal(calls[3].url, '/api/v1/teams/team-9/members');
    assert.equal(calls[3].method, 'POST');
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('OverviewBento renders honest empty state without placeholder charts and plots real API series when present', () => {
  const emptyHtml = renderToStaticMarkup(
    <OverviewBento
      user={sampleUser}
      incidents={[]}
      services={[]}
      analytics={null}
      reliabilityAnalytics={null}
      members={[sampleUser]}
      outboxEvents={[]}
      runbooks={[]}
      onNavigate={() => {}}
      onSelectIncident={() => {}}
      onQuickDeclare={() => {}}
    />
  );
  assert.ok(emptyHtml.includes('No incidents recorded in this'));
  assert.ok(!emptyHtml.includes('M36 52'));

  const populatedHtml = renderToStaticMarkup(
    <OverviewBento
      user={sampleUser}
      incidents={[openIncident, resolvedIncident]}
      services={[sampleService]}
      analytics={null}
      reliabilityAnalytics={sampleReliability}
      members={[sampleUser]}
      outboxEvents={[]}
      runbooks={[]}
      onNavigate={() => {}}
      onSelectIncident={() => {}}
      onQuickDeclare={() => {}}
    />
  );
  assert.ok(populatedHtml.includes('<polyline'));
  assert.ok(populatedHtml.includes('Payment DB connection exhaustion') || populatedHtml.includes('Active queue delay'));
});

test('AnalyticsPanel, AuditLogsPanel, HistoricalIncidentsPanel, OrgSettingsPanel, and AuthScreen render without errors', () => {
  const authHtml = renderToStaticMarkup(<AuthScreen onAuthenticated={() => {}} />);
  assert.ok(authHtml.includes('Sign In') && authHtml.includes('Create Organization'));

  const analyticsHtml = renderToStaticMarkup(
    <AnalyticsPanel
      token="jwt"
      user={sampleUser}
      applications={[]}
      services={[sampleService]}
      outboxEvents={[]}
      deadLetters={[]}
      canAdmin
      onReplayDeadLetter={async () => {}}
      onRefreshOps={() => {}}
    />
  );
  assert.ok(analyticsHtml.includes('Reliability Analytics Center'));
  assert.ok(analyticsHtml.includes('id="an-app"'));
  assert.ok(analyticsHtml.includes('id="an-sev"'));

  const viewerAuditHtml = renderToStaticMarkup(<AuditLogsPanel token="jwt" userRole="VIEWER" />);
  assert.ok(viewerAuditHtml.includes('ORGANIZATION_OWNER'));

  const adminAuditHtml = renderToStaticMarkup(<AuditLogsPanel token="jwt" userRole="ADMIN" />);
  assert.ok(adminAuditHtml.includes('Immutable Security &amp; Operations Audit Logs'));

  const historyHtml = renderToStaticMarkup(
    <HistoricalIncidentsPanel
      incidents={[openIncident, resolvedIncident]}
      services={[sampleService]}
      canMutate
      onOpenDetails={() => {}}
      onOpenIntelligence={() => {}}
      onGenerateRegressionScenario={() => {}}
    />
  );
  assert.ok(historyHtml.includes('Payment DB connection exhaustion'));
  assert.ok(!historyHtml.includes('Active queue delay'));
  assert.ok(historyHtml.includes('Generate Regression'));

  const orgHtml = renderToStaticMarkup(
    <OrgSettingsPanel
      token="jwt"
      user={sampleUser}
      members={[sampleUser]}
      policies={[]}
      channels={[]}
      notificationLogs={[]}
      canAdmin
      onOrganizationUpdated={() => {}}
      onPolicyCreated={() => {}}
      onPolicyUpdated={() => {}}
      onChannelCreated={() => {}}
      onChannelUpdated={() => {}}
      onOpenOnboarding={() => {}}
    />
  );
  assert.ok(orgHtml.includes('Organization Settings'));
  assert.ok(orgHtml.includes('Launch Onboarding Wizard'));
});
