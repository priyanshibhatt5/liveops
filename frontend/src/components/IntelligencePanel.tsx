import React, { useCallback, useEffect, useState } from 'react';
import {
  Activity,
  AlertTriangle,
  Brain,
  CheckCircle2,
  Cpu,
  History,
  Info,
  RefreshCw,
  ThumbsDown,
  ThumbsUp,
  Wrench,
} from 'lucide-react';
import { api } from '../api';
import type {
  IncidentIntelligenceReportView,
  IncidentView,
  IntelligenceHistorySummaryView,
} from '../types';

interface IncidentIntelligenceCardProps {
  token: string;
  incidentId: string;
  canMutate: boolean;
  onExecuteRunbook?: (runbookId: string) => Promise<void> | void;
  compact?: boolean;
}

export const IncidentIntelligenceCard: React.FC<IncidentIntelligenceCardProps> = ({
  token,
  incidentId,
  canMutate,
  onExecuteRunbook,
  compact = false,
}) => {
  const [report, setReport] = useState<IncidentIntelligenceReportView | null>(null);
  const [loading, setLoading] = useState(false);
  const [refreshing, setRefreshing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busySimilarId, setBusySimilarId] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await api.getIncidentIntelligence(token, incidentId);
      setReport(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load incident intelligence');
    } finally {
      setLoading(false);
    }
  }, [token, incidentId]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleRefresh = async () => {
    setRefreshing(true);
    setError(null);
    try {
      const data = await api.refreshIncidentIntelligence(token, incidentId);
      setReport(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Refresh failed');
    } finally {
      setRefreshing(false);
    }
  };

  const handleFeedback = async (similarIncidentId: string, helpful: boolean) => {
    setBusySimilarId(similarIncidentId);
    try {
      await api.submitSimilarityFeedback(token, incidentId, { similarIncidentId, helpful });
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Feedback submission failed');
    } finally {
      setBusySimilarId(null);
    }
  };

  if (loading && !report) {
    return (
      <div className="event-row" style={{ marginBottom: 12 }}>
        <span className="muted">Computing / retrieving ML intelligence snapshot...</span>
      </div>
    );
  }

  if (error && !report) {
    return (
      <div className="event-row" style={{ marginBottom: 12 }}>
        <span className="muted">{error}</span>
      </div>
    );
  }

  if (!report) return null;

  const risk = report.recurrenceRisk;
  const probLabel =
    risk.recurrenceProbability !== null
      ? `${Math.round(risk.recurrenceProbability * 100)}%`
      : 'N/A';

  return (
    <div
      style={{
        border: '1px solid var(--border-subtle)',
        borderRadius: 12,
        padding: 12,
        marginBottom: 12,
        background: 'var(--bg-elevated, rgba(255,255,255,0.02))',
      }}
    >
      <div className="row-between" style={{ marginBottom: 10, gap: 8, flexWrap: 'wrap' }}>
        <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
          <Brain size={16} />
          <strong style={{ fontSize: '0.92rem' }}>AI/ML Incident Intelligence</strong>
          <span className={`badge ${report.fallbackUsed ? 'health-DEGRADED' : 'health-HEALTHY'}`}>
            {report.modelVersion}
            {report.fallbackUsed ? ' (fallback)' : ''}
          </span>
          <span className="badge" title={report.fingerprint.normalizedSignature}>
            fp: {report.fingerprint.fingerprintHash.slice(0, 12)}
          </span>
          <span
            className={`badge ${
              risk.riskBand === 'HIGH'
                ? 'sev-CRITICAL'
                : risk.riskBand === 'MEDIUM'
                ? 'sev-HIGH'
                : risk.riskBand === 'INSUFFICIENT_DATA'
                ? 'health-UNKNOWN'
                : 'health-HEALTHY'
            }`}
          >
            Recurrence: {risk.riskBand} ({probLabel})
          </span>
        </div>

        {canMutate && (
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            disabled={refreshing}
            onClick={handleRefresh}
          >
            <RefreshCw size={12} /> {refreshing ? 'Analyzing...' : 'Re-analyze'}
          </button>
        )}
      </div>

      {error && (
        <div className="muted" style={{ color: '#f87171', marginBottom: 8 }}>
          {error}
        </div>
      )}

      {/* Root-Cause Candidates */}
      <div style={{ marginBottom: 10 }}>
        <div className="muted" style={{ fontWeight: 600, marginBottom: 4 }}>
          <AlertTriangle size={12} style={{ verticalAlign: 'text-bottom' }} /> Ranked Root-Cause Candidates{' '}
          <span style={{ fontWeight: 400 }}>
            (uncertainty: {Math.round(report.rootCauseUncertainty * 100)}%)
          </span>
        </div>
        {report.rootCauseInsufficientData || report.rootCauseCandidates.length === 0 ? (
          <div className="muted" style={{ fontSize: '0.84rem' }}>
            Insufficient telemetry, dependency, or change signals to rank root causes.
          </div>
        ) : (
          <div className="list">
            {report.rootCauseCandidates.slice(0, compact ? 2 : 5).map((cand, idx) => (
              <div key={`${cand.serviceName}-${idx}`} className="event-row">
                <div className="row-between">
                  <strong style={{ fontSize: '0.86rem' }}>
                    #{idx + 1} {cand.serviceName} — {cand.hypothesis}
                  </strong>
                  <span className="badge">{Math.round(cand.score * 100)}% score</span>
                </div>
                <div className="muted" style={{ fontSize: '0.8rem', marginTop: 2 }}>
                  <strong>Observed Evidence:</strong> {cand.evidence.join(' · ')}
                </div>
                {cand.rankingReason && (
                  <div className="muted" style={{ fontSize: '0.76rem', marginTop: 2 }}>
                    <strong>Ranking Basis:</strong> {cand.rankingReason}
                  </div>
                )}
                <div className="muted" style={{ fontSize: '0.75rem', fontStyle: 'italic', marginTop: 2 }}>
                  {cand.caveat}
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Similar Historical Incidents + Feedback */}
      <div style={{ marginBottom: 10 }}>
        <div className="muted" style={{ fontWeight: 600, marginBottom: 4 }}>
          <History size={12} style={{ verticalAlign: 'text-bottom' }} /> Similar Historical Incidents{' '}
          <span style={{ fontWeight: 400 }}>
            (uncertainty: {Math.round(report.similarUncertainty * 100)}%)
          </span>
        </div>
        {report.similarInsufficientData || report.similarIncidents.length === 0 ? (
          <div className="muted" style={{ fontSize: '0.84rem' }}>
            No matching resolved/prior tenant incidents found above similarity threshold.
          </div>
        ) : (
          <div className="list">
            {report.similarIncidents.slice(0, compact ? 3 : 5).map((m) => (
              <div key={m.incidentId} className="event-row row-between" style={{ gap: 8 }}>
                <div>
                  <strong style={{ fontSize: '0.85rem' }}>
                    {m.title}{' '}
                    <span className="muted" style={{ fontWeight: 400 }}>
                      ({m.serviceName})
                    </span>
                  </strong>
                  <div className="muted" style={{ fontSize: '0.78rem' }}>
                    Similarity: {Math.round(m.similarityScore * 100)}% · {m.rationale}
                  </div>
                </div>
                {canMutate && (
                  <div style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
                    <button
                      type="button"
                      className={`btn btn-sm ${m.feedbackHelpful === true ? '' : 'btn-secondary'}`}
                      disabled={busySimilarId === m.incidentId}
                      title="Mark match helpful"
                      onClick={() => handleFeedback(m.incidentId, true)}
                    >
                      <ThumbsUp size={11} />
                    </button>
                    <button
                      type="button"
                      className={`btn btn-sm ${m.feedbackHelpful === false ? '' : 'btn-secondary'}`}
                      disabled={busySimilarId === m.incidentId}
                      title="Mark match not helpful"
                      onClick={() => handleFeedback(m.incidentId, false)}
                    >
                      <ThumbsDown size={11} />
                    </button>
                  </div>
                )}
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Recurrence Disclaimer & Ranked Remediations */}
      <div style={{ display: 'grid', gridTemplateColumns: compact ? '1fr' : '1fr 1fr', gap: 10 }}>
        <div className="event-row">
          <div className="muted" style={{ fontWeight: 600, marginBottom: 3 }}>
            <Activity size={12} style={{ verticalAlign: 'text-bottom' }} /> Recurrence Assessment
          </div>
          <div style={{ fontSize: '0.82rem' }}>
            {risk.insufficientData
              ? 'Insufficient 30-day service incident history (>= 5 total and >= 2 resolved required).'
              : `Estimated probability ${probLabel}${
                  risk.confidenceInterval
                    ? ` (interval ${Math.round(risk.confidenceInterval[0] * 100)}%–${Math.round(
                        risk.confidenceInterval[1] * 100
                      )}%)`
                    : ''
                }`}
          </div>
          <div className="muted" style={{ fontSize: '0.75rem', marginTop: 2 }}>
            {risk.contributingFactors.join(' · ')}
          </div>
          <div className="muted" style={{ fontSize: '0.72rem', fontStyle: 'italic', marginTop: 2 }}>
            {risk.disclaimer}
          </div>
        </div>

        <div className="event-row">
          <div className="muted" style={{ fontWeight: 600, marginBottom: 3 }}>
            <Wrench size={12} style={{ verticalAlign: 'text-bottom' }} /> Ranked Remediation Runbooks
          </div>
          {report.rankedRemediations.length === 0 ? (
            <div className="muted" style={{ fontSize: '0.8rem' }}>
              No tenant runbooks configured yet.
            </div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
              {report.rankedRemediations.slice(0, 3).map((rb) => (
                <div key={rb.runbookId} className="row-between" style={{ fontSize: '0.8rem', gap: 6 }}>
                  <div>
                    <strong>{rb.title}</strong> ({Math.round(rb.score * 100)}%)
                    <div className="muted" style={{ fontSize: '0.73rem' }}>
                      {rb.historicalSampleCount > 0 && rb.historicalSuccessRate !== null
                        ? `${Math.round(rb.historicalSuccessRate * 100)}% success (${rb.historicalSampleCount} runs)`
                        : 'Insufficient execution history (0 runs) · Recommendation only (approval required)'}
                    </div>
                  </div>
                  {canMutate && onExecuteRunbook && (
                    <button
                      type="button"
                      className="btn btn-sm"
                      onClick={() => onExecuteRunbook(rb.runbookId)}
                    >
                      Run
                    </button>
                  )}
                </div>
              ))}
            </div>
          )}
        </div>
      </div>
    </div>
  );
};

interface IntelligencePanelProps {
  token: string;
  incidents: IncidentView[];
  selectedIncidentId: string | null;
  canMutate: boolean;
  onSelectIncident: (id: string) => void;
}

export const IntelligencePanel: React.FC<IntelligencePanelProps> = ({
  token,
  incidents,
  selectedIncidentId,
  canMutate,
  onSelectIncident,
}) => {
  const [models, setModels] = useState<Record<string, unknown> | null>(null);
  const [history, setHistory] = useState<IntelligenceHistorySummaryView[]>([]);
  const [loadingMeta, setLoadingMeta] = useState(false);

  const loadCenter = useCallback(async () => {
    setLoadingMeta(true);
    try {
      const [m, h] = await Promise.all([
        api.getIntelligenceModels(token),
        api.listIntelligenceHistory(token),
      ]);
      setModels(m);
      setHistory(h);
    } catch {
      // handled in UI state
    } finally {
      setLoadingMeta(false);
    }
  }, [token]);

  useEffect(() => {
    void loadCenter();
  }, [loadCenter]);

  const activeIncidentId = selectedIncidentId ?? incidents[0]?.id ?? null;
  const evaluation = (models?.evaluation as Record<string, unknown> | undefined) ?? undefined;
  const anomEval = (evaluation?.anomalyDetection as Record<string, unknown> | undefined) ?? undefined;
  const simEval = (evaluation?.similarityRanking as Record<string, number> | undefined) ?? undefined;
  const recEval = (evaluation?.recurrenceRisk as Record<string, unknown> | undefined) ?? undefined;
  const anomCm = (anomEval?.confusionMatrix as Record<string, number> | undefined) ?? undefined;

  return (
    <section className="grid-2" style={{ alignItems: 'start' }}>
      <div className="card">
        <div className="card-header">
          <h2 className="card-title">
            <Brain size={17} /> Intelligence Center
          </h2>
          <select
            className="select"
            style={{ maxWidth: 280 }}
            value={activeIncidentId ?? ''}
            onChange={(e) => onSelectIncident(e.target.value)}
          >
            {incidents.length === 0 && <option value="">No incidents yet</option>}
            {incidents.map((inc) => (
              <option key={inc.id} value={inc.id}>
                [{inc.severity}] {inc.title}
              </option>
            ))}
          </select>
        </div>

        {!activeIncidentId ? (
          <div className="muted">
            Create or trigger an incident (e.g., via ShopFlow fault injection) to inspect ML
            fingerprinting, similarity matches, and root-cause evidence.
          </div>
        ) : (
          <IncidentIntelligenceCard
            token={token}
            incidentId={activeIncidentId}
            canMutate={canMutate}
          />
        )}
      </div>

      <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
        <div className="card">
          <div className="card-header">
            <h2 className="card-title">
              <Cpu size={17} /> Model Registry &amp; Honest Evaluation
            </h2>
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              disabled={loadingMeta}
              onClick={() => void loadCenter()}
            >
              <RefreshCw size={12} /> Sync
            </button>
          </div>

          {!models ? (
            <div className="muted">Loading model status...</div>
          ) : (
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8, fontSize: '0.86rem' }}>
              <div className="row-between">
                <span>Active Version</span>
                <strong>{String(models.modelVersion ?? 'unknown')}</strong>
              </div>
              <div className="row-between">
                <span>Python ML Status</span>
                <span
                  className={`badge ${
                    models.mlServiceConnected ? 'health-HEALTHY' : 'health-DEGRADED'
                  }`}
                >
                  {models.mlServiceConnected ? (
                    <>
                      <CheckCircle2 size={11} /> CONNECTED
                    </>
                  ) : (
                    'FALLBACK MODE'
                  )}
                </span>
              </div>

              {evaluation && (
                <div className="event-row">
                  <div style={{ fontWeight: 600, marginBottom: 4 }}>
                    <Info size={12} style={{ verticalAlign: 'text-bottom' }} /> Held-Out Synthetic
                    ShopFlow Benchmark
                  </div>
                  {anomEval && (
                    <div className="muted" style={{ fontSize: '0.8rem' }}>
                      IsolationForest Anomaly: Precision {String(anomEval.precision)} · Recall{' '}
                      {String(anomEval.recall)} · F1 {String(anomEval.f1)} · FPR{' '}
                      {String(anomEval.falsePositiveRate)} · PR-AUC {String(anomEval.prAuc)}
                      {anomCm && (
                        <> (CM: TP {anomCm.tp}, FP {anomCm.fp}, FN {anomCm.fn}, TN {anomCm.tn})</>
                      )}
                    </div>
                  )}
                  {simEval && (
                    <div className="muted" style={{ fontSize: '0.8rem', marginTop: 2 }}>
                      Similarity Ranking ({simEval.queryCount} held-out queries): Top-1{' '}
                      {simEval.top1Accuracy} · Top-3 {simEval.top3Accuracy}
                    </div>
                  )}
                  {recEval && (
                    <div className="muted" style={{ fontSize: '0.8rem', marginTop: 2 }}>
                      Recurrence Classifier: F1 {String(recEval.f1)} · ROC-AUC{' '}
                      {String(recEval.rocAuc)} · Brier {String(recEval.brierScore)}
                    </div>
                  )}
                  <div className="muted" style={{ fontSize: '0.75rem', fontStyle: 'italic', marginTop: 4 }}>
                    {String(evaluation.caveat ?? '')}
                  </div>
                </div>
              )}

              {typeof models.note === 'string' && (
                <div className="muted" style={{ fontSize: '0.8rem' }}>
                  {models.note}
                </div>
              )}
            </div>
          )}
        </div>

        <div className="card">
          <div className="card-header">
            <h2 className="card-title">
              <History size={17} /> Persisted Intelligence Snapshots ({history.length})
            </h2>
          </div>
          {history.length === 0 ? (
            <div className="muted">No persisted snapshots yet.</div>
          ) : (
            <div className="list">
              {history.slice(0, 8).map((item) => (
                <button
                  key={item.snapshotId}
                  type="button"
                  className="event-row row-between"
                  style={{ width: '100%', textAlign: 'left', cursor: 'pointer' }}
                  onClick={() => onSelectIncident(item.incidentId)}
                >
                  <div>
                    <strong style={{ fontSize: '0.84rem' }}>fp: {item.fingerprintHash}</strong>
                    <div className="muted" style={{ fontSize: '0.76rem' }}>
                      {item.modelVersion} {item.fallbackUsed ? '(fallback)' : ''} ·{' '}
                      {new Date(item.computedAt).toLocaleTimeString()}
                    </div>
                  </div>
                  <span className="badge">{item.recurrenceRiskBand}</span>
                </button>
              ))}
            </div>
          )}
        </div>
      </div>
    </section>
  );
};
