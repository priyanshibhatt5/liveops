import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Activity,
  AlertTriangle,
  BarChart3,
  Brain,
  CheckCircle2,
  FlaskConical,
  RefreshCw,
  Rocket,
  RotateCcw,
  ShieldCheck,
} from 'lucide-react';
import { api } from '../api';
import type {
  ApplicationView,
  DeadLetterEventView,
  IncidentSeverity,
  OutboxEventView,
  ReliabilityAnalyticsView,
  ServiceView,
  UserView,
} from '../types';

interface AnalyticsPanelProps {
  token: string;
  user: UserView;
  applications: ApplicationView[];
  services: ServiceView[];
  outboxEvents: OutboxEventView[];
  deadLetters: DeadLetterEventView[];
  canAdmin: boolean;
  onReplayDeadLetter: (dlqId: string) => Promise<void>;
  onRefreshOps: () => void;
  onOpenIncident?: (incidentId: string) => void;
}

function formatDurationSeconds(sec: number): string {
  if (!sec || sec <= 0) return '0s';
  if (sec < 60) return `${Math.round(sec)}s`;
  const mins = Math.floor(sec / 60);
  const rem = Math.round(sec % 60);
  return `${mins}m ${rem}s`;
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  return new Date(iso).toLocaleString([], {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

function daysAgoInputValue(days: number): string {
  const d = new Date(Date.now() - days * 86_400_000);
  return d.toISOString().slice(0, 10);
}

export const AnalyticsPanel: React.FC<AnalyticsPanelProps> = ({
  token,
  user,
  applications,
  services,
  outboxEvents,
  deadLetters,
  canAdmin,
  onReplayDeadLetter,
  onRefreshOps,
  onOpenIncident,
}) => {
  const [fromDate, setFromDate] = useState<string>(() => daysAgoInputValue(30));
  const [toDate, setToDate] = useState<string>(() => daysAgoInputValue(0));
  const [applicationId, setApplicationId] = useState<string>('ALL');
  const [serviceId, setServiceId] = useState<string>('ALL');
  const [severity, setSeverity] = useState<string>('ALL');

  const [data, setData] = useState<ReliabilityAnalyticsView | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const filteredServicesForApp = useMemo(() => {
    if (applicationId === 'ALL') return services;
    return services.filter((s) => s.applicationId === applicationId);
  }, [services, applicationId]);

  useEffect(() => {
    if (
      serviceId !== 'ALL' &&
      applicationId !== 'ALL' &&
      !filteredServicesForApp.some((s) => s.id === serviceId)
    ) {
      setServiceId('ALL');
    }
  }, [applicationId, serviceId, filteredServicesForApp]);

  const loadAnalytics = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const fromIso = fromDate ? new Date(`${fromDate}T00:00:00.000Z`).toISOString() : undefined;
      const toIso = toDate ? new Date(`${toDate}T23:59:59.999Z`).toISOString() : undefined;
      const resp = await api.reliabilityAnalytics(token, {
        organizationId: user.tenantId,
        from: fromIso,
        to: toIso,
        applicationId: applicationId !== 'ALL' ? applicationId : undefined,
        serviceId: serviceId !== 'ALL' ? serviceId : undefined,
        severity: severity !== 'ALL' ? (severity as IncidentSeverity) : undefined,
      });
      setData(resp);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load reliability analytics');
    } finally {
      setLoading(false);
    }
  }, [token, user.tenantId, fromDate, toDate, applicationId, serviceId, severity]);

  useEffect(() => {
    void loadAnalytics();
  }, [loadAnalytics]);

  const incMaxTotal = useMemo(() => {
    if (!data) return 1;
    return Math.max(1, ...data.incidentFrequency.map((p) => p.total));
  }, [data]);

  const anomMaxTotal = useMemo(() => {
    if (!data) return 1;
    return Math.max(1, ...data.anomalyFrequency.dailySeries.map((p) => p.evaluatedCount));
  }, [data]);

  const expMaxTotal = useMemo(() => {
    if (!data) return 1;
    return Math.max(1, ...data.experimentSuccess.dailyTrend.map((p) => p.total));
  }, [data]);

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      {/* Filter Bar */}
      <section className="card">
        <div className="card-header">
          <div>
            <h2 className="card-title">
              <BarChart3 size={18} /> Reliability Analytics Center
            </h2>
            <p className="muted" style={{ margin: '4px 0 0', fontSize: '0.82rem' }}>
              Organization: <strong>{user.tenantName}</strong> · Real-time metrics computed directly from persisted incidents, telemetry anomalies, experiments, and release assessments.
            </p>
          </div>
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            disabled={loading}
            onClick={() => {
              void loadAnalytics();
              onRefreshOps();
            }}
          >
            <RefreshCw size={13} /> {loading ? 'Refreshing...' : 'Refresh'}
          </button>
        </div>

        <div className="analytics-filter-grid" role="region" aria-label="Analytics filters">
          <div className="field" style={{ marginBottom: 0 }}>
            <label htmlFor="an-org">Organization</label>
            <select id="an-org" className="select" value={user.tenantId} disabled>
              <option value={user.tenantId}>{user.tenantName}</option>
            </select>
          </div>
          <div className="field" style={{ marginBottom: 0 }}>
            <label htmlFor="an-from">From Date</label>
            <input
              id="an-from"
              type="date"
              className="input"
              value={fromDate}
              onChange={(e) => setFromDate(e.target.value)}
            />
          </div>
          <div className="field" style={{ marginBottom: 0 }}>
            <label htmlFor="an-to">To Date</label>
            <input
              id="an-to"
              type="date"
              className="input"
              value={toDate}
              onChange={(e) => setToDate(e.target.value)}
            />
          </div>
          <div className="field" style={{ marginBottom: 0 }}>
            <label htmlFor="an-app">Application</label>
            <select
              id="an-app"
              className="select"
              value={applicationId}
              onChange={(e) => setApplicationId(e.target.value)}
            >
              <option value="ALL">All Applications ({applications.length})</option>
              {applications.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.name} ({a.environment})
                </option>
              ))}
            </select>
          </div>
          <div className="field" style={{ marginBottom: 0 }}>
            <label htmlFor="an-svc">Service</label>
            <select
              id="an-svc"
              className="select"
              value={serviceId}
              onChange={(e) => setServiceId(e.target.value)}
            >
              <option value="ALL">All Services ({filteredServicesForApp.length})</option>
              {filteredServicesForApp.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name}
                </option>
              ))}
            </select>
          </div>
          <div className="field" style={{ marginBottom: 0 }}>
            <label htmlFor="an-sev">Severity</label>
            <select
              id="an-sev"
              className="select"
              value={severity}
              onChange={(e) => setSeverity(e.target.value)}
            >
              <option value="ALL">All Severities</option>
              <option value="CRITICAL">CRITICAL</option>
              <option value="HIGH">HIGH</option>
              <option value="MEDIUM">MEDIUM</option>
              <option value="LOW">LOW</option>
            </select>
          </div>
        </div>
      </section>

      {error && <div className="error-banner" role="alert">{error}</div>}

      {loading && !data ? (
        <div className="card" style={{ padding: 28, textAlign: 'center' }}>
          <span className="muted">Computing reliability analytics across database records...</span>
        </div>
      ) : data ? (
        <>
          {/* Core Reliability KPI Strip */}
          <section className="kpi-grid">
            <div className="kpi-card">
              <div className="kpi-label">Incident Frequency</div>
              <div className="kpi-value">{data.summary.totalIncidents}</div>
              <div className="muted" style={{ fontSize: '0.74rem' }}>
                {data.summary.resolvedIncidents} resolved · {data.summary.openIncidents} open
              </div>
            </div>
            <div className="kpi-card">
              <div className="kpi-label">MTTA (Acknowledge)</div>
              <div className="kpi-value">{formatDurationSeconds(data.summary.meanTimeToAckSeconds)}</div>
              <div className="muted" style={{ fontSize: '0.74rem' }}>
                SLA compliance {data.summary.slaCompliancePercent}%
              </div>
            </div>
            <div className="kpi-card">
              <div className="kpi-label">MTTR (Resolve)</div>
              <div className="kpi-value">{formatDurationSeconds(data.summary.meanTimeToResolveSeconds)}</div>
              <div className="muted" style={{ fontSize: '0.74rem' }}>
                {data.summary.slaBreachedIncidents} SLA breached
              </div>
            </div>
            <div className="kpi-card">
              <div className="kpi-label">Service Availability</div>
              <div className="kpi-value" style={{ color: '#22c55e' }}>
                {data.summary.overallAvailabilityPercent}%
              </div>
              <div className="muted" style={{ fontSize: '0.74rem' }}>
                Across {data.filters.servicesMatchedCount} service(s)
              </div>
            </div>
            <div className="kpi-card">
              <div className="kpi-label">Incident Recurrence</div>
              <div className="kpi-value" style={{ color: '#f59e0b' }}>
                {data.summary.recurrenceRatePercent}%
              </div>
              <div className="muted" style={{ fontSize: '0.74rem' }}>
                {data.summary.recurringIncidentCount} recurring incident(s)
              </div>
            </div>
            <div className="kpi-card">
              <div className="kpi-label">Regression Coverage</div>
              <div className="kpi-value" style={{ color: '#4f5dff' }}>
                {data.regressionCoverage.serviceCoveragePercent}%
              </div>
              <div className="muted" style={{ fontSize: '0.74rem' }}>
                {data.regressionCoverage.verifiedScenarios} verified of {data.regressionCoverage.totalScenarios} scenarios
              </div>
            </div>
          </section>

          {/* Row 1 Charts: Incident Frequency + Anomaly Frequency */}
          <section className="workspace-grid">
            <div className="card">
              <div className="card-header">
                <h3 className="card-title">
                  <Activity size={16} /> Incident Frequency &amp; Resolution Trend
                </h3>
                <span className="pill">{data.summary.totalIncidents} incidents</span>
              </div>
              {data.summary.totalIncidents === 0 ? (
                <div className="empty-box">
                  No incidents recorded for the selected filters. Adjust date range or inject/declare an incident to chart frequency.
                </div>
              ) : (
                <div className="chart-frame">
                  <svg viewBox="0 0 600 180" style={{ width: '100%', height: 180 }}>
                    {data.incidentFrequency.slice(-20).map((pt, idx, arr) => {
                      const barW = Math.max(8, Math.floor(540 / Math.max(1, arr.length)) - 4);
                      const x = 36 + idx * (barW + 4);
                      const hTotal = Math.round((pt.total / incMaxTotal) * 120);
                      const hRes = Math.round((pt.resolved / incMaxTotal) * 120);
                      return (
                        <g key={pt.date}>
                          <rect
                            x={x}
                            y={142 - hTotal}
                            width={barW}
                            height={Math.max(2, hTotal)}
                            rx={3}
                            fill="#ec2770"
                            opacity={0.85}
                          >
                            <title>{`${pt.date}: ${pt.total} total (${pt.critical} critical), ${pt.resolved} resolved`}</title>
                          </rect>
                          {hRes > 0 && (
                            <rect
                              x={x}
                              y={142 - hRes}
                              width={Math.max(4, Math.floor(barW / 2))}
                              height={hRes}
                              rx={2}
                              fill="#22c55e"
                            />
                          )}
                          {(idx === 0 || idx === arr.length - 1 || idx % Math.max(1, Math.floor(arr.length / 5)) === 0) && (
                            <text x={x + barW / 2} y={162} fontSize="9" fill="#8c8e99" textAnchor="middle">
                              {pt.date.slice(5)}
                            </text>
                          )}
                        </g>
                      );
                    })}
                  </svg>
                  <div className="chart-legend">
                    <span><i style={{ background: '#ec2770' }} /> Total Incidents</span>
                    <span><i style={{ background: '#22c55e' }} /> Resolved</span>
                  </div>
                </div>
              )}
            </div>

            <div className="card">
              <div className="card-header">
                <h3 className="card-title">
                  <AlertTriangle size={16} /> Anomaly Frequency &amp; Rate ({data.anomalyFrequency.anomalyRatePercent}%)
                </h3>
                <span className="pill">
                  {data.anomalyFrequency.totalAnomalous} / {data.anomalyFrequency.totalEvaluated} anomalous
                </span>
              </div>
              {data.anomalyFrequency.totalEvaluated === 0 ? (
                <div className="empty-box">
                  No anomaly detections logged for the selected filters yet.
                </div>
              ) : (
                <div className="chart-frame">
                  <svg viewBox="0 0 600 180" style={{ width: '100%', height: 180 }}>
                    {data.anomalyFrequency.dailySeries.slice(-20).map((pt, idx, arr) => {
                      const barW = Math.max(8, Math.floor(540 / Math.max(1, arr.length)) - 4);
                      const x = 36 + idx * (barW + 4);
                      const hEval = Math.round((pt.evaluatedCount / anomMaxTotal) * 120);
                      const hAnom = Math.round((pt.anomalousCount / anomMaxTotal) * 120);
                      return (
                        <g key={pt.date}>
                          <rect
                            x={x}
                            y={142 - hEval}
                            width={barW}
                            height={Math.max(2, hEval)}
                            rx={3}
                            fill="#4f5dff"
                            opacity={0.45}
                          >
                            <title>{`${pt.date}: ${pt.evaluatedCount} evaluated, ${pt.anomalousCount} anomalous (avg score ${pt.avgAnomalyScore})`}</title>
                          </rect>
                          {hAnom > 0 && (
                            <rect
                              x={x}
                              y={142 - hAnom}
                              width={barW}
                              height={hAnom}
                              rx={3}
                              fill="#f59e0b"
                            />
                          )}
                          {(idx === 0 || idx === arr.length - 1 || idx % Math.max(1, Math.floor(arr.length / 5)) === 0) && (
                            <text x={x + barW / 2} y={162} fontSize="9" fill="#8c8e99" textAnchor="middle">
                              {pt.date.slice(5)}
                            </text>
                          )}
                        </g>
                      );
                    })}
                  </svg>
                  <div className="chart-legend">
                    <span><i style={{ background: '#4f5dff' }} /> Evaluated</span>
                    <span><i style={{ background: '#f59e0b' }} /> Flagged Anomalies</span>
                  </div>
                </div>
              )}
            </div>
          </section>

          {/* Row 2: False Positive Rate + Root-Cause Ranking + Experiment Success + Coverage */}
          <section className="workspace-grid">
            <div className="card">
              <div className="card-header">
                <h3 className="card-title">
                  <Brain size={16} /> False-Positive &amp; Root-Cause Ranking Performance
                </h3>
              </div>
              <div className="kpi-grid" style={{ marginBottom: 12 }}>
                <div className="kpi-card">
                  <div className="kpi-label">Feedback False-Positive Rate</div>
                  <div className="kpi-value" style={{ fontSize: '1.35rem' }}>
                    {data.falsePositiveMetrics.feedbackFalsePositiveRatePercent !== null
                      ? `${data.falsePositiveMetrics.feedbackFalsePositiveRatePercent}%`
                      : 'Insufficient Data'}
                  </div>
                  <div className="muted" style={{ fontSize: '0.72rem' }}>
                    {data.falsePositiveMetrics.unhelpfulFeedbackCount} unhelpful / {data.falsePositiveMetrics.totalFeedbackCount} rated
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Non-Escalated Anomaly Ratio</div>
                  <div className="kpi-value" style={{ fontSize: '1.35rem' }}>
                    {data.falsePositiveMetrics.nonEscalatedAnomalyRatioPercent}%
                  </div>
                  <div className="muted" style={{ fontSize: '0.72rem' }}>
                    {data.falsePositiveMetrics.nonEscalatedAnomalyCount} of {data.falsePositiveMetrics.totalAnomalousReadingsCount} anomalies
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">RCA Top-Candidate Score</div>
                  <div className="kpi-value" style={{ fontSize: '1.35rem', color: '#4f5dff' }}>
                    {data.rootCausePerformance.averageTopCandidateScorePercent}%
                  </div>
                  <div className="muted" style={{ fontSize: '0.72rem' }}>
                    {data.rootCausePerformance.mlEngineSnapshots} ML · {data.rootCausePerformance.heuristicFallbackSnapshots} fallback snapshots
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Operator Helpful Rate</div>
                  <div className="kpi-value" style={{ fontSize: '1.35rem', color: '#22c55e' }}>
                    {data.rootCausePerformance.operatorHelpfulRatePercent !== null
                      ? `${data.rootCausePerformance.operatorHelpfulRatePercent}%`
                      : 'No Ratings Yet'}
                  </div>
                  <div className="muted" style={{ fontSize: '0.72rem' }}>
                    {data.rootCausePerformance.helpfulFeedbackCount} / {data.rootCausePerformance.totalFeedbackCount} matches confirmed
                  </div>
                </div>
              </div>
              <div className="muted" style={{ fontSize: '0.78rem' }}>
                {data.falsePositiveMetrics.methodologyNote}
              </div>

              <h4 style={{ margin: '14px 0 8px', fontSize: '0.86rem' }}>MTTA &amp; MTTR by Severity</h4>
              <div className="list">
                {data.latencyBySeverity.map((row) => (
                  <div key={row.severity} className="event-row row-between">
                    <span>
                      <span className={`badge sev-${row.severity}`}>{row.severity}</span>{' '}
                      <strong>{row.incidentCount}</strong> incident(s)
                    </span>
                    <span className="muted mono" style={{ fontSize: '0.78rem' }}>
                      MTTA {formatDurationSeconds(row.meanTimeToAckSeconds)} · MTTR {formatDurationSeconds(row.meanTimeToResolveSeconds)} · Breached {row.slaBreachedCount}
                    </span>
                  </div>
                ))}
              </div>
            </div>

            <div className="card">
              <div className="card-header">
                <h3 className="card-title">
                  <FlaskConical size={16} /> Experiment Success Rate &amp; Suite Coverage
                </h3>
                <span className="pill">
                  {data.experimentSuccess.passRatePercent !== null
                    ? `${data.experimentSuccess.passRatePercent}% pass rate`
                    : 'No finished runs'}
                </span>
              </div>

              <div className="kpi-grid" style={{ marginBottom: 12 }}>
                <div className="kpi-card">
                  <div className="kpi-label">Total Executions</div>
                  <div className="kpi-value" style={{ fontSize: '1.35rem' }}>
                    {data.experimentSuccess.totalExecutions}
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Passed</div>
                  <div className="kpi-value" style={{ fontSize: '1.35rem', color: '#22c55e' }}>
                    {data.experimentSuccess.passedExecutions}
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Failed / Timed Out</div>
                  <div className="kpi-value" style={{ fontSize: '1.35rem', color: '#ef4444' }}>
                    {data.experimentSuccess.failedExecutions + data.experimentSuccess.cancelledOrTimedOutExecutions}
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Covered Services</div>
                  <div className="kpi-value" style={{ fontSize: '1.35rem' }}>
                    {data.regressionCoverage.servicesWithVerifiedScenarios} / {data.regressionCoverage.totalServicesInScope}
                  </div>
                </div>
              </div>

              {data.experimentSuccess.totalExecutions === 0 ? (
                <div className="empty-box">
                  No regression experiments executed in the selected window yet.
                </div>
              ) : (
                <div className="chart-frame">
                  <svg viewBox="0 0 600 140" style={{ width: '100%', height: 140 }}>
                    {data.experimentSuccess.dailyTrend.slice(-20).map((pt, idx, arr) => {
                      const barW = Math.max(8, Math.floor(540 / Math.max(1, arr.length)) - 4);
                      const x = 36 + idx * (barW + 4);
                      const hTot = Math.round((pt.total / expMaxTotal) * 90);
                      const hPass = Math.round((pt.passed / expMaxTotal) * 90);
                      return (
                        <g key={pt.date}>
                          <rect
                            x={x}
                            y={108 - hTot}
                            width={barW}
                            height={Math.max(2, hTot)}
                            rx={3}
                            fill="#ef4444"
                            opacity={0.75}
                          >
                            <title>{`${pt.date}: ${pt.passed} passed, ${pt.failed} failed`}</title>
                          </rect>
                          {hPass > 0 && (
                            <rect
                              x={x}
                              y={108 - hPass}
                              width={barW}
                              height={hPass}
                              rx={3}
                              fill="#22c55e"
                            />
                          )}
                        </g>
                      );
                    })}
                  </svg>
                </div>
              )}
            </div>
          </section>

          {/* Row 3: Service Availability + Deployment Risk History + Recurring Fingerprints */}
          <section className="workspace-grid">
            <div className="card">
              <div className="card-header">
                <h3 className="card-title">
                  <ShieldCheck size={16} /> Per-Service Availability &amp; Coverage
                </h3>
              </div>
              {data.serviceAvailability.length === 0 ? (
                <div className="empty-box">No monitored services match the current filter.</div>
              ) : (
                <div className="list">
                  {data.serviceAvailability.map((svc) => (
                    <div key={svc.serviceId} className="event-row row-between">
                      <div>
                        <strong>{svc.serviceName}</strong>{' '}
                        <span className={`badge health-${svc.status}`}>{svc.status}</span>
                        <div className="muted" style={{ fontSize: '0.76rem' }}>
                          {svc.totalChecks} checks ({svc.healthyChecks} healthy) · avg {svc.avgLatencyMs}ms · {svc.incidentCount} incidents
                        </div>
                      </div>
                      <div style={{ textAlign: 'right' }}>
                        <div className="mono" style={{ fontWeight: 700, color: svc.availabilityPercent >= 95 ? '#22c55e' : '#f59e0b' }}>
                          {svc.availabilityPercent}%
                        </div>
                        <div className="muted" style={{ fontSize: '0.72rem' }}>
                          {svc.verifiedScenarioCount}/{svc.scenarioCount} verified tests
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              )}

              <h4 style={{ margin: '14px 0 8px', fontSize: '0.86rem' }}>Recurring Failure Patterns</h4>
              {data.recurringPatterns.length === 0 ? (
                <div className="muted" style={{ fontSize: '0.8rem' }}>
                  No repeated incident fingerprints detected in this period.
                </div>
              ) : (
                <div className="list">
                  {data.recurringPatterns.map((pat) => (
                    <div key={pat.fingerprint} className="event-row row-between">
                      <div>
                        <strong>{pat.sampleTitle}</strong>
                        <div className="muted mono" style={{ fontSize: '0.72rem' }}>
                          fingerprint={pat.fingerprint.slice(0, 18)} · last seen {formatDateTime(pat.lastSeenAt)}
                        </div>
                      </div>
                      <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                        <span className="pill">{pat.occurrenceCount}x</span>
                        {onOpenIncident && (
                          <button
                            type="button"
                            className="btn btn-secondary btn-sm"
                            onClick={() => onOpenIncident(pat.latestIncidentId)}
                          >
                            Inspect
                          </button>
                        )}
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div className="card">
              <div className="card-header">
                <h3 className="card-title">
                  <Rocket size={16} /> Deployment Risk History
                </h3>
                <span className="pill">
                  Avg risk {data.deploymentRisk.averageRiskScore}/100 · {data.deploymentRisk.experimentsExecutedCount} tested
                </span>
              </div>
              <div className="kpi-grid" style={{ marginBottom: 12 }}>
                <div className="kpi-card">
                  <div className="kpi-label">PASS</div>
                  <div className="kpi-value" style={{ fontSize: '1.3rem', color: '#22c55e' }}>
                    {data.deploymentRisk.passCount}
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">WARNING</div>
                  <div className="kpi-value" style={{ fontSize: '1.3rem', color: '#f59e0b' }}>
                    {data.deploymentRisk.warningCount}
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">BLOCK</div>
                  <div className="kpi-value" style={{ fontSize: '1.3rem', color: '#ef4444' }}>
                    {data.deploymentRisk.blockCount}
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Total Assessments</div>
                  <div className="kpi-value" style={{ fontSize: '1.3rem' }}>
                    {data.deploymentRisk.totalAssessments}
                  </div>
                </div>
              </div>

              {data.deploymentRisk.history.length === 0 ? (
                <div className="empty-box">
                  No deployment risk evaluations recorded for the selected filters.
                </div>
              ) : (
                <div className="list">
                  {data.deploymentRisk.history.map((h) => (
                    <div key={h.assessmentId} className="event-row row-between">
                      <div>
                        <span className={`badge ${h.decision === 'PASS' ? 'health-HEALTHY' : h.decision === 'BLOCK' ? 'health-DOWN' : 'health-DEGRADED'}`}>
                          {h.decision}
                        </span>{' '}
                        <strong>{h.serviceName}</strong>
                        <div className="muted mono" style={{ fontSize: '0.73rem' }}>
                          {h.repoFullName || 'manual'} {h.prNumber ? `PR #${h.prNumber}` : ''} {h.commitSha ? `@${h.commitSha.slice(0, 7)}` : ''}
                        </div>
                      </div>
                      <div style={{ textAlign: 'right' }}>
                        <div className="mono" style={{ fontWeight: 700 }}>Risk {h.riskScore}</div>
                        <div className="muted" style={{ fontSize: '0.72rem' }}>
                          {h.experimentExecuted ? <CheckCircle2 size={11} style={{ display: 'inline' }} /> : null} {formatDateTime(h.evaluatedAt)}
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </section>

          {/* Row 4: Transactional Outbox & DLQ Operations */}
          <section className="workspace-grid">
            <div className="card">
              <div className="card-header">
                <h3 className="card-title">Transactional Outbox Delivery Log</h3>
                <span className="pill">{outboxEvents.length} recent</span>
              </div>
              {outboxEvents.length === 0 ? (
                <div className="muted">No outbox events recorded yet.</div>
              ) : (
                <div className="list">
                  {outboxEvents.slice(0, 12).map((ev) => (
                    <div key={ev.id} className="event-row row-between">
                      <div>
                        <span className={`badge ${ev.status === 'PUBLISHED' ? 'health-HEALTHY' : ev.status === 'PENDING' ? 'health-DEGRADED' : 'health-DOWN'}`}>
                          {ev.status}
                        </span>{' '}
                        <strong>{ev.eventType}</strong> <span className="muted mono">{ev.topic}</span>
                      </div>
                      <span className="muted mono">retries={ev.retryCount} · {formatDateTime(ev.publishedAt ?? ev.createdAt)}</span>
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div className="card">
              <div className="card-header">
                <h3 className="card-title">
                  <RotateCcw size={16} /> Dead-Letter Queue ({deadLetters.length})
                </h3>
              </div>
              {deadLetters.length === 0 ? (
                <div className="muted">No dead-lettered events. All outbox relays succeeded cleanly.</div>
              ) : (
                <div className="list">
                  {deadLetters.map((d) => (
                    <div key={d.id} className="event-row row-between">
                      <div>
                        <span className={`badge ${d.replayedAt ? 'health-HEALTHY' : 'health-DOWN'}`}>
                          {d.replayedAt ? 'REPLAYED' : 'DEAD_LETTER'}
                        </span>{' '}
                        <strong>{d.eventType}</strong>
                        {d.failureReason && <div className="muted">{d.failureReason}</div>}
                      </div>
                      {canAdmin && !d.replayedAt && (
                        <button
                          type="button"
                          className="btn btn-sm"
                          onClick={() => void onReplayDeadLetter(d.id)}
                        >
                          <RotateCcw size={13} /> Replay
                        </button>
                      )}
                    </div>
                  ))}
                </div>
              )}
            </div>
          </section>
        </>
      ) : null}
    </div>
  );
};
