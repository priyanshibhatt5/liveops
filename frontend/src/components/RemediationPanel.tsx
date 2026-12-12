import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Activity,
  CheckCircle2,
  Play,
  RefreshCw,
  RotateCcw,
  ShieldAlert,
  Square,
  Wrench,
  XCircle,
} from 'lucide-react';
import { api } from '../api';
import type {
  AllowlistedActionCatalogItem,
  IncidentView,
  RemediationActionType,
  RemediationExecutionView,
  RemediationStatsSummaryView,
  RemediationStatus,
  RunbookView,
  ServiceView,
} from '../types';

interface RemediationPanelProps {
  token: string;
  services: ServiceView[];
  incidents: IncidentView[];
  runbooks: RunbookView[];
  canMutate: boolean;
  canAdmin: boolean;
  preselectedIncidentId?: string | null;
  onIncidentConsumed?: () => void;
}

function statusStyle(status: RemediationStatus): React.CSSProperties {
  switch (status) {
    case 'COMPLETED':
      return { background: 'rgba(16, 185, 129, 0.16)', color: '#34d399', border: '1px solid rgba(52, 211, 153, 0.35)' };
    case 'FAILED':
    case 'TIMED_OUT':
    case 'REJECTED':
      return { background: 'rgba(239, 68, 68, 0.16)', color: '#f87171', border: '1px solid rgba(248, 113, 113, 0.35)' };
    case 'ROLLED_BACK':
    case 'APPROVED':
      return { background: 'rgba(59, 130, 246, 0.16)', color: '#60a5fa', border: '1px solid rgba(96, 165, 250, 0.35)' };
    default:
      return { background: 'rgba(245, 158, 11, 0.16)', color: '#fbbf24', border: '1px solid rgba(251, 191, 36, 0.35)' };
  }
}

function formatTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  return new Date(iso).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
}

export const RemediationPanel: React.FC<RemediationPanelProps> = ({
  token,
  services,
  incidents,
  runbooks,
  canMutate,
  canAdmin,
  preselectedIncidentId,
  onIncidentConsumed,
}) => {
  const [catalog, setCatalog] = useState<AllowlistedActionCatalogItem[]>([]);
  const [stats, setStats] = useState<RemediationStatsSummaryView | null>(null);
  const [executions, setExecutions] = useState<RemediationExecutionView[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);

  // Request form
  const [serviceId, setServiceId] = useState('');
  const [incidentId, setIncidentId] = useState('');
  const [runbookId, setRunbookId] = useState('');
  const [actionType, setActionType] = useState<RemediationActionType>('RESTART_DEMO_SERVICE');
  const [targetComponent, setTargetComponent] = useState('payment-service');
  const [targetBaseUrl, setTargetBaseUrl] = useState('');
  const [replicas, setReplicas] = useState(3);
  const [releaseTag, setReleaseTag] = useState('v1-stable');
  const [maxItems, setMaxItems] = useState(250);
  const [timeoutSec, setTimeoutSec] = useState(30);
  const [maxRetries, setMaxRetries] = useState(1);
  const [approvalComment, setApprovalComment] = useState('Verified safety parameters and isolation target');

  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [msg, setMsg] = useState<string | null>(null);

  const selected = useMemo(
    () => executions.find((e) => e.id === selectedId) ?? executions[0] ?? null,
    [executions, selectedId]
  );

  const selectedCatalogItem = useMemo(
    () => catalog.find((c) => c.actionType === actionType) ?? null,
    [catalog, actionType]
  );

  const loadAll = useCallback(async () => {
    setError(null);
    try {
      const [actions, st, list] = await Promise.all([
        api.listRemediationActions(token),
        api.getRemediationStats(token),
        api.listRemediations(token, { limit: 30 }),
      ]);
      setCatalog(actions);
      setStats(st);
      setExecutions(list);
      if (!selectedId && list.length > 0) {
        setSelectedId(list[0].id);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load remediation data');
    }
  }, [token, selectedId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  useEffect(() => {
    if (services.length > 0 && !serviceId) {
      setServiceId(services[0].id);
    }
    if (preselectedIncidentId) {
      setIncidentId(preselectedIncidentId);
      const inc = incidents.find((i) => i.id === preselectedIncidentId);
      if (inc?.serviceId) setServiceId(inc.serviceId);
      onIncidentConsumed?.();
    }
  }, [services, serviceId, preselectedIncidentId, incidents, onIncidentConsumed]);

  // Live poll while active execution is RUNNING
  useEffect(() => {
    if (!selected || selected.status !== 'RUNNING') return;
    const timer = window.setInterval(() => {
      void api.getRemediation(token, selected.id).then((updated) => {
        setExecutions((prev) => prev.map((e) => (e.id === updated.id ? updated : e)));
        if (updated.status !== 'RUNNING') {
          void loadAll();
        }
      });
    }, 700);
    return () => window.clearInterval(timer);
  }, [selected, token, loadAll]);

  const handleRequest = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!serviceId) return;
    setBusy('request');
    setError(null);
    setMsg(null);

    const inputParameters: Record<string, unknown> = {};
    if (actionType === 'SCALE_DEMO_WORKER') {
      inputParameters.targetReplicas = replicas;
    } else if (actionType === 'SIMULATED_ROLLBACK') {
      inputParameters.targetReleaseVersion = releaseTag;
    } else if (actionType === 'CLEAR_CONTROLLED_TEST_QUEUE') {
      inputParameters.maxItemsToDrain = maxItems;
    } else if (actionType === 'PAUSE_CONTROLLED_WORKER') {
      inputParameters.maxPauseSeconds = 15;
    } else if (actionType === 'RESTART_DEMO_SERVICE') {
      inputParameters.drainSeconds = 1;
    }

    try {
      const created = await api.requestRemediation(token, {
        runbookId: runbookId || null,
        incidentId: incidentId || null,
        serviceId,
        actionType,
        targetComponent,
        targetBaseUrl: targetBaseUrl.trim() || null,
        inputParameters,
        timeoutSeconds: timeoutSec,
        maxRetries,
        executeImmediatelyIfApproved: true,
      });
      setSelectedId(created.id);
      setMsg(
        created.status === 'PENDING_APPROVAL'
          ? `Remediation ${created.id.slice(0, 8)} queued for Owner/Admin approval.`
          : `Remediation ${created.id.slice(0, 8)} started (${created.status}).`
      );
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to request remediation');
    } finally {
      setBusy(null);
    }
  };

  const handleAction = async (fn: () => Promise<RemediationExecutionView>, successLabel: string) => {
    setBusy('action');
    setError(null);
    try {
      const updated = await fn();
      setExecutions((prev) => prev.map((e) => (e.id === updated.id ? updated : e)));
      setMsg(successLabel);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Operation failed');
    } finally {
      setBusy(null);
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14, marginBottom: 14 }}>
      {/* Action Statistics KPIs */}
      <div className="kpi-grid">
        <div className="kpi-card">
          <div className="kpi-label">Remediation Runs</div>
          <div className="kpi-value">{stats?.totalExecutions ?? executions.length}</div>
          <div className="muted">{stats?.pendingApprovalCount ?? 0} awaiting approval</div>
        </div>
        <div className="kpi-card">
          <div className="kpi-label">Verified Recoveries</div>
          <div className="kpi-value" style={{ color: '#34d399' }}>{stats?.completedVerifiedCount ?? 0}</div>
          <div className="muted">Health independently verified</div>
        </div>
        <div className="kpi-card">
          <div className="kpi-label">Recovery Success Rate</div>
          <div className="kpi-value">
            {stats?.overallSuccessRatePct != null ? `${stats.overallSuccessRatePct}%` : '—'}
          </div>
          <div className="muted">{stats?.failedOrTimedOutCount ?? 0} failed/timed out · {stats?.rolledBackCount ?? 0} rolled back</div>
        </div>
      </div>

      <section className="workspace-grid">
        {/* Left: Request Allowlisted Remediation & Queue */}
        <div className="card">
          <div className="card-header">
            <h2 className="card-title">
              <Wrench size={17} /> Safe Allowlisted Remediation Engine
            </h2>
            <button type="button" className="btn btn-secondary btn-sm" onClick={() => void loadAll()}>
              <RefreshCw size={13} /> Refresh
            </button>
          </div>

          {error && <div className="error-banner" style={{ marginBottom: 10 }}>{error}</div>}
          {msg && (
            <div className="event-row" style={{ marginBottom: 10, borderColor: 'rgba(52, 211, 153, 0.45)', color: '#6ee7b7' }}>
              {msg}
            </div>
          )}

          {canMutate && (
            <form onSubmit={handleRequest} style={{ display: 'flex', flexDirection: 'column', gap: 8, marginBottom: 14 }}>
              <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(170px, 1fr))', gap: 8 }}>
                <div className="field">
                  <label>Allowlisted Action</label>
                  <select className="select" value={actionType} onChange={(e) => setActionType(e.target.value as RemediationActionType)}>
                    {catalog.map((item) => (
                      <option key={item.actionType} value={item.actionType}>
                        {item.displayName} {item.riskyByDefault ? '(Approval)' : '(Low-Risk)'}
                      </option>
                    ))}
                  </select>
                </div>
                <div className="field">
                  <label>Target Service</label>
                  <select className="select" value={serviceId} onChange={(e) => setServiceId(e.target.value)} required>
                    {services.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                  </select>
                </div>
                <div className="field">
                  <label>Component</label>
                  <select className="select" value={targetComponent} onChange={(e) => setTargetComponent(e.target.value)}>
                    <option value="payment-service">payment-service</option>
                    <option value="order-service">order-service</option>
                    <option value="inventory-service">inventory-service</option>
                    <option value="database">database</option>
                    <option value="background-worker">background-worker</option>
                  </select>
                </div>
                <div className="field">
                  <label>Linked Incident (optional)</label>
                  <select className="select" value={incidentId} onChange={(e) => setIncidentId(e.target.value)}>
                    <option value="">None (Standalone)</option>
                    {incidents.map((i) => <option key={i.id} value={i.id}>[{i.status}] {i.title}</option>)}
                  </select>
                </div>
                <div className="field">
                  <label>Runbook (optional)</label>
                  <select className="select" value={runbookId} onChange={(e) => setRunbookId(e.target.value)}>
                    <option value="">Direct allowlisted action</option>
                    {runbooks.map((r) => <option key={r.id} value={r.id}>{r.title}</option>)}
                  </select>
                </div>
                {actionType === 'SCALE_DEMO_WORKER' && (
                  <div className="field">
                    <label>Target Replicas (1–10)</label>
                    <input type="number" min={1} max={10} className="input" value={replicas} onChange={(e) => setReplicas(Number(e.target.value))} />
                  </div>
                )}
                {actionType === 'SIMULATED_ROLLBACK' && (
                  <div className="field">
                    <label>Target Release Tag</label>
                    <input className="input" value={releaseTag} onChange={(e) => setReleaseTag(e.target.value)} />
                  </div>
                )}
                {actionType === 'CLEAR_CONTROLLED_TEST_QUEUE' && (
                  <div className="field">
                    <label>Max Queue Drain (1–500)</label>
                    <input type="number" min={1} max={500} className="input" value={maxItems} onChange={(e) => setMaxItems(Number(e.target.value))} />
                  </div>
                )}
                <div className="field">
                  <label>Timeout (sec, 5–120)</label>
                  <input type="number" min={5} max={120} className="input" value={timeoutSec} onChange={(e) => setTimeoutSec(Number(e.target.value))} />
                </div>
                <div className="field">
                  <label>Safe Retries (0–3)</label>
                  <input type="number" min={0} max={3} className="input" value={maxRetries} onChange={(e) => setMaxRetries(Number(e.target.value))} />
                </div>
              </div>
              <input
                className="input"
                placeholder="Optional isolated target base URL (e.g. http://127.0.0.1:8095)"
                value={targetBaseUrl}
                onChange={(e) => setTargetBaseUrl(e.target.value)}
              />
              {selectedCatalogItem && (
                <div className="muted" style={{ fontSize: 12 }}>
                  {selectedCatalogItem.description} · Rollback: {selectedCatalogItem.rollbackSupported ? 'Supported' : 'N/A'} · Safe Retry: {selectedCatalogItem.safeToRetry ? 'Yes' : 'Single-attempt'}
                </div>
              )}
              <button type="submit" className="btn btn-sm" disabled={busy === 'request'}>
                <ShieldAlert size={14} /> Request Safe Remediation
              </button>
            </form>
          )}

          {/* Executions List */}
          <div className="list" style={{ maxHeight: 280, overflowY: 'auto' }}>
            {executions.length === 0 ? (
              <div className="muted">No remediation actions requested yet.</div>
            ) : (
              executions.map((ex) => (
                <button
                  key={ex.id}
                  type="button"
                  className="event-row"
                  onClick={() => setSelectedId(ex.id)}
                  style={{
                    width: '100%',
                    textAlign: 'left',
                    cursor: 'pointer',
                    borderColor: selected?.id === ex.id ? 'var(--accent)' : 'var(--border)',
                  }}
                >
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 6, marginBottom: 4 }}>
                    <strong>{ex.actionType} · {ex.serviceName}</strong>
                    <span className="badge" style={statusStyle(ex.status)}>{ex.status}</span>
                  </div>
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', fontSize: 12 }}>
                    <span className="pill">{ex.targetComponent}</span>
                    <span className="pill">Attempts {ex.attemptCount}</span>
                    <span className="pill">Recovery: {ex.recoveryVerified ? 'VERIFIED' : 'UNVERIFIED'}</span>
                    <span className="muted">{formatTime(ex.createdAt)}</span>
                  </div>
                </button>
              ))
            )}
          </div>
        </div>

        {/* Right: Approval Workflow, Before/After Health Verification, Rollback & Audit Trail */}
        <div className="card">
          {!selected ? (
            <div className="muted">Select a remediation execution to inspect approvals, health verification, rollback options, and audit logs.</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 8, flexWrap: 'wrap' }}>
                <div>
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 6 }}>
                    <span className="badge" style={statusStyle(selected.status)}>{selected.status}</span>
                    <span className="pill">Cmd: {selected.commandSucceeded ? 'OK' : 'NO'}</span>
                    <span className="pill" style={{ color: selected.recoveryVerified ? '#34d399' : '#fbbf24' }}>
                      Health Recovery: {selected.recoveryVerified ? 'VERIFIED' : 'NOT VERIFIED'}
                    </span>
                    {selected.rollbackExecuted && <span className="pill">Rolled Back</span>}
                  </div>
                  <h2 className="card-title">
                    <Activity size={16} /> {selected.actionType} on {selected.serviceName} ({selected.targetComponent})
                  </h2>
                </div>
              </div>

              <div className="event-row" style={{ fontSize: 12 }}>
                <div><strong>Authorized Actor:</strong> {selected.requestedByEmail ?? 'unknown'}</div>
                {selected.approvedByEmail && (
                  <div><strong>Reviewed By:</strong> {selected.approvedByEmail} at {formatTime(selected.approvedAt)} ({selected.approvalComment ?? 'approved'})</div>
                )}
                <div><strong>Parameters:</strong> <code>{JSON.stringify(selected.inputParameters)}</code></div>
                {selected.durationMs != null && <div><strong>Duration:</strong> {selected.durationMs}ms · Attempts: {selected.attemptCount}/{1 + selected.maxRetries}</div>}
              </div>

              {/* Approval / Execute / Cancel / Rollback Controls */}
              <div className="event-row" style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                {selected.status === 'PENDING_APPROVAL' && (
                  canAdmin ? (
                    <>
                      <input
                        className="input"
                        placeholder="Approval / rejection comment..."
                        value={approvalComment}
                        onChange={(e) => setApprovalComment(e.target.value)}
                      />
                      <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                        <button
                          type="button"
                          className="btn btn-success btn-sm"
                          disabled={busy === 'action'}
                          onClick={() => void handleAction(
                            () => api.approveRemediation(token, selected.id, { comment: approvalComment, executeAfterApproval: true }),
                            'Approved & executed remediation.'
                          )}
                        >
                          <CheckCircle2 size={14} /> Approve & Execute
                        </button>
                        <button
                          type="button"
                          className="btn btn-danger btn-sm"
                          disabled={busy === 'action'}
                          onClick={() => void handleAction(
                            () => api.rejectRemediation(token, selected.id, approvalComment),
                            'Rejected remediation request.'
                          )}
                        >
                          <XCircle size={14} /> Reject
                        </button>
                      </div>
                    </>
                  ) : (
                    <div className="muted" style={{ fontSize: 12 }}>
                      Awaiting Owner or Admin approval before execution is permitted.
                    </div>
                  )
                )}

                {selected.status === 'APPROVED' && canMutate && (
                  <button
                    type="button"
                    className="btn btn-sm"
                    disabled={busy === 'action'}
                    onClick={() => void handleAction(() => api.executeRemediation(token, selected.id), 'Execution started.')}
                  >
                    <Play size={14} /> Execute Approved Remediation
                  </button>
                )}

                {selected.status === 'RUNNING' && canMutate && (
                  <button
                    type="button"
                    className="btn btn-danger btn-sm"
                    disabled={busy === 'action'}
                    onClick={() => void handleAction(() => api.cancelRemediation(token, selected.id), 'Cancellation requested.')}
                  >
                    <Square size={13} /> Cancel Active Remediation
                  </button>
                )}

                {(selected.status === 'COMPLETED' || selected.status === 'FAILED') &&
                  selected.rollbackSupported &&
                  !selected.rollbackExecuted &&
                  canMutate && (
                    <button
                      type="button"
                      className="btn btn-secondary btn-sm"
                      disabled={busy === 'action'}
                      onClick={() => void handleAction(() => api.rollbackRemediation(token, selected.id), 'Rollback completed.')}
                    >
                      <RotateCcw size={13} /> Rollback Action State
                    </button>
                  )}
              </div>

              {/* Before vs After Health Verification */}
              <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(190px, 1fr))', gap: 8 }}>
                {[
                  { label: 'Before Action Health', snap: selected.beforeHealth },
                  { label: 'After Action Verification', snap: selected.afterHealth },
                ].map(({ label, snap }) => (
                  <div key={label} style={{ padding: 10, borderRadius: 8, background: 'var(--panel-inner)', border: '1px solid var(--border)', fontSize: 12 }}>
                    <div style={{ fontWeight: 600, marginBottom: 4 }}>{label}</div>
                    {!snap ? (
                      <div className="muted">Not captured yet</div>
                    ) : (
                      <>
                        <div>Health: HTTP {snap.healthHttpStatus} ({snap.healthy ? 'HEALTHY' : 'DEGRADED'})</div>
                        <div>Error Rate: {snap.errorRatePct}% | Latency: {snap.avgLatencyMs}ms</div>
                        <div>DB Pool: {snap.dbPoolUsagePct}% | Queue: {snap.queueDepth}</div>
                        <div>Active Faults: {snap.activeFaults.length === 0 ? 'none' : snap.activeFaults.join(', ')}</div>
                      </>
                    )}
                  </div>
                ))}
              </div>

              {selected.resultSummary && (
                <div className="event-row" style={{ fontSize: 12 }}>
                  <strong>Result:</strong> {selected.resultSummary}
                </div>
              )}
              {selected.errorMessage && <div className="error-banner">{selected.errorMessage}</div>}

              {/* Execution Logs */}
              <div className="event-row">
                <div style={{ fontSize: 12, fontWeight: 600, marginBottom: 6 }}>Execution Audit Logs</div>
                <div style={{ maxHeight: 160, overflowY: 'auto', display: 'flex', flexDirection: 'column', gap: 4, fontSize: 11 }}>
                  {selected.executionLogs.map((l, idx) => (
                    <div key={idx} style={{ display: 'flex', gap: 8 }}>
                      <span className="muted">{formatTime(l.timestamp)}</span>
                      <span className="pill" style={{ padding: '1px 6px' }}>{l.phase}</span>
                      <span>{l.message}</span>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          )}
        </div>
      </section>
    </div>
  );
};
