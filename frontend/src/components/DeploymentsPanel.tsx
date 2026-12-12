import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  AlertTriangle,
  CheckCircle2,
  FileCode2,
  FlaskConical,
  GitBranch,
  GitPullRequest,
  History,
  RefreshCw,
  Settings2,
  ShieldAlert,
  ShieldCheck,
} from 'lucide-react';
import { api } from '../api';
import type {
  DeploymentAssessmentView,
  DeploymentDecision,
  DeploymentPolicyView,
  DeploymentSummaryView,
  GitHubAuthMode,
  GitHubConnectionView,
  GitHubOAuthAuthorizeView,
  GitHubWebhookDeliveryView,
  ServiceView,
} from '../types';

interface DeploymentsPanelProps {
  token: string;
  services: ServiceView[];
  canMutate: boolean;
  canAdmin: boolean;
  initialSubView?: DeploymentSubView;
}

type DeploymentSubView = 'risk' | 'pr-github' | 'experiments' | 'policies';

function decisionStyle(decision: DeploymentDecision): React.CSSProperties {
  switch (decision) {
    case 'PASS':
      return { background: 'rgba(16, 185, 129, 0.16)', color: '#34d399', border: '1px solid rgba(52, 211, 153, 0.4)' };
    case 'BLOCK':
      return { background: 'rgba(239, 68, 68, 0.16)', color: '#f87171', border: '1px solid rgba(248, 113, 113, 0.4)' };
    default:
      return { background: 'rgba(245, 158, 11, 0.16)', color: '#fbbf24', border: '1px solid rgba(251, 191, 36, 0.4)' };
  }
}

function formatTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  return new Date(iso).toLocaleString([], {
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

export const DeploymentsPanel: React.FC<DeploymentsPanelProps> = ({
  token,
  services,
  canMutate,
  canAdmin,
  initialSubView = 'risk',
}) => {
  const [subView, setSubView] = useState<DeploymentSubView>(initialSubView);

  useEffect(() => {
    setSubView(initialSubView);
  }, [initialSubView]);
  const [summary, setSummary] = useState<DeploymentSummaryView | null>(null);
  const [assessments, setAssessments] = useState<DeploymentAssessmentView[]>([]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [policies, setPolicies] = useState<DeploymentPolicyView[]>([]);
  const [connections, setConnections] = useState<GitHubConnectionView[]>([]);
  const [deliveries, setDeliveries] = useState<GitHubWebhookDeliveryView[]>([]);
  const [oauthInfo, setOauthInfo] = useState<GitHubOAuthAuthorizeView | null>(null);

  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);

  // Pull request / Release evaluation inputs
  const [evalServiceId, setEvalServiceId] = useState('');
  const [evalRepo, setEvalRepo] = useState('shopflow/payment-service');
  const [evalPrNumber, setEvalPrNumber] = useState('42');
  const [evalCommitSha, setEvalCommitSha] = useState('a1b2c3d4');
  const [evalReleaseTag, setEvalReleaseTag] = useState('v2.4.1-rc1');
  const [evalSource, setEvalSource] = useState('PULL_REQUEST');
  const [evalEnv, setEvalEnv] = useState('STAGING');
  const [evalFilesText, setEvalFilesText] = useState(
    'services/payment/retry-policy.yml\nsrc/payment/gateway_client.py'
  );
  const [evalTargetUrl, setEvalTargetUrl] = useState('');

  // GitHub connection form
  const [connServiceId, setConnServiceId] = useState('');
  const [connRepo, setConnRepo] = useState('shopflow/payment-service');
  const [connAuthMode, setConnAuthMode] = useState<GitHubAuthMode>('OAUTH_APP');
  const [connToken, setConnToken] = useState('');
  const [connSecret, setConnSecret] = useState('');
  const [connScopes, setConnScopes] = useState('repo,pull_requests:read');
  const [connBranch, setConnBranch] = useState('main');

  // Policy config form
  const [polServiceId, setPolServiceId] = useState<string>('ORG_DEFAULT');
  const [polName, setPolName] = useState('Production Release Gate Policy');
  const [polWarnThresh, setPolWarnThresh] = useState(35);
  const [polBlockThresh, setPolBlockThresh] = useState(70);
  const [polRequireReg, setPolRequireReg] = useState(true);
  const [polBlockFailed, setPolBlockFailed] = useState(true);
  const [polWarnHistory, setPolWarnHistory] = useState(true);
  const [polWarnPerms, setPolWarnPerms] = useState(true);
  const [polAutoExec, setPolAutoExec] = useState(true);
  const [polMaxExp, setPolMaxExp] = useState(3);
  const [polEnabled, setPolEnabled] = useState(true);

  const selected = useMemo(
    () => assessments.find((a) => a.id === selectedId) ?? assessments[0] ?? null,
    [assessments, selectedId]
  );

  const loadAll = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [sum, list, pols, conns, dels, oauth] = await Promise.all([
        api.getDeploymentSummary(token),
        api.listDeployments(token, undefined, 30),
        api.listDeploymentPolicies(token),
        api.listGitHubConnections(token),
        api.listGitHubDeliveries(token, 20),
        api.getGitHubOAuthConfig(token),
      ]);
      setSummary(sum);
      setAssessments(list);
      setPolicies(pols);
      setConnections(conns);
      setDeliveries(dels);
      setOauthInfo(oauth);
      if (!selectedId && list.length > 0) {
        setSelectedId(list[0].id);
      }
      if (pols.length > 0) {
        const p = pols[0];
        setPolName(p.name);
        setPolWarnThresh(p.warnRiskThreshold);
        setPolBlockThresh(p.blockRiskThreshold);
        setPolRequireReg(p.requireRegressionExecution);
        setPolBlockFailed(p.blockOnFailedExperiment);
        setPolWarnHistory(p.warnOnMissingHistory);
        setPolWarnPerms(p.warnOnIncompleteGithubPerms);
        setPolAutoExec(p.autoExecuteVerifiedScenarios);
        setPolMaxExp(p.maxExperimentsPerRelease);
        setPolEnabled(p.enabled);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load deployment intelligence');
    } finally {
      setLoading(false);
    }
  }, [token, selectedId]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  useEffect(() => {
    if (services.length > 0) {
      if (!evalServiceId) setEvalServiceId(services[0].id);
      if (!connServiceId) setConnServiceId(services[0].id);
    }
  }, [services, evalServiceId, connServiceId]);

  const handleEvaluate = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy('evaluate');
    setError(null);
    setStatusMsg(null);
    try {
      const changedFiles = evalFilesText
        .split('\n')
        .map((line) => line.trim())
        .filter(Boolean);
      const created = await api.evaluateDeployment(token, {
        serviceId: evalServiceId || null,
        repoFullName: evalRepo.trim() || undefined,
        prNumber: evalPrNumber.trim() ? Number(evalPrNumber) : null,
        commitSha: evalCommitSha.trim() || undefined,
        releaseTag: evalReleaseTag.trim() || undefined,
        eventSource: evalSource,
        targetEnvironment: evalEnv,
        changedFiles,
        executionTargetBaseUrl: evalTargetUrl.trim() || null,
      });
      setSelectedId(created.id);
      setSubView('risk');
      setStatusMsg(
        `Evaluated release (${created.decision}) · risk=${created.riskScore} · experimentsExecuted=${created.experimentResults.length}`
      );
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Deployment assessment failed');
    } finally {
      setBusy(null);
    }
  };

  const handleSaveConnection = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy('connect');
    setError(null);
    try {
      const saved = await api.upsertGitHubConnection(token, {
        serviceId: connServiceId || null,
        repoFullName: connRepo.trim(),
        authMode: connAuthMode,
        accessToken: connToken.trim() || undefined,
        webhookSecret: connSecret.trim() || undefined,
        grantedScopes: connScopes.trim() || undefined,
        defaultBranch: connBranch.trim() || 'main',
      });
      setConnToken('');
      setStatusMsg(`Saved GitHub connection for ${saved.repoFullName} (status: ${saved.permissionStatus}).`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save GitHub connection');
    } finally {
      setBusy(null);
    }
  };

  const handleVerifyConn = async (connId: string) => {
    setBusy(`verify-${connId}`);
    setError(null);
    try {
      const verified = await api.verifyGitHubConnection(token, connId);
      setStatusMsg(`GitHub permission check: ${verified.repoFullName} → ${verified.permissionStatus}`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Permission verification failed');
    } finally {
      setBusy(null);
    }
  };

  const handleSavePolicy = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy('policy');
    setError(null);
    try {
      const saved = await api.upsertDeploymentPolicy(token, {
        name: polName.trim(),
        serviceId: polServiceId === 'ORG_DEFAULT' ? null : polServiceId,
        warnRiskThreshold: polWarnThresh,
        blockRiskThreshold: polBlockThresh,
        requireRegressionExecution: polRequireReg,
        blockOnFailedExperiment: polBlockFailed,
        warnOnMissingHistory: polWarnHistory,
        warnOnIncompleteGithubPerms: polWarnPerms,
        autoExecuteVerifiedScenarios: polAutoExec,
        maxExperimentsPerRelease: polMaxExp,
        enabled: polEnabled,
      });
      setStatusMsg(`Saved release policy "${saved.name}".`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save policy');
    } finally {
      setBusy(null);
    }
  };

  const allExecutedExperiments = useMemo(
    () =>
      assessments.flatMap((a) =>
        a.experimentResults.map((er) => ({
          assessmentId: a.id,
          releaseLabel: a.prNumber ? `PR #${a.prNumber}` : (a.releaseTag ?? a.eventSource),
          serviceName: a.serviceName,
          decision: a.decision,
          evaluatedAt: a.createdAt,
          ...er,
        }))
      ),
    [assessments]
  );

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
      {/* Summary KPI strip */}
      <div className="kpi-grid">
        <div className="kpi-card">
          <div className="kpi-label">Releases Assessed</div>
          <div className="kpi-value">{summary?.totalAssessments ?? assessments.length}</div>
          <div className="muted">{summary?.experimentTestedCount ?? 0} verified with experiments</div>
        </div>
        <div className="kpi-card">
          <div className="kpi-label">PASS / WARNING / BLOCK</div>
          <div className="kpi-value" style={{ fontSize: 20 }}>
            <span style={{ color: '#34d399' }}>{summary?.passCount ?? 0}</span> /{' '}
            <span style={{ color: '#fbbf24' }}>{summary?.warningCount ?? 0}</span> /{' '}
            <span style={{ color: '#f87171' }}>{summary?.blockCount ?? 0}</span>
          </div>
          <div className="muted">Policy-enforced decisions</div>
        </div>
        <div className="kpi-card">
          <div className="kpi-label">GitHub Repositories</div>
          <div className="kpi-value">{summary?.githubConnectionsCount ?? connections.length}</div>
          <div className="muted">{deliveries.length} tracked webhook deliveries</div>
        </div>
        <div className="kpi-card">
          <div className="kpi-label">Active Gate Policies</div>
          <div className="kpi-value">{policies.filter((p) => p.enabled).length}</div>
          <div className="muted">Warn {polWarnThresh} · Block {polBlockThresh}</div>
        </div>
      </div>

      {/* Sub-navigation bar */}
      <div className="card" style={{ padding: '10px 14px' }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 8 }}>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <button
              type="button"
              className={`btn btn-sm ${subView === 'risk' ? '' : 'btn-secondary'}`}
              onClick={() => setSubView('risk')}
            >
              <ShieldAlert size={14} /> Release Risk & Evidence
            </button>
            <button
              type="button"
              className={`btn btn-sm ${subView === 'pr-github' ? '' : 'btn-secondary'}`}
              onClick={() => setSubView('pr-github')}
            >
              <GitPullRequest size={14} /> PR Analysis & GitHub
            </button>
            <button
              type="button"
              className={`btn btn-sm ${subView === 'experiments' ? '' : 'btn-secondary'}`}
              onClick={() => setSubView('experiments')}
            >
              <FlaskConical size={14} /> Experiment Results ({allExecutedExperiments.length})
            </button>
            <button
              type="button"
              className={`btn btn-sm ${subView === 'policies' ? '' : 'btn-secondary'}`}
              onClick={() => setSubView('policies')}
            >
              <Settings2 size={14} /> Policy Configuration
            </button>
          </div>
          <button type="button" className="btn btn-secondary btn-sm" onClick={() => void loadAll()}>
            <RefreshCw size={13} /> Refresh
          </button>
        </div>

        {error && <div className="error-banner" style={{ marginTop: 10 }}>{error}</div>}
        {statusMsg && (
          <div className="event-row" style={{ marginTop: 10, borderColor: 'rgba(52, 211, 153, 0.4)', color: '#6ee7b7' }}>
            {statusMsg}
          </div>
        )}
      </div>

      {/* SUBVIEW 1: Deployment History + Release Risk & Evidence Report */}
      {subView === 'risk' && (
        <section className="workspace-grid">
          <div className="card">
            <div className="card-header">
              <h2 className="card-title">
                <History size={17} /> Deployment History ({assessments.length})
              </h2>
              {canMutate && (
                <button type="button" className="btn btn-sm" onClick={() => setSubView('pr-github')}>
                  + Analyze PR / Release
                </button>
              )}
            </div>

            {loading && assessments.length === 0 ? (
              <div className="muted">Loading deployment assessments...</div>
            ) : assessments.length === 0 ? (
              <div className="muted">
                No deployments or pull requests assessed yet. Switch to "PR Analysis & GitHub" or deliver a GitHub webhook to run an evidence-backed check.
              </div>
            ) : (
              <div className="list">
                {assessments.map((a) => (
                  <button
                    key={a.id}
                    type="button"
                    className="event-row"
                    onClick={() => setSelectedId(a.id)}
                    style={{
                      width: '100%',
                      textAlign: 'left',
                      cursor: 'pointer',
                      borderColor: selected?.id === a.id ? 'var(--accent)' : 'var(--border)',
                    }}
                  >
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, marginBottom: 4 }}>
                      <span style={{ fontWeight: 600 }}>
                        {a.serviceName} · {a.prNumber ? `PR #${a.prNumber}` : (a.releaseTag || a.eventSource)}
                      </span>
                      <span className="badge" style={decisionStyle(a.decision)}>{a.decision}</span>
                    </div>
                    <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', fontSize: 12 }}>
                      <span className="pill">Risk {a.riskScore}</span>
                      <span className="pill">{a.changedFiles.length} files</span>
                      <span className="pill">
                        {a.experimentsActuallyExecuted
                          ? `${a.experimentResults.length} exp executed`
                          : 'Not experiment-tested'}
                      </span>
                      <span className="muted">{formatTime(a.createdAt)}</span>
                    </div>
                  </button>
                ))}
              </div>
            )}
          </div>

          <div className="card">
            {!selected ? (
              <div className="muted">Select an assessed PR, commit, or release to inspect its complete evidence report.</div>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 8, flexWrap: 'wrap' }}>
                  <div>
                    <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 6 }}>
                      <span className="badge" style={decisionStyle(selected.decision)}>{selected.decision}</span>
                      <span className="pill">Combined Risk: {selected.riskScore}/100</span>
                      {selected.mlRiskScore != null && <span className="pill">ML Signal: {selected.mlRiskScore}</span>}
                      <span className="pill">{selected.eventSource}</span>
                      <span className="pill">{selected.targetEnvironment}</span>
                      {!selected.experimentsActuallyExecuted && (
                        <span className="pill" style={{ color: '#fbbf24' }}>No Experiment Executed</span>
                      )}
                      {selected.missingHistoricalData && (
                        <span className="pill" style={{ color: '#fbbf24' }}>Missing Historical Baseline</span>
                      )}
                      {!selected.githubPermissionsComplete && (
                        <span className="pill" style={{ color: '#f87171' }}>Incomplete GitHub Perms</span>
                      )}
                    </div>
                    <h2 className="card-title">
                      Release Evidence Report · {selected.serviceName} ({selected.prNumber ? `PR #${selected.prNumber}` : selected.releaseTag || selected.commitSha || 'Manual'})
                    </h2>
                  </div>
                </div>

                {/* Evidence Explanation */}
                <div className="event-row" style={{ borderColor: decisionStyle(selected.decision).border as string }}>
                  <div style={{ fontWeight: 600, marginBottom: 4 }}>Policy Decision Explanation</div>
                  <div style={{ fontSize: 13 }}>{selected.evidenceExplanation}</div>
                  {selected.policyApplied && (
                    <div className="muted" style={{ fontSize: 12, marginTop: 6 }}>
                      Policy Applied: <strong>{selected.policyApplied.name}</strong> (warn≥{selected.policyApplied.warnRiskThreshold}, block≥{selected.policyApplied.blockRiskThreshold}, requireExperiment={String(selected.policyApplied.requireRegressionExecution)})
                    </div>
                  )}
                </div>

                {/* Changed Components & Config Changes */}
                <div className="event-row">
                  <div style={{ fontWeight: 600, marginBottom: 6 }}>
                    <FileCode2 size={14} style={{ verticalAlign: 'middle', marginRight: 4 }} />
                    Changed Components ({selected.changedComponents.length}) & Files ({selected.changedFiles.length})
                  </div>
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 8 }}>
                    {selected.changedComponents.length === 0 ? (
                      <span className="muted">No specific service component identified</span>
                    ) : (
                      selected.changedComponents.map((comp) => (
                        <span key={comp} className="pill">{comp}</span>
                      ))
                    )}
                  </div>
                  {selected.configChanges.length > 0 && (
                    <div className="list" style={{ marginTop: 6 }}>
                      {selected.configChanges.map((cc, i) => (
                        <div key={i} style={{ fontSize: 12, padding: '6px 8px', borderRadius: 6, background: 'var(--panel-inner)' }}>
                          <strong>{cc.filePath}</strong> · <span className="pill">{cc.category} ({cc.riskSignal})</span>
                          <div className="muted">{cc.detail}</div>
                        </div>
                      ))}
                    </div>
                  )}
                </div>

                {/* Matched Historical Incidents */}
                <div className="event-row">
                  <div style={{ fontWeight: 600, marginBottom: 6 }}>
                    Matched Historical Incidents ({selected.matchedIncidents.length})
                  </div>
                  {selected.matchedIncidents.length === 0 ? (
                    <div className="muted" style={{ fontSize: 12 }}>No closely matching historical incidents found.</div>
                  ) : (
                    <div className="list">
                      {selected.matchedIncidents.map((m) => (
                        <div key={m.incidentId} style={{ fontSize: 12, padding: 8, borderRadius: 6, background: 'var(--panel-inner)' }}>
                          <div style={{ display: 'flex', justifyContent: 'space-between', gap: 6 }}>
                            <strong>{m.title}</strong>
                            <span className="pill">sim={m.similarityScore} · {m.severity}</span>
                          </div>
                          <div className="muted">{m.rationale}</div>
                          {m.resolutionNote && <div style={{ color: '#6ee7b7', marginTop: 3 }}>Resolution: {m.resolutionNote}</div>}
                        </div>
                      ))}
                    </div>
                  )}
                </div>

                {/* Executed Regression Experiments & Measured Metrics */}
                <div className="event-row">
                  <div style={{ fontWeight: 600, marginBottom: 6 }}>
                    <FlaskConical size={14} style={{ verticalAlign: 'middle', marginRight: 4 }} />
                    Regression Experiments ({selected.experimentResults.length} executed / {selected.selectedScenarioIds.length} selected)
                  </div>
                  {!selected.experimentsActuallyExecuted ? (
                    <div className="muted" style={{ fontSize: 12 }}>
                      No regression experiment was executed for this assessment.
                    </div>
                  ) : (
                    <div className="list">
                      {selected.experimentResults.map((er) => (
                        <div key={er.executionId} style={{ fontSize: 12, padding: 8, borderRadius: 6, background: 'var(--panel-inner)' }}>
                          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                            <strong>{er.scenarioTitle} ({er.failureType})</strong>
                            <span className="pill" style={{ color: er.outcome === 'PASSED' ? '#34d399' : '#f87171' }}>
                              {er.outcome}
                            </span>
                          </div>
                          <div>
                            Reproduced={String(er.failureReproduced)} · Cleanup={String(er.cleanupVerified)} · Recovery={String(er.recoveryVerified)}
                          </div>
                          {er.beforeMetrics && er.duringMetrics && er.afterMetrics && (
                            <div className="muted" style={{ marginTop: 4 }}>
                              Metrics (Before → During → After): Err {er.beforeMetrics.errorRatePct}% → {er.duringMetrics.errorRatePct}% → {er.afterMetrics.errorRatePct}% | Latency {er.beforeMetrics.avgLatencyMs}ms → {er.duringMetrics.avgLatencyMs}ms → {er.afterMetrics.avgLatencyMs}ms
                            </div>
                          )}
                        </div>
                      ))}
                    </div>
                  )}
                </div>

                {/* Risk Factors */}
                <div className="event-row">
                  <div style={{ fontWeight: 600, marginBottom: 6 }}>Risk Factors & Policy Audit</div>
                  <div className="list" style={{ fontSize: 12 }}>
                    {selected.riskFactors.map((rf, idx) => (
                      <div key={idx}>• {rf}</div>
                    ))}
                  </div>
                </div>
              </div>
            )}
          </div>
        </section>
      )}

      {/* SUBVIEW 2: Pull Request / Release Analysis & GitHub Repository Connections */}
      {subView === 'pr-github' && (
        <section className="workspace-grid">
          <div className="card">
            <div className="card-header">
              <h2 className="card-title">
                <GitPullRequest size={17} /> Analyze Pull Request / Release
              </h2>
            </div>

            {!canMutate ? (
              <div className="muted">Viewer role cannot trigger release evaluations.</div>
            ) : (
              <form onSubmit={handleEvaluate} style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
                <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(170px, 1fr))', gap: 8 }}>
                  <div className="field">
                    <label>Target Service</label>
                    <select className="select" value={evalServiceId} onChange={(e) => setEvalServiceId(e.target.value)}>
                      <option value="">Auto-detect from changed files</option>
                      {services.map((s) => (
                        <option key={s.id} value={s.id}>{s.name}</option>
                      ))}
                    </select>
                  </div>
                  <div className="field">
                    <label>GitHub Repository</label>
                    <input className="input" value={evalRepo} onChange={(e) => setEvalRepo(e.target.value)} />
                  </div>
                  <div className="field">
                    <label>Event Type</label>
                    <select className="select" value={evalSource} onChange={(e) => setEvalSource(e.target.value)}>
                      <option value="PULL_REQUEST">PULL_REQUEST</option>
                      <option value="COMMIT">COMMIT</option>
                      <option value="RELEASE">RELEASE</option>
                      <option value="DEPLOYMENT">DEPLOYMENT</option>
                    </select>
                  </div>
                  <div className="field">
                    <label>PR #</label>
                    <input className="input" value={evalPrNumber} onChange={(e) => setEvalPrNumber(e.target.value)} />
                  </div>
                  <div className="field">
                    <label>Commit SHA</label>
                    <input className="input" value={evalCommitSha} onChange={(e) => setEvalCommitSha(e.target.value)} />
                  </div>
                  <div className="field">
                    <label>Release Tag</label>
                    <input className="input" value={evalReleaseTag} onChange={(e) => setEvalReleaseTag(e.target.value)} />
                  </div>
                  <div className="field">
                    <label>Target Environment</label>
                    <select className="select" value={evalEnv} onChange={(e) => setEvalEnv(e.target.value)}>
                      <option value="STAGING">STAGING</option>
                      <option value="SANDBOX">SANDBOX</option>
                      <option value="PRODUCTION">PRODUCTION (Advisory Only)</option>
                    </select>
                  </div>
                </div>
                <div className="field">
                  <label>Changed Files (one path per line — fetched automatically if GitHub OAuth connected)</label>
                  <textarea
                    className="input"
                    rows={3}
                    value={evalFilesText}
                    onChange={(e) => setEvalFilesText(e.target.value)}
                  />
                </div>
                <div className="field">
                  <label>Isolated Staging Execution Target URL (optional override for running regression scenarios)</label>
                  <input
                    className="input"
                    placeholder="e.g. http://127.0.0.1:8095"
                    value={evalTargetUrl}
                    onChange={(e) => setEvalTargetUrl(e.target.value)}
                  />
                </div>
                <button type="submit" className="btn btn-sm" disabled={busy === 'evaluate'}>
                  <ShieldCheck size={14} /> Run Failure-Aware Deployment Intelligence
                </button>
              </form>
            )}
          </div>

          <div className="card">
            <div className="card-header">
              <h2 className="card-title">
                <GitBranch size={17} /> GitHub Connections & Webhooks
              </h2>
            </div>

            {oauthInfo && (
              <div className="event-row" style={{ marginBottom: 10, fontSize: 12 }}>
                <div>
                  <strong>OAuth / GitHub App Status:</strong>{' '}
                  {oauthInfo.oauthConfigured ? 'Configured' : 'Token / Webhook Mode (set env vars for 1-click OAuth)'}
                </div>
                <div className="muted" style={{ marginTop: 4 }}>{oauthInfo.setupInstructions}</div>
                {oauthInfo.authorizeUrl && (
                  <a href={oauthInfo.authorizeUrl} target="_blank" rel="noreferrer" className="btn btn-sm" style={{ marginTop: 8, display: 'inline-flex' }}>
                    Authorize GitHub OAuth
                  </a>
                )}
              </div>
            )}

            {canMutate && (
              <form onSubmit={handleSaveConnection} style={{ display: 'flex', flexDirection: 'column', gap: 8, marginBottom: 14 }}>
                <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 8 }}>
                  <select className="select" value={connServiceId} onChange={(e) => setConnServiceId(e.target.value)}>
                    <option value="">Tenant-wide repository</option>
                    {services.map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
                  </select>
                  <input className="input" placeholder="owner/repo" value={connRepo} onChange={(e) => setConnRepo(e.target.value)} required />
                  <select className="select" value={connAuthMode} onChange={(e) => setConnAuthMode(e.target.value as GitHubAuthMode)}>
                    <option value="OAUTH_APP">OAUTH_APP</option>
                    <option value="GITHUB_APP">GITHUB_APP</option>
                    <option value="WEBHOOK_ONLY">WEBHOOK_ONLY</option>
                  </select>
                  <input className="input" placeholder="Default branch" value={connBranch} onChange={(e) => setConnBranch(e.target.value)} />
                  <input className="input" type="password" placeholder="Access Token (optional)" value={connToken} onChange={(e) => setConnToken(e.target.value)} />
                  <input className="input" type="password" placeholder="Webhook Secret (HMAC-SHA256)" value={connSecret} onChange={(e) => setConnSecret(e.target.value)} />
                  <input className="input" placeholder="Granted Scopes" value={connScopes} onChange={(e) => setConnScopes(e.target.value)} />
                </div>
                <button type="submit" className="btn btn-secondary btn-sm" disabled={busy === 'connect'}>
                  Connect GitHub Repository
                </button>
              </form>
            )}

            <div className="list" style={{ marginBottom: 12 }}>
              {connections.map((c) => (
                <div key={c.id} className="event-row" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                  <div>
                    <div style={{ fontWeight: 600 }}>{c.repoFullName}</div>
                    <div className="muted" style={{ fontSize: 12 }}>
                      {c.authMode} · Scopes: {c.grantedScopes.join(', ') || 'none'} · Webhook Secret: {c.hasWebhookSecret ? 'configured' : 'unset'}
                    </div>
                  </div>
                  <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
                    <span
                      className="pill"
                      style={{ color: c.permissionStatus === 'CONNECTED' ? '#34d399' : '#fbbf24' }}
                    >
                      {c.permissionStatus}
                    </span>
                    {canMutate && (
                      <button
                        type="button"
                        className="btn btn-secondary btn-sm"
                        disabled={busy === `verify-${c.id}`}
                        onClick={() => void handleVerifyConn(c.id)}
                      >
                        Verify Permissions
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>

            {deliveries.length > 0 && (
              <div>
                <div style={{ fontSize: 12, fontWeight: 600, marginBottom: 6 }}>
                  Recent Verified Webhook Deliveries ({deliveries.length})
                </div>
                <div className="list" style={{ maxHeight: 160, overflowY: 'auto' }}>
                  {deliveries.map((d) => (
                    <div key={d.id} style={{ fontSize: 12, display: 'flex', justifyContent: 'space-between', gap: 8 }}>
                      <span>[{d.eventType}] {d.payloadSummary || d.repoFullName}</span>
                      <span className="muted">{d.deliveryId.slice(0, 12)}</span>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>
        </section>
      )}

      {/* SUBVIEW 3: Experiment Results across Releases */}
      {subView === 'experiments' && (
        <div className="card">
          <div className="card-header">
            <h2 className="card-title">
              <FlaskConical size={17} /> Deployment Regression Experiment Results ({allExecutedExperiments.length})
            </h2>
          </div>
          {allExecutedExperiments.length === 0 ? (
            <div className="muted">
              No staging regression experiments have been executed during release checks yet. Connect an isolated staging target and verify a scenario to run automated pre-release verification.
            </div>
          ) : (
            <div className="list">
              {allExecutedExperiments.map((item) => (
                <div key={item.executionId} className="event-row">
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                    <strong>{item.scenarioTitle} · {item.serviceName} ({item.releaseLabel})</strong>
                    <div style={{ display: 'flex', gap: 6 }}>
                      <span className="pill">{item.failureType}</span>
                      <span className="badge" style={item.outcome === 'PASSED' ? decisionStyle('PASS') : decisionStyle('BLOCK')}>
                        {item.outcome}
                      </span>
                    </div>
                  </div>
                  <div style={{ fontSize: 12, marginTop: 4 }}>
                    Reproduced={String(item.failureReproduced)} · CleanupVerified={String(item.cleanupVerified)} · RecoveryVerified={String(item.recoveryVerified)}
                  </div>
                  {item.summary && <div className="muted" style={{ fontSize: 12, marginTop: 4 }}>{item.summary}</div>}
                </div>
              ))}
            </div>
          )}
        </div>
      )}

      {/* SUBVIEW 4: Configurable Release Policy */}
      {subView === 'policies' && (
        <div className="card">
          <div className="card-header">
            <h2 className="card-title">
              <Settings2 size={17} /> Failure-Aware Decision Policies
            </h2>
          </div>

          {!canAdmin && (
            <div className="event-row" style={{ marginBottom: 12, fontSize: 12 }}>
              <AlertTriangle size={14} style={{ verticalAlign: 'middle', marginRight: 6 }} />
              Viewing active policies. Organization Owner or Admin role is required to modify release blocking thresholds.
            </div>
          )}

          <form onSubmit={handleSavePolicy} style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(200px, 1fr))', gap: 10 }}>
              <div className="field">
                <label>Policy Scope</label>
                <select className="select" value={polServiceId} onChange={(e) => setPolServiceId(e.target.value)} disabled={!canAdmin}>
                  <option value="ORG_DEFAULT">Organization Default Policy</option>
                  {services.map((s) => <option key={s.id} value={s.id}>Service Override: {s.name}</option>)}
                </select>
              </div>
              <div className="field">
                <label>Policy Name</label>
                <input className="input" value={polName} onChange={(e) => setPolName(e.target.value)} disabled={!canAdmin} required />
              </div>
              <div className="field">
                <label>Warning Risk Threshold (5 - 95)</label>
                <input type="number" className="input" min={5} max={95} value={polWarnThresh} onChange={(e) => setPolWarnThresh(Number(e.target.value))} disabled={!canAdmin} />
              </div>
              <div className="field">
                <label>Block Risk Threshold (10 - 100)</label>
                <input type="number" className="input" min={10} max={100} value={polBlockThresh} onChange={(e) => setPolBlockThresh(Number(e.target.value))} disabled={!canAdmin} />
              </div>
              <div className="field">
                <label>Max Experiments Per Release (1 - 10)</label>
                <input type="number" className="input" min={1} max={10} value={polMaxExp} onChange={(e) => setPolMaxExp(Number(e.target.value))} disabled={!canAdmin} />
              </div>
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))', gap: 8, fontSize: 13 }}>
              <label style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                <input type="checkbox" checked={polAutoExec} onChange={(e) => setPolAutoExec(e.target.checked)} disabled={!canAdmin} />
                Auto-execute verified staging scenarios
              </label>
              <label style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                <input type="checkbox" checked={polBlockFailed} onChange={(e) => setPolBlockFailed(e.target.checked)} disabled={!canAdmin} />
                BLOCK release if executed experiment fails
              </label>
              <label style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                <input type="checkbox" checked={polRequireReg} onChange={(e) => setPolRequireReg(e.target.checked)} disabled={!canAdmin} />
                WARNING if no regression experiment runs
              </label>
              <label style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                <input type="checkbox" checked={polWarnHistory} onChange={(e) => setPolWarnHistory(e.target.checked)} disabled={!canAdmin} />
                WARNING when historical data is missing
              </label>
              <label style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                <input type="checkbox" checked={polWarnPerms} onChange={(e) => setPolWarnPerms(e.target.checked)} disabled={!canAdmin} />
                WARNING on incomplete GitHub permissions
              </label>
              <label style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                <input type="checkbox" checked={polEnabled} onChange={(e) => setPolEnabled(e.target.checked)} disabled={!canAdmin} />
                Policy enabled
              </label>
            </div>

            {canAdmin && (
              <div>
                <button type="submit" className="btn btn-sm" disabled={busy === 'policy'}>
                  <CheckCircle2 size={14} /> Save Release Policy
                </button>
              </div>
            )}
          </form>
        </div>
      )}
    </div>
  );
};
