import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Activity,
  CheckCircle2,
  Copy,
  Edit3,
  FlaskConical,
  History,
  Play,
  Plus,
  RefreshCw,
  ShieldCheck,
  Square,
  Trash2,
} from 'lucide-react';
import { api } from '../api';
import type {
  ExperimentExecutionView,
  ExperimentFailureType,
  FailureScenarioView,
  IncidentView,
  RegressionSuiteSummaryView,
  ScenarioStatus,
  ServiceView,
} from '../types';

interface RegressionPanelProps {
  token: string;
  services: ServiceView[];
  incidents: IncidentView[];
  canMutate: boolean;
  initialFocus?: 'scenarios' | 'executions';
  preselectedScenarioId?: string | null;
  onScenarioConsumed?: () => void;
}

const ISOLATED_ENVS = ['STAGING', 'SANDBOX', 'DEMO', 'DEVELOPMENT'] as const;
const FAILURE_TYPES: { value: ExperimentFailureType; label: string }[] = [
  { value: 'PAYMENT_TIMEOUT', label: 'Payment Timeout' },
  { value: 'DB_POOL_STRESS', label: 'DB Pool Stress' },
  { value: 'HTTP_FAILURE', label: 'HTTP 500 Failure' },
  { value: 'SERVICE_LATENCY', label: 'Service Latency' },
  { value: 'QUEUE_BACKLOG', label: 'Queue Backlog' },
];

function formatTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  return new Date(iso).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
}

function statusBadgeStyle(status: ScenarioStatus): React.CSSProperties {
  switch (status) {
    case 'VERIFIED':
      return { background: 'rgba(16, 185, 129, 0.16)', color: '#34d399', border: '1px solid rgba(52, 211, 153, 0.35)' };
    case 'APPROVED':
      return { background: 'rgba(59, 130, 246, 0.16)', color: '#60a5fa', border: '1px solid rgba(96, 165, 250, 0.35)' };
    case 'ARCHIVED':
      return { background: 'rgba(148, 163, 184, 0.12)', color: '#94a3b8', border: '1px solid rgba(148, 163, 184, 0.25)' };
    default:
      return { background: 'rgba(245, 158, 11, 0.16)', color: '#fbbf24', border: '1px solid rgba(251, 191, 36, 0.35)' };
  }
}

export const RegressionPanel: React.FC<RegressionPanelProps> = ({
  token,
  services,
  incidents,
  canMutate,
  initialFocus = 'scenarios',
  preselectedScenarioId,
  onScenarioConsumed,
}) => {
  const [summary, setSummary] = useState<RegressionSuiteSummaryView | null>(null);
  const [scenarios, setScenarios] = useState<FailureScenarioView[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [executions, setExecutions] = useState<ExperimentExecutionView[]>([]);
  const [activeExecution, setActiveExecution] = useState<ExperimentExecutionView | null>(null);

  const [verifiedOnly, setVerifiedOnly] = useState(false);
  const [typeFilter, setTypeFilter] = useState<ExperimentFailureType | 'ALL'>('ALL');
  const [serviceFilter, setServiceFilter] = useState<string>('ALL');
  const [statusFilter, setStatusFilter] = useState<ScenarioStatus | 'ALL'>('ALL');

  const [loading, setLoading] = useState(false);
  const [busyAction, setBusyAction] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [feedbackMsg, setFeedbackMsg] = useState<string | null>(null);

  // Generate from resolved incident state
  const resolvedIncidents = useMemo(
    () => incidents.filter((i) => i.status === 'RESOLVED' && i.serviceId),
    [incidents]
  );
  const [genIncidentId, setGenIncidentId] = useState<string>('');
  const [genEnv, setGenEnv] = useState<string>('STAGING');
  const [genType, setGenType] = useState<string>('AUTO');

  // Review & execute inputs
  const [reviewComment, setReviewComment] = useState('Verified preconditions, bounds, and cleanup criteria');
  const [targetBaseUrlOverride, setTargetBaseUrlOverride] = useState('');

  // Editor state
  const [editing, setEditing] = useState(false);
  const [editTitle, setEditTitle] = useState('');
  const [editDescription, setEditDescription] = useState('');
  const [editEnv, setEditEnv] = useState('STAGING');
  const [editType, setEditType] = useState<ExperimentFailureType>('PAYMENT_TIMEOUT');
  const [editComponent, setEditComponent] = useState('payment-service');
  const [editLatencyMs, setEditLatencyMs] = useState(650);
  const [editHttp500Rate, setEditHttp500Rate] = useState(0.75);
  const [editDurationSec, setEditDurationSec] = useState(2);
  const [editProbeCount, setEditProbeCount] = useState(4);
  const [editTimeoutSec, setEditTimeoutSec] = useState(30);
  const [editExpectedSys, setEditExpectedSys] = useState('');
  const [editExpectedRec, setEditExpectedRec] = useState('');
  const [editCleanup, setEditCleanup] = useState('');
  const [editChangeSummary, setEditChangeSummary] = useState('');

  // Clone / Reuse modal state
  const [cloning, setCloning] = useState(false);
  const [cloneServiceId, setCloneServiceId] = useState('');
  const [cloneEnv, setCloneEnv] = useState('SANDBOX');
  const [cloneTitle, setCloneTitle] = useState('');

  // Manual creation toggle
  const [showCreate, setShowCreate] = useState(false);
  const [newServiceId, setNewServiceId] = useState('');
  const [newTitle, setNewTitle] = useState('');
  const [newType, setNewType] = useState<ExperimentFailureType>('SERVICE_LATENCY');
  const [newEnv, setNewEnv] = useState('STAGING');

  const selectedScenario = useMemo(
    () => scenarios.find((s) => s.id === selectedId) ?? scenarios[0] ?? null,
    [scenarios, selectedId]
  );

  const loadAll = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [sum, list] = await Promise.all([
        api.getRegressionSummary(token),
        api.listRegressionScenarios(token, {
          verifiedOnly,
          serviceId: serviceFilter !== 'ALL' ? serviceFilter : undefined,
          failureType: typeFilter !== 'ALL' ? typeFilter : undefined,
          status: !verifiedOnly && statusFilter !== 'ALL' ? statusFilter : undefined,
        }),
      ]);
      setSummary(sum);
      setScenarios(list);
      if (preselectedScenarioId && list.some((s) => s.id === preselectedScenarioId)) {
        setSelectedId(preselectedScenarioId);
        onScenarioConsumed?.();
      } else if (!selectedId && list.length > 0) {
        setSelectedId(list[0].id);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load regression suite');
    } finally {
      setLoading(false);
    }
  }, [token, verifiedOnly, serviceFilter, typeFilter, statusFilter, preselectedScenarioId, onScenarioConsumed, selectedId]);

  const loadExecutions = useCallback(async (scenarioId: string) => {
    try {
      const list = await api.listRegressionExecutions(token, scenarioId, 15);
      setExecutions(list);
      if (list.length > 0) {
        setActiveExecution((prev) => {
          if (prev && prev.scenarioId === scenarioId) {
            return list.find((e) => e.id === prev.id) ?? list[0];
          }
          return list[0];
        });
      } else {
        setActiveExecution(null);
      }
    } catch {
      // non-fatal
    }
  }, [token]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  useEffect(() => {
    if (resolvedIncidents.length > 0 && !genIncidentId) {
      setGenIncidentId(resolvedIncidents[0].id);
    }
    if (services.length > 0 && !newServiceId) {
      setNewServiceId(services[0].id);
    }
  }, [resolvedIncidents, genIncidentId, services, newServiceId]);

  useEffect(() => {
    if (selectedScenario) {
      void loadExecutions(selectedScenario.id);
    } else {
      setExecutions([]);
      setActiveExecution(null);
    }
  }, [selectedScenario?.id, loadExecutions]);

  // Live execution status polling while RUNNING or PENDING
  useEffect(() => {
    if (!activeExecution) return;
    if (activeExecution.status !== 'RUNNING' && activeExecution.status !== 'PENDING') return;

    const timer = window.setInterval(() => {
      void api.getRegressionExecution(token, activeExecution.id).then((updated) => {
        setActiveExecution(updated);
        setExecutions((prev) => prev.map((e) => (e.id === updated.id ? updated : e)));
        if (updated.status !== 'RUNNING' && updated.status !== 'PENDING') {
          void loadAll();
        }
      });
    }, 750);

    return () => window.clearInterval(timer);
  }, [activeExecution, token, loadAll]);

  const openEditorForSelected = () => {
    if (!selectedScenario?.currentVersion) return;
    const v = selectedScenario.currentVersion;
    setEditTitle(v.title);
    setEditDescription(v.description ?? '');
    setEditEnv(v.targetEnvironment);
    setEditType(v.failureType);
    setEditComponent(v.faultParameters.targetComponent || 'order-service');
    setEditLatencyMs(v.faultParameters.latencyMs ?? 650);
    setEditHttp500Rate(v.faultParameters.http500Rate ?? 0.75);
    setEditDurationSec(v.faultParameters.faultDurationSeconds ?? 2);
    setEditProbeCount(v.faultParameters.probeRequests ?? 4);
    setEditTimeoutSec(v.timeoutSeconds);
    setEditExpectedSys(v.expectedSystemBehaviour);
    setEditExpectedRec(v.expectedRecoveryBehaviour);
    setEditCleanup(v.cleanupProcedure);
    setEditChangeSummary('');
    setEditing(true);
  };

  const handleGenerate = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!genIncidentId) return;
    setBusyAction('generate');
    setError(null);
    setFeedbackMsg(null);
    try {
      const created = await api.generateScenarioFromIncident(token, genIncidentId, {
        targetEnvironment: genEnv,
        failureTypeOverride: genType === 'AUTO' ? null : (genType as ExperimentFailureType),
      });
      setSelectedId(created.id);
      setFeedbackMsg(`Generated candidate scenario "${created.title}" (v${created.latestVersion}) from resolved incident.`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to generate scenario');
    } finally {
      setBusyAction(null);
    }
  };

  const handleCreateManual = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newServiceId || !newTitle.trim()) return;
    setBusyAction('create');
    setError(null);
    try {
      const created = await api.createRegressionScenario(token, {
        targetServiceId: newServiceId,
        title: newTitle.trim(),
        failureType: newType,
        targetEnvironment: newEnv,
        expectedSystemBehaviour: `Target service reproduces ${newType} fault within bounded parameters.`,
        expectedRecoveryBehaviour: 'Target service recovers cleanly to healthy state after allowlisted reset.',
        timeoutSeconds: 30,
      });
      setShowCreate(false);
      setNewTitle('');
      setSelectedId(created.id);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create scenario');
    } finally {
      setBusyAction(null);
    }
  };

  const handleSaveEdit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedScenario?.currentVersion) return;
    setBusyAction('save');
    setError(null);
    try {
      const v = selectedScenario.currentVersion;
      const updated = await api.updateRegressionScenario(token, selectedScenario.id, {
        title: editTitle.trim(),
        description: editDescription.trim() || undefined,
        failureType: editType,
        targetEnvironment: editEnv,
        faultParameters: {
          latencyMs: editType === 'SERVICE_LATENCY' ? editLatencyMs : null,
          http500Rate: editType === 'HTTP_FAILURE' ? editHttp500Rate : null,
          paymentTimeout: editType === 'PAYMENT_TIMEOUT' ? true : null,
          dbPoolExhaustion: editType === 'DB_POOL_STRESS' ? true : null,
          queueBacklog: editType === 'QUEUE_BACKLOG' ? true : null,
          faultDurationSeconds: editDurationSec,
          probeRequests: editProbeCount,
          targetComponent: editComponent,
        },
        expectedSystemBehaviour: editExpectedSys.trim(),
        expectedRecoveryBehaviour: editExpectedRec.trim(),
        resourceLimits: v.resourceLimits,
        timeoutSeconds: editTimeoutSec,
        cleanupProcedure: editCleanup.trim(),
        verificationCriteria: v.verificationCriteria,
        changeSummary: editChangeSummary.trim() || undefined,
      });
      setEditing(false);
      setFeedbackMsg(`Saved new version v${updated.latestVersion}. Review and approve before execution.`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save scenario version');
    } finally {
      setBusyAction(null);
    }
  };

  const handleApprove = async () => {
    if (!selectedScenario) return;
    setBusyAction('approve');
    setError(null);
    try {
      const updated = await api.approveRegressionScenario(token, selectedScenario.id, reviewComment);
      setFeedbackMsg(`Approved scenario v${updated.latestVersion} for isolated execution.`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Approval failed');
    } finally {
      setBusyAction(null);
    }
  };

  const handleArchive = async () => {
    if (!selectedScenario) return;
    setBusyAction('archive');
    setError(null);
    try {
      await api.archiveRegressionScenario(token, selectedScenario.id);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Archive failed');
    } finally {
      setBusyAction(null);
    }
  };

  const handleExecute = async () => {
    if (!selectedScenario) return;
    setBusyAction('execute');
    setError(null);
    setFeedbackMsg(null);
    try {
      const exec = await api.executeRegressionScenario(token, selectedScenario.id, {
        executionTargetBaseUrl: targetBaseUrlOverride.trim() || null,
      });
      setActiveExecution(exec);
      setExecutions((prev) => [exec, ...prev]);
      setFeedbackMsg(`Started isolated experiment ${exec.id.slice(0, 8)} against ${exec.targetBaseUrl}`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to execute scenario');
    } finally {
      setBusyAction(null);
    }
  };

  const handleCancel = async (execId: string) => {
    setBusyAction('cancel');
    setError(null);
    try {
      const updated = await api.cancelRegressionExecution(token, execId);
      setActiveExecution(updated);
      setFeedbackMsg('Cancellation requested — guaranteed fault cleanup is running.');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to cancel execution');
    } finally {
      setBusyAction(null);
    }
  };

  const handleCloneSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedScenario) return;
    setBusyAction('clone');
    setError(null);
    try {
      const cloned = await api.cloneRegressionScenario(token, selectedScenario.id, {
        targetServiceId: cloneServiceId || selectedScenario.targetServiceId,
        targetEnvironment: cloneEnv,
        title: cloneTitle.trim() || undefined,
      });
      setCloning(false);
      setSelectedId(cloned.id);
      setFeedbackMsg(`Cloned scenario into reusable candidate "${cloned.title}".`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Clone failed');
    } finally {
      setBusyAction(null);
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      {/* Summary KPI strip */}
      {initialFocus === 'executions' && (
        <div className="event-row" style={{ borderColor: 'rgba(79, 93, 255, 0.45)' }}>
          <strong>Isolated Experiment Execution Console</strong> — Select any approved or verified scenario below to run an isolated staging fault injection, cancel active runs, inspect live step logs, and compare <code>Before → During → After</code> metrics.
        </div>
      )}
      <div className="kpi-grid">
        <div className="kpi-card">
          <div className="kpi-label">Scenario Library</div>
          <div className="kpi-value">{summary?.totalScenarios ?? scenarios.length}</div>
          <div className="muted">{summary?.candidateCount ?? 0} awaiting review</div>
        </div>
        <div className="kpi-card">
          <div className="kpi-label">Verified Regression Suite</div>
          <div className="kpi-value" style={{ color: '#34d399' }}>{summary?.verifiedCount ?? 0}</div>
          <div className="muted">Execution-verified criteria</div>
        </div>
        <div className="kpi-card">
          <div className="kpi-label">Experiments Passed</div>
          <div className="kpi-value">
            {summary?.passedExecutions ?? 0} / {summary?.totalExecutions ?? 0}
          </div>
          <div className="muted">Isolated safety runs</div>
        </div>
        <div className="kpi-card">
          <div className="kpi-label">Protected Services</div>
          <div className="kpi-value">{summary?.coveredServiceCount ?? 0}</div>
          <div className="muted">With verified regression suites</div>
        </div>
      </div>

      {/* Generate from Resolved Incident Bar */}
      {canMutate && (
        <div className="card">
          <div className="card-header">
            <h2 className="card-title">
              <FlaskConical size={17} /> Incident-to-Regression Generator (Resolved Incidents)
            </h2>
            <div style={{ display: 'flex', gap: 8 }}>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                onClick={() => setShowCreate((v) => !v)}
              >
                <Plus size={14} /> Manual Scenario
              </button>
              <button type="button" className="btn btn-secondary btn-sm" onClick={() => void loadAll()}>
                <RefreshCw size={14} /> Refresh
              </button>
            </div>
          </div>

          {error && <div className="error-banner" style={{ marginBottom: 10 }}>{error}</div>}
          {feedbackMsg && (
            <div
              className="event-row"
              style={{
                marginBottom: 10,
                borderColor: 'rgba(52, 211, 153, 0.45)',
                color: '#6ee7b7',
              }}
            >
              {feedbackMsg}
            </div>
          )}

          {resolvedIncidents.length === 0 ? (
            <div className="muted">
              No resolved service-linked incidents yet. Resolve an incident first to extract its failure signature into a regression scenario, or click Manual Scenario.
            </div>
          ) : (
            <form onSubmit={handleGenerate} className="inline-form" style={{ flexWrap: 'wrap' }}>
              <select
                className="select"
                style={{ minWidth: 260, flex: 2 }}
                value={genIncidentId}
                onChange={(e) => setGenIncidentId(e.target.value)}
              >
                {resolvedIncidents.map((inc) => (
                  <option key={inc.id} value={inc.id}>
                    [RESOLVED] {inc.serviceName} — {inc.title}
                  </option>
                ))}
              </select>
              <select
                className="select"
                style={{ width: 170 }}
                value={genType}
                onChange={(e) => setGenType(e.target.value)}
              >
                <option value="AUTO">Auto-Infer Failure</option>
                {FAILURE_TYPES.map((ft) => (
                  <option key={ft.value} value={ft.value}>{ft.label}</option>
                ))}
              </select>
              <select
                className="select"
                style={{ width: 150 }}
                value={genEnv}
                onChange={(e) => setGenEnv(e.target.value)}
              >
                {ISOLATED_ENVS.map((env) => (
                  <option key={env} value={env}>{env}</option>
                ))}
              </select>
              <button type="submit" className="btn btn-sm" disabled={busyAction === 'generate'}>
                <FlaskConical size={14} /> Generate Candidate Scenario
              </button>
            </form>
          )}

          {showCreate && (
            <form
              onSubmit={handleCreateManual}
              style={{ marginTop: 12, paddingTop: 12, borderTop: '1px solid var(--border)', display: 'flex', gap: 8, flexWrap: 'wrap' }}
            >
              <select className="select" style={{ width: 200 }} value={newServiceId} onChange={(e) => setNewServiceId(e.target.value)}>
                {services.map((s) => (
                  <option key={s.id} value={s.id}>{s.name}</option>
                ))}
              </select>
              <input
                className="input"
                style={{ flex: 2, minWidth: 220 }}
                placeholder="Scenario title (e.g. Payment timeout pool stress guard)"
                value={newTitle}
                onChange={(e) => setNewTitle(e.target.value)}
                required
              />
              <select className="select" style={{ width: 170 }} value={newType} onChange={(e) => setNewType(e.target.value as ExperimentFailureType)}>
                {FAILURE_TYPES.map((ft) => (
                  <option key={ft.value} value={ft.value}>{ft.label}</option>
                ))}
              </select>
              <select className="select" style={{ width: 140 }} value={newEnv} onChange={(e) => setNewEnv(e.target.value)}>
                {ISOLATED_ENVS.map((env) => (
                  <option key={env} value={env}>{env}</option>
                ))}
              </select>
              <button type="submit" className="btn btn-sm" disabled={busyAction === 'create'}>
                Create Draft
              </button>
            </form>
          )}
        </div>
      )}

      {/* Split Workspace: Library List vs Scenario Inspector & Experiment Console */}
      <section className="workspace-grid">
        {/* Left: Scenario Library & Verified Regression Suite */}
        <div className="card">
          <div className="card-header">
            <h2 className="card-title">
              <ShieldCheck size={17} /> {verifiedOnly ? 'Verified Regression Suite' : 'Failure Scenario Library'} ({scenarios.length})
            </h2>
            <div style={{ display: 'flex', gap: 6 }}>
              <button
                type="button"
                className={`btn btn-sm ${!verifiedOnly ? '' : 'btn-secondary'}`}
                onClick={() => setVerifiedOnly(false)}
              >
                All Scenarios
              </button>
              <button
                type="button"
                className={`btn btn-sm ${verifiedOnly ? 'btn-success' : 'btn-secondary'}`}
                onClick={() => setVerifiedOnly(true)}
              >
                <CheckCircle2 size={13} /> Verified Suite
              </button>
            </div>
          </div>

          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 12 }}>
            <select className="select" style={{ width: 'auto' }} value={typeFilter} onChange={(e) => setTypeFilter(e.target.value as ExperimentFailureType | 'ALL')}>
              <option value="ALL">All Failure Types</option>
              {FAILURE_TYPES.map((ft) => (
                <option key={ft.value} value={ft.value}>{ft.label}</option>
              ))}
            </select>
            <select className="select" style={{ width: 'auto' }} value={serviceFilter} onChange={(e) => setServiceFilter(e.target.value)}>
              <option value="ALL">All Services</option>
              {services.map((s) => (
                <option key={s.id} value={s.id}>{s.name}</option>
              ))}
            </select>
            {!verifiedOnly && (
              <select className="select" style={{ width: 'auto' }} value={statusFilter} onChange={(e) => setStatusFilter(e.target.value as ScenarioStatus | 'ALL')}>
                <option value="ALL">All Statuses</option>
                <option value="CANDIDATE">CANDIDATE</option>
                <option value="APPROVED">APPROVED</option>
                <option value="VERIFIED">VERIFIED</option>
                <option value="ARCHIVED">ARCHIVED</option>
              </select>
            )}
          </div>

          {loading && scenarios.length === 0 ? (
            <div className="muted">Loading scenarios...</div>
          ) : scenarios.length === 0 ? (
            <div className="muted">
              {verifiedOnly
                ? 'No verified regression scenarios yet. Approve and successfully run a scenario against an isolated target to add it to the verified suite.'
                : 'No failure scenarios match the current filter.'}
            </div>
          ) : (
            <div className="list">
              {scenarios.map((s) => (
                <button
                  key={s.id}
                  type="button"
                  className="event-row"
                  onClick={() => {
                    setSelectedId(s.id);
                    setEditing(false);
                    setCloning(false);
                  }}
                  style={{
                    textAlign: 'left',
                    width: '100%',
                    cursor: 'pointer',
                    borderColor: selectedScenario?.id === s.id ? 'var(--accent)' : 'var(--border)',
                  }}
                >
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, marginBottom: 4 }}>
                    <span style={{ fontWeight: 600 }}>{s.title}</span>
                    <span className="badge" style={statusBadgeStyle(s.status)}>{s.status}</span>
                  </div>
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', fontSize: 12 }}>
                    <span className="pill">{s.targetServiceName}</span>
                    <span className="pill">{s.failureType}</span>
                    <span className="pill">{s.targetEnvironment}</span>
                    <span className="pill">v{s.latestVersion}</span>
                    {s.verifiedVersion && <span className="pill" style={{ color: '#34d399' }}>Verified v{s.verifiedVersion}</span>}
                    {s.reuseCount > 0 && <span className="pill">Reused ×{s.reuseCount}</span>}
                  </div>
                </button>
              ))}
            </div>
          )}
        </div>

        {/* Right: Scenario Inspector, Editor, Review/Approval & Live Execution Console */}
        <div className="card">
          {!selectedScenario ? (
            <div className="muted">Select a failure scenario from the library to review, edit, approve, or run isolated regression experiments.</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
              {/* Header & Lifecycle Actions */}
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 10, flexWrap: 'wrap' }}>
                <div>
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 6 }}>
                    <span className="badge" style={statusBadgeStyle(selectedScenario.status)}>{selectedScenario.status}</span>
                    <span className="pill">{selectedScenario.failureType}</span>
                    <span className="pill">Env: {selectedScenario.targetEnvironment}</span>
                    <span className="pill">v{selectedScenario.latestVersion}</span>
                    {selectedScenario.sourceIncidentId && (
                      <span className="pill">Source Incident: {selectedScenario.sourceIncidentId.slice(0, 8)}</span>
                    )}
                  </div>
                  <h2 className="card-title">{selectedScenario.title}</h2>
                </div>

                {canMutate && (
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                    {selectedScenario.status !== 'ARCHIVED' && (
                      <button type="button" className="btn btn-secondary btn-sm" onClick={openEditorForSelected}>
                        <Edit3 size={13} /> Edit (New Version)
                      </button>
                    )}
                    <button
                      type="button"
                      className="btn btn-secondary btn-sm"
                      onClick={() => {
                        setCloneServiceId(selectedScenario.targetServiceId);
                        setCloneEnv(selectedScenario.targetEnvironment);
                        setCloneTitle(`[Reuse] ${selectedScenario.title}`);
                        setCloning((v) => !v);
                      }}
                    >
                      <Copy size={13} /> Clone / Reuse
                    </button>
                    {selectedScenario.status !== 'ARCHIVED' && (
                      <button type="button" className="btn btn-danger btn-sm" onClick={() => void handleArchive()}>
                        <Trash2 size={13} /> Archive
                      </button>
                    )}
                  </div>
                )}
              </div>

              {/* Clone Form */}
              {cloning && (
                <form onSubmit={handleCloneSubmit} className="event-row" style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                  <strong>Clone Scenario for Reuse</strong>
                  <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                    <select className="select" style={{ flex: 1 }} value={cloneServiceId} onChange={(e) => setCloneServiceId(e.target.value)}>
                      {services.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                    </select>
                    <select className="select" style={{ width: 140 }} value={cloneEnv} onChange={(e) => setCloneEnv(e.target.value)}>
                      {ISOLATED_ENVS.map((env) => <option key={env} value={env}>{env}</option>)}
                    </select>
                    <input className="input" style={{ flex: 2 }} value={cloneTitle} onChange={(e) => setCloneTitle(e.target.value)} />
                    <button type="submit" className="btn btn-sm" disabled={busyAction === 'clone'}>Confirm Clone</button>
                  </div>
                </form>
              )}

              {/* Scenario Editor (creates new version) */}
              {editing && (
                <form onSubmit={handleSaveEdit} className="event-row" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                  <strong>Edit Scenario (Creates Immutable Version v{selectedScenario.latestVersion + 1})</strong>
                  <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: 8 }}>
                    <div className="field">
                      <label>Title</label>
                      <input className="input" value={editTitle} onChange={(e) => setEditTitle(e.target.value)} required />
                    </div>
                    <div className="field">
                      <label>Failure Type (Allowlisted)</label>
                      <select className="select" value={editType} onChange={(e) => setEditType(e.target.value as ExperimentFailureType)}>
                        {FAILURE_TYPES.map((ft) => <option key={ft.value} value={ft.value}>{ft.label}</option>)}
                      </select>
                    </div>
                    <div className="field">
                      <label>Isolated Environment</label>
                      <select className="select" value={editEnv} onChange={(e) => setEditEnv(e.target.value)}>
                        {ISOLATED_ENVS.map((env) => <option key={env} value={env}>{env}</option>)}
                      </select>
                    </div>
                    <div className="field">
                      <label>Target Component</label>
                      <input className="input" value={editComponent} onChange={(e) => setEditComponent(e.target.value)} />
                    </div>
                    {editType === 'SERVICE_LATENCY' && (
                      <div className="field">
                        <label>Latency Injected (ms)</label>
                        <input type="number" className="input" min={50} max={10000} value={editLatencyMs} onChange={(e) => setEditLatencyMs(Number(e.target.value))} />
                      </div>
                    )}
                    {editType === 'HTTP_FAILURE' && (
                      <div className="field">
                        <label>HTTP 500 Rate (0.05 - 1.0)</label>
                        <input type="number" step="0.05" min={0.05} max={1} className="input" value={editHttp500Rate} onChange={(e) => setEditHttp500Rate(Number(e.target.value))} />
                      </div>
                    )}
                    <div className="field">
                      <label>Duration (sec)</label>
                      <input type="number" className="input" min={1} max={60} value={editDurationSec} onChange={(e) => setEditDurationSec(Number(e.target.value))} />
                    </div>
                    <div className="field">
                      <label>Bounded Probes (max 25)</label>
                      <input type="number" className="input" min={1} max={25} value={editProbeCount} onChange={(e) => setEditProbeCount(Number(e.target.value))} />
                    </div>
                    <div className="field">
                      <label>Hard Timeout (sec, 5-120)</label>
                      <input type="number" className="input" min={5} max={120} value={editTimeoutSec} onChange={(e) => setEditTimeoutSec(Number(e.target.value))} />
                    </div>
                  </div>
                  <div className="field">
                    <label>Expected System Behaviour</label>
                    <input className="input" value={editExpectedSys} onChange={(e) => setEditExpectedSys(e.target.value)} required />
                  </div>
                  <div className="field">
                    <label>Expected Recovery Behaviour</label>
                    <input className="input" value={editExpectedRec} onChange={(e) => setEditExpectedRec(e.target.value)} required />
                  </div>
                  <div className="field">
                    <label>Cleanup Procedure</label>
                    <input className="input" value={editCleanup} onChange={(e) => setEditCleanup(e.target.value)} required />
                  </div>
                  <div className="field">
                    <label>Version Change Summary</label>
                    <input className="input" placeholder="e.g. Adjusted probe window and strict latency criteria" value={editChangeSummary} onChange={(e) => setEditChangeSummary(e.target.value)} />
                  </div>
                  <div style={{ display: 'flex', gap: 8 }}>
                    <button type="submit" className="btn btn-sm" disabled={busyAction === 'save'}>Save New Version</button>
                    <button type="button" className="btn btn-secondary btn-sm" onClick={() => setEditing(false)}>Cancel</button>
                  </div>
                </form>
              )}

              {/* Scenario Specification Details */}
              {selectedScenario.currentVersion && (
                <div className="event-row" style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                  {selectedScenario.currentVersion.description && (
                    <div className="muted">{selectedScenario.currentVersion.description}</div>
                  )}
                  <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(210px, 1fr))', gap: 8, fontSize: 12 }}>
                    <div><strong>Allowlisted Action:</strong> <code>{selectedScenario.currentVersion.allowlistedAction}</code></div>
                    <div><strong>Component:</strong> <code>{selectedScenario.currentVersion.faultParameters.targetComponent}</code></div>
                    <div><strong>Preconditions:</strong> Healthy={String(selectedScenario.currentVersion.preconditions.requireHealthyStart)}, MaxErr={selectedScenario.currentVersion.preconditions.maxBaselineErrorRatePct}%</div>
                    <div><strong>Resource Limits:</strong> ≤{selectedScenario.currentVersion.resourceLimits.maxProbeRequests} probes, ≤{selectedScenario.currentVersion.resourceLimits.maxConcurrentProbes} concurrent, CPU {selectedScenario.currentVersion.resourceLimits.cpuBudgetPct}%</div>
                    <div><strong>Timeout Guard:</strong> {selectedScenario.currentVersion.timeoutSeconds}s</div>
                    <div><strong>Cleanup Procedure:</strong> {selectedScenario.currentVersion.cleanupProcedure}</div>
                  </div>
                  <div style={{ fontSize: 12 }}>
                    <strong>Expected Behaviour:</strong> {selectedScenario.currentVersion.expectedSystemBehaviour}
                  </div>
                  <div style={{ fontSize: 12 }}>
                    <strong>Expected Recovery:</strong> {selectedScenario.currentVersion.expectedRecoveryBehaviour}
                  </div>
                  <div style={{ fontSize: 12 }}>
                    <strong>Verification Criteria:</strong> Repro={String(selectedScenario.currentVersion.verificationCriteria.requireFailureReproduced)},
                    Cleanup={String(selectedScenario.currentVersion.verificationCriteria.requireFaultResetVerified)},
                    PostErr ≤ {selectedScenario.currentVersion.verificationCriteria.maxPostCleanupErrorRatePct}%
                  </div>

                  {selectedScenario.currentVersion.selectedMetrics.length > 0 && (
                    <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', fontSize: 12 }}>
                      <strong>Captured Incident Metrics:</strong>
                      {selectedScenario.currentVersion.selectedMetrics.map((m) => (
                        <span key={m.metricName} className="pill">{m.metricName}: peak {m.peakValue}{m.unit}</span>
                      ))}
                    </div>
                  )}
                  {selectedScenario.historicalIncidentIds.length > 0 && (
                    <div style={{ fontSize: 12 }} className="muted">
                      Historical Related Incidents: {selectedScenario.historicalIncidentIds.map((id) => id.slice(0, 8)).join(', ')}
                    </div>
                  )}
                </div>
              )}

              {/* Engineer Review & Execution Controls */}
              {canMutate && selectedScenario.status !== 'ARCHIVED' && (
                <div className="event-row" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                  {selectedScenario.status === 'CANDIDATE' && (
                    <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                      <input
                        className="input"
                        style={{ flex: 1, minWidth: 220 }}
                        placeholder="Engineer review approval comment..."
                        value={reviewComment}
                        onChange={(e) => setReviewComment(e.target.value)}
                      />
                      <button
                        type="button"
                        className="btn btn-sm"
                        disabled={busyAction === 'approve'}
                        onClick={() => void handleApprove()}
                      >
                        <CheckCircle2 size={14} /> Approve Scenario for Execution
                      </button>
                    </div>
                  )}

                  {(selectedScenario.status === 'APPROVED' || selectedScenario.status === 'VERIFIED') && (
                    <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                      <input
                        className="input"
                        style={{ flex: 1, minWidth: 240 }}
                        placeholder="Optional isolated staging base URL override (e.g. http://127.0.0.1:8095)"
                        value={targetBaseUrlOverride}
                        onChange={(e) => setTargetBaseUrlOverride(e.target.value)}
                      />
                      <button
                        type="button"
                        className="btn btn-success btn-sm"
                        disabled={busyAction === 'execute' || activeExecution?.status === 'RUNNING'}
                        onClick={() => void handleExecute()}
                      >
                        <Play size={14} /> Execute Isolated Experiment (v{selectedScenario.latestVersion})
                      </button>
                      {activeExecution && (activeExecution.status === 'RUNNING' || activeExecution.status === 'PENDING') && (
                        <button
                          type="button"
                          className="btn btn-danger btn-sm"
                          onClick={() => void handleCancel(activeExecution.id)}
                        >
                          <Square size={13} /> Cancel & Cleanup
                        </button>
                      )}
                    </div>
                  )}
                </div>
              )}

              {/* Live Execution Status, Before/During/After Metrics & Evidence */}
              {activeExecution && (
                <div className="event-row" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                    <strong>
                      <Activity size={14} style={{ verticalAlign: 'middle', marginRight: 5 }} />
                      Execution {activeExecution.id.slice(0, 8)} (v{activeExecution.versionNumber})
                    </strong>
                    <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                      <span className="pill">Status: {activeExecution.status}</span>
                      {activeExecution.outcome && (
                        <span
                          className="pill"
                          style={{
                            color: activeExecution.outcome === 'PASSED' ? '#34d399' : '#f87171',
                          }}
                        >
                          Outcome: {activeExecution.outcome}
                        </span>
                      )}
                      {activeExecution.durationMs != null && <span className="pill">{activeExecution.durationMs}ms</span>}
                    </div>
                  </div>

                  {/* Evidence Flags */}
                  <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', fontSize: 12 }}>
                    <span className="pill">Failure Reproduced: {activeExecution.failureReproduced ? 'YES' : 'NO'}</span>
                    <span className="pill">Cleanup Verified: {activeExecution.cleanupVerified ? 'YES' : 'NO'}</span>
                    <span className="pill">Recovery Verified: {activeExecution.recoveryVerified ? 'YES' : 'NO'}</span>
                  </div>

                  {/* Before / During / After Comparison */}
                  <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(175px, 1fr))', gap: 8 }}>
                    {[
                      { label: 'Before (Baseline)', snap: activeExecution.beforeMetrics },
                      { label: 'During Fault', snap: activeExecution.duringMetrics },
                      { label: 'After (Recovery)', snap: activeExecution.afterMetrics },
                    ].map(({ label, snap }) => (
                      <div key={label} style={{ padding: 10, borderRadius: 8, background: 'var(--panel-inner)', border: '1px solid var(--border)', fontSize: 12 }}>
                        <div style={{ fontWeight: 600, marginBottom: 4 }}>{label}</div>
                        {!snap ? (
                          <div className="muted">Pending...</div>
                        ) : (
                          <>
                            <div>Health: HTTP {snap.healthHttpStatus} ({snap.healthy ? 'OK' : 'DEGRADED'})</div>
                            <div>Error Rate: {snap.errorRatePct}% ({snap.probeFailures}/{snap.probeTotal} fails)</div>
                            <div>Avg Latency: {snap.avgLatencyMs}ms</div>
                            <div>DB Pool: {snap.dbPoolUsagePct}% | Queue: {snap.queueDepth}</div>
                          </>
                        )}
                      </div>
                    ))}
                  </div>

                  {/* Evaluation Criteria Details */}
                  {activeExecution.criteriaEvaluation && (
                    <div style={{ fontSize: 12 }}>
                      <div><strong>Verification Evidence:</strong> {activeExecution.criteriaEvaluation.summary}</div>
                      {activeExecution.criteriaEvaluation.checksPassed.map((c, idx) => (
                        <div key={idx} style={{ color: '#34d399' }}>✓ {c}</div>
                      ))}
                      {activeExecution.criteriaEvaluation.checksFailed.map((c, idx) => (
                        <div key={idx} style={{ color: '#f87171' }}>✗ {c}</div>
                      ))}
                    </div>
                  )}

                  {activeExecution.errorMessage && (
                    <div className="error-banner">{activeExecution.errorMessage}</div>
                  )}

                  {/* Step Execution Logs */}
                  <div>
                    <div style={{ fontSize: 12, fontWeight: 600, marginBottom: 4 }}>Execution Logs</div>
                    <div style={{ maxHeight: 160, overflowY: 'auto', display: 'flex', flexDirection: 'column', gap: 4, fontSize: 11 }}>
                      {activeExecution.executionLogs.map((log, i) => (
                        <div key={i} style={{ display: 'flex', gap: 8 }}>
                          <span className="muted">{formatTime(log.timestamp)}</span>
                          <span className="pill" style={{ padding: '1px 6px' }}>{log.phase}</span>
                          <span>{log.message}</span>
                        </div>
                      ))}
                    </div>
                  </div>
                </div>
              )}

              {/* Scenario Version & Execution History */}
              <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: 10 }}>
                <div className="event-row">
                  <div style={{ fontSize: 12, fontWeight: 600, marginBottom: 6 }}>
                    <History size={13} style={{ verticalAlign: 'middle', marginRight: 4 }} />
                    Version History ({selectedScenario.versions.length})
                  </div>
                  <div className="list" style={{ maxHeight: 140, overflowY: 'auto' }}>
                    {selectedScenario.versions.map((v) => (
                      <div key={v.id} style={{ fontSize: 12, display: 'flex', justifyContent: 'space-between', gap: 6 }}>
                        <span>v{v.versionNumber} ({v.generationSource})</span>
                        <span className="muted">{v.changeSummary ?? formatTime(v.createdAt)}</span>
                      </div>
                    ))}
                  </div>
                </div>

                <div className="event-row">
                  <div style={{ fontSize: 12, fontWeight: 600, marginBottom: 6 }}>
                    Past Executions ({executions.length})
                  </div>
                  <div className="list" style={{ maxHeight: 140, overflowY: 'auto' }}>
                    {executions.length === 0 ? (
                      <div className="muted" style={{ fontSize: 12 }}>No executions yet.</div>
                    ) : (
                      executions.map((ex) => (
                        <button
                          key={ex.id}
                          type="button"
                          className="btn btn-secondary btn-sm"
                          style={{ justifyContent: 'space-between', width: '100%' }}
                          onClick={() => setActiveExecution(ex)}
                        >
                          <span>v{ex.versionNumber} · {ex.outcome ?? ex.status}</span>
                          <span>{formatTime(ex.startedAt)}</span>
                        </button>
                      ))
                    )}
                  </div>
                </div>
              </div>
            </div>
          )}
        </div>
      </section>
    </div>
  );
};
