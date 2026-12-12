import React, { useMemo, useState } from 'react';
import { Brain, FlaskConical, History, Search } from 'lucide-react';
import type { IncidentSeverity, IncidentView, ServiceView } from '../types';

interface HistoricalIncidentsPanelProps {
  incidents: IncidentView[];
  services: ServiceView[];
  canMutate: boolean;
  onOpenDetails: (incidentId: string) => void;
  onOpenIntelligence: (incidentId: string) => void;
  onGenerateRegressionScenario: (incidentId: string) => Promise<void> | void;
}

const PAGE_SIZE = 8;

function formatDuration(startIso: string, endIso: string | null): string {
  if (!endIso) return '—';
  const sec = Math.max(0, Math.round((new Date(endIso).getTime() - new Date(startIso).getTime()) / 1000));
  if (sec < 60) return `${sec}s`;
  const m = Math.floor(sec / 60);
  const s = sec % 60;
  return `${m}m ${s}s`;
}

export const HistoricalIncidentsPanel: React.FC<HistoricalIncidentsPanelProps> = ({
  incidents,
  services,
  canMutate,
  onOpenDetails,
  onOpenIntelligence,
  onGenerateRegressionScenario,
}) => {
  const [search, setSearch] = useState('');
  const [severityFilter, setSeverityFilter] = useState<'ALL' | IncidentSeverity>('ALL');
  const [serviceFilter, setServiceFilter] = useState<string>('ALL');
  const [page, setPage] = useState(0);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const resolvedIncidents = useMemo(
    () =>
      incidents
        .filter((i) => i.status === 'RESOLVED')
        .filter((i) => severityFilter === 'ALL' || i.severity === severityFilter)
        .filter((i) => serviceFilter === 'ALL' || i.serviceId === serviceFilter)
        .filter((i) => {
          if (!search.trim()) return true;
          const q = search.trim().toLowerCase();
          return (
            i.title.toLowerCase().includes(q) ||
            (i.serviceName ?? '').toLowerCase().includes(q) ||
            (i.description ?? '').toLowerCase().includes(q) ||
            (i.fingerprint ?? '').toLowerCase().includes(q)
          );
        })
        .sort((a, b) => new Date(b.resolvedAt ?? b.updatedAt).getTime() - new Date(a.resolvedAt ?? a.updatedAt).getTime()),
    [incidents, severityFilter, serviceFilter, search]
  );

  const totalPages = Math.max(1, Math.ceil(resolvedIncidents.length / PAGE_SIZE));
  const safePage = Math.min(page, totalPages - 1);
  const pageItems = resolvedIncidents.slice(safePage * PAGE_SIZE, safePage * PAGE_SIZE + PAGE_SIZE);

  return (
    <section className="card">
      <div className="card-header">
        <div>
          <h2 className="card-title">
            <History size={18} /> Historical Incident Archive ({resolvedIncidents.length})
          </h2>
          <p className="muted" style={{ margin: '4px 0 0', fontSize: '0.82rem' }}>
            Resolved production and staging incidents preserved for ML similarity retrieval, MTTR review, and regression test generation.
          </p>
        </div>
      </div>

      <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', marginBottom: 14 }}>
        <div style={{ position: 'relative', flex: 1, minWidth: 220 }}>
          <Search size={14} style={{ position: 'absolute', left: 11, top: 11, color: '#8c8e99' }} />
          <input
            className="input"
            style={{ paddingLeft: 32 }}
            placeholder="Search resolved title, resolution note, or fingerprint..."
            value={search}
            onChange={(e) => {
              setPage(0);
              setSearch(e.target.value);
            }}
          />
        </div>
        <select
          className="select"
          style={{ width: 'auto' }}
          value={severityFilter}
          onChange={(e) => {
            setPage(0);
            setSeverityFilter(e.target.value as 'ALL' | IncidentSeverity);
          }}
        >
          <option value="ALL">All Severities</option>
          <option value="CRITICAL">CRITICAL</option>
          <option value="HIGH">HIGH</option>
          <option value="MEDIUM">MEDIUM</option>
          <option value="LOW">LOW</option>
        </select>
        <select
          className="select"
          style={{ width: 'auto' }}
          value={serviceFilter}
          onChange={(e) => {
            setPage(0);
            setServiceFilter(e.target.value);
          }}
        >
          <option value="ALL">All Services</option>
          {services.map((s) => (
            <option key={s.id} value={s.id}>
              {s.name}
            </option>
          ))}
        </select>
      </div>

      {error && <div className="error-banner" role="alert">{error}</div>}

      {pageItems.length === 0 ? (
        <div className="empty-box">
          No resolved incidents match the current search or filters yet.
        </div>
      ) : (
        <div className="list">
          {pageItems.map((inc) => (
            <div key={inc.id} className="event-row">
              <div className="row-between" style={{ marginBottom: 6 }}>
                <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                  <span className={`badge sev-${inc.severity}`}>{inc.severity}</span>
                  <strong>{inc.title}</strong>
                  <span className="pill">{inc.serviceName || 'Global'}</span>
                </div>
                <span className="muted mono" style={{ fontSize: '0.76rem' }}>
                  MTTR {formatDuration(inc.createdAt, inc.resolvedAt)} · Alerts {inc.alertCount}
                </span>
              </div>

              {inc.description && (
                <div style={{ fontSize: '0.84rem', marginBottom: 8 }}>
                  <span className="muted">Summary:</span> {inc.description}
                </div>
              )}

              <div className="row-between">
                <span className="muted mono" style={{ fontSize: '0.73rem' }}>
                  Resolved {new Date(inc.resolvedAt ?? inc.updatedAt).toLocaleString()} · fp={(inc.fingerprint ?? 'none').slice(0, 14)}
                </span>
                <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    onClick={() => onOpenDetails(inc.id)}
                  >
                    Inspect Details
                  </button>
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    onClick={() => onOpenIntelligence(inc.id)}
                  >
                    <Brain size={13} /> Intelligence
                  </button>
                  {canMutate && inc.serviceId && (
                    <button
                      type="button"
                      className="btn btn-sm"
                      disabled={busyId === inc.id}
                      onClick={async () => {
                        setBusyId(inc.id);
                        setError(null);
                        try {
                          await onGenerateRegressionScenario(inc.id);
                        } catch (err) {
                          setError(err instanceof Error ? err.message : 'Failed to generate scenario');
                        } finally {
                          setBusyId(null);
                        }
                      }}
                    >
                      <FlaskConical size={13} /> {busyId === inc.id ? 'Generating...' : 'Generate Regression'}
                    </button>
                  )}
                </div>
              </div>
            </div>
          ))}
        </div>
      )}

      <div className="row-between" style={{ marginTop: 14 }}>
        <span className="muted" style={{ fontSize: '0.8rem' }}>
          Page {safePage + 1} of {totalPages} · {resolvedIncidents.length} resolved incidents
        </span>
        <div style={{ display: 'flex', gap: 8 }}>
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            disabled={safePage <= 0}
            onClick={() => setPage((p) => Math.max(0, p - 1))}
          >
            Previous
          </button>
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            disabled={safePage + 1 >= totalPages}
            onClick={() => setPage((p) => Math.min(totalPages - 1, p + 1))}
          >
            Next
          </button>
        </div>
      </div>
    </section>
  );
};
