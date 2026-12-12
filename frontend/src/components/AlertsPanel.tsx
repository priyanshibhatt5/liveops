import React, { useCallback, useEffect, useState } from 'react';
import { AlertTriangle, ExternalLink, RefreshCw, Search } from 'lucide-react';
import { api } from '../api';
import type { AlertRecordView, IncidentSeverity, ServiceView } from '../types';

interface AlertsPanelProps {
  token: string;
  services: ServiceView[];
  onOpenIncident: (incidentId: string) => void;
}

export const AlertsPanel: React.FC<AlertsPanelProps> = ({
  token,
  services,
  onOpenIncident,
}) => {
  const [alerts, setAlerts] = useState<AlertRecordView[]>([]);
  const [selectedAlertId, setSelectedAlertId] = useState<string | null>(null);
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'FIRING' | 'RESOLVED'>('ALL');
  const [severityFilter, setSeverityFilter] = useState<'ALL' | IncidentSeverity>('ALL');
  const [serviceFilter, setServiceFilter] = useState<string>('ALL');
  const [searchText, setSearchText] = useState('');
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const PAGE_SIZE = 10;

  const loadAlerts = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const rows = await api.listAlerts(token, {
        serviceId: serviceFilter !== 'ALL' ? serviceFilter : undefined,
        status: statusFilter !== 'ALL' ? statusFilter : undefined,
        severity: severityFilter !== 'ALL' ? severityFilter : undefined,
        limit: 100,
      });
      setAlerts(rows);
      setSelectedAlertId((curr) =>
        curr && rows.some((r) => r.id === curr) ? curr : rows[0]?.id ?? null
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load alerts');
    } finally {
      setLoading(false);
    }
  }, [token, serviceFilter, statusFilter, severityFilter]);

  useEffect(() => {
    void loadAlerts();
  }, [loadAlerts]);

  const visibleAlerts = alerts.filter((a) => {
    if (!searchText.trim()) return true;
    const q = searchText.trim().toLowerCase();
    return (
      a.alertName.toLowerCase().includes(q) ||
      (a.summary ?? '').toLowerCase().includes(q) ||
      a.fingerprint.toLowerCase().includes(q) ||
      (a.groupKey ?? '').toLowerCase().includes(q)
    );
  });

  const totalPages = Math.max(1, Math.ceil(visibleAlerts.length / PAGE_SIZE));
  const safePage = Math.min(page, totalPages - 1);
  const pagedAlerts = visibleAlerts.slice(safePage * PAGE_SIZE, safePage * PAGE_SIZE + PAGE_SIZE);
  const selected = visibleAlerts.find((a) => a.id === selectedAlertId) ?? pagedAlerts[0] ?? null;
  const serviceNameFor = (id: string | null) =>
    id ? services.find((s) => s.id === id)?.name ?? id : 'Unassigned';

  return (
    <section className="workspace-grid">
      <div className="card">
        <div className="card-header">
          <h2 className="card-title">
            <AlertTriangle size={17} /> Ingested Alert Feed ({visibleAlerts.length})
          </h2>
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            onClick={() => void loadAlerts()}
            disabled={loading}
          >
            <RefreshCw size={13} /> {loading ? 'Loading...' : 'Refresh'}
          </button>
        </div>

        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 12 }}>
          <select
            className="select"
            style={{ width: 'auto', padding: '5px 10px' }}
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as 'ALL' | 'FIRING' | 'RESOLVED')}
          >
            <option value="ALL">All States</option>
            <option value="FIRING">FIRING</option>
            <option value="RESOLVED">RESOLVED</option>
          </select>

          <select
            className="select"
            style={{ width: 'auto', padding: '5px 10px' }}
            value={severityFilter}
            onChange={(e) => setSeverityFilter(e.target.value as 'ALL' | IncidentSeverity)}
          >
            <option value="ALL">All Severities</option>
            <option value="CRITICAL">CRITICAL</option>
            <option value="HIGH">HIGH</option>
            <option value="MEDIUM">MEDIUM</option>
            <option value="LOW">LOW</option>
          </select>

          <select
            className="select"
            style={{ width: 'auto', padding: '5px 10px' }}
            value={serviceFilter}
            onChange={(e) => setServiceFilter(e.target.value)}
          >
            <option value="ALL">All Services</option>
            {services.map((s) => (
              <option key={s.id} value={s.id}>
                {s.name}
              </option>
            ))}
          </select>

          <div style={{ position: 'relative', flex: 1, minWidth: 150 }}>
            <Search
              size={13}
              style={{ position: 'absolute', left: 10, top: 10, color: '#8c8e99' }}
            />
            <input
              className="input"
              style={{ paddingLeft: 28 }}
              placeholder="Filter alert, fingerprint, group..."
              value={searchText}
              onChange={(e) => setSearchText(e.target.value)}
            />
          </div>
        </div>

        {error && <div className="error-banner" style={{ marginBottom: 12 }}>{error}</div>}

        <div className="list">
          {loading && alerts.length === 0 ? (
            <div className="empty-box">Loading alerts feed...</div>
          ) : pagedAlerts.length === 0 ? (
            <div className="muted">
              No ingested alerts found. Trigger an Alertmanager webhook, API alert, health failure, or metric anomaly.
            </div>
          ) : (
            pagedAlerts.map((al) => (
              <div
                key={al.id}
                className={`item-card ${selected?.id === al.id ? 'selected' : ''}`}
                onClick={() => setSelectedAlertId(al.id)}
              >
                <div className="row-between" style={{ marginBottom: 6 }}>
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap', alignItems: 'center' }}>
                    <span className={`badge sev-${al.severity}`}>{al.severity}</span>
                    <span className={`badge ${al.status === 'FIRING' ? 'sev-CRITICAL' : 'health-HEALTHY'}`}>
                      {al.status}
                    </span>
                    <span className="pill">{al.source}</span>
                  </div>
                  <span className="muted" style={{ fontSize: '0.78rem' }}>
                    {new Date(al.receivedAt).toLocaleTimeString()}
                  </span>
                </div>
                <div style={{ fontWeight: 600 }}>{al.alertName}</div>
                <div className="muted" style={{ fontSize: '0.82rem', marginTop: 2 }}>
                  {al.summary || al.description || '—'} · Service: {serviceNameFor(al.serviceId)}
                </div>
              </div>
            ))
          )}
        </div>

        <div className="row-between" style={{ marginTop: 12 }}>
          <span className="muted" style={{ fontSize: '0.78rem' }}>
            Page {safePage + 1} of {totalPages}
          </span>
          <div style={{ display: 'flex', gap: 6 }}>
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              disabled={safePage <= 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
            >
              Prev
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
      </div>

      <div className="card">
        <div className="card-header">
          <h2 className="card-title">Alert Details &amp; Correlation</h2>
          {selected?.incidentId && (
            <button
              type="button"
              className="btn btn-sm"
              onClick={() => onOpenIncident(selected.incidentId!)}
            >
              <ExternalLink size={13} /> Open Correlated Incident
            </button>
          )}
        </div>

        {!selected ? (
          <div className="muted">Select an alert record from the feed to inspect its payload, fingerprint, and incident link.</div>
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
              <span className={`badge sev-${selected.severity}`}>{selected.severity}</span>
              <span className={`badge ${selected.status === 'FIRING' ? 'sev-CRITICAL' : 'health-HEALTHY'}`}>
                {selected.status}
              </span>
              <span className="pill">Source: {selected.source}</span>
              <span className="pill">Service: {serviceNameFor(selected.serviceId)}</span>
            </div>

            <div>
              <h3 style={{ margin: '0 0 4px', fontSize: '1.05rem' }}>{selected.alertName}</h3>
              <div className="muted">{selected.description || selected.summary || 'No description'}</div>
            </div>

            <div
              className="mono"
              style={{
                padding: 12,
                borderRadius: 12,
                background: 'var(--panel-inner)',
                border: '1px solid var(--border)',
                fontSize: '0.78rem',
                lineHeight: 1.7,
              }}
            >
              Alert ID: {selected.id}
              <br />
              Fingerprint: {selected.fingerprint}
              <br />
              Group Key: {selected.groupKey || '—'}
              <br />
              Idempotency Key: {selected.idempotencyKey}
              <br />
              Starts At: {new Date(selected.startsAt).toLocaleString()}
              <br />
              Ends At: {selected.endsAt ? new Date(selected.endsAt).toLocaleString() : 'Active / Open'}
              <br />
              Incident ID: {selected.incidentId || 'Unlinked'}
            </div>

            <div>
              <strong style={{ fontSize: '0.84rem', display: 'block', marginBottom: 4 }}>
                Labels
              </strong>
              <pre
                className="mono muted"
                style={{
                  margin: 0,
                  padding: 10,
                  borderRadius: 10,
                  background: 'var(--panel-inner)',
                  border: '1px solid var(--border)',
                  whiteSpace: 'pre-wrap',
                  fontSize: '0.76rem',
                }}
              >
                {selected.labelsJson || '{}'}
              </pre>
            </div>

            <div>
              <strong style={{ fontSize: '0.84rem', display: 'block', marginBottom: 4 }}>
                Annotations
              </strong>
              <pre
                className="mono muted"
                style={{
                  margin: 0,
                  padding: 10,
                  borderRadius: 10,
                  background: 'var(--panel-inner)',
                  border: '1px solid var(--border)',
                  whiteSpace: 'pre-wrap',
                  fontSize: '0.76rem',
                }}
              >
                {selected.annotationsJson || '{}'}
              </pre>
            </div>
          </div>
        )}
      </div>
    </section>
  );
};
