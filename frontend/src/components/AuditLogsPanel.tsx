import React, { useCallback, useEffect, useState } from 'react';
import { FileClock, RefreshCw, Search, ShieldAlert } from 'lucide-react';
import { api } from '../api';
import type { AuditLogView, Role } from '../types';

interface AuditLogsPanelProps {
  token: string;
  userRole: Role;
}

export const AuditLogsPanel: React.FC<AuditLogsPanelProps> = ({ token, userRole }) => {
  const canViewAudit = userRole === 'ORGANIZATION_OWNER' || userRole === 'ADMIN';

  const [actionFilter, setActionFilter] = useState('');
  const [searchText, setSearchText] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);
  const [rows, setRows] = useState<AuditLogView[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadLogs = useCallback(async () => {
    if (!canViewAudit) return;
    setLoading(true);
    setError(null);
    try {
      const resp = await api.listAuditLogs(token, {
        action: actionFilter || undefined,
        page,
        size,
      });
      setRows(resp.content);
      setTotalElements(resp.totalElements);
      setTotalPages(resp.totalPages);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load audit logs');
    } finally {
      setLoading(false);
    }
  }, [token, canViewAudit, actionFilter, page, size]);

  useEffect(() => {
    void loadLogs();
  }, [loadLogs]);

  if (!canViewAudit) {
    return (
      <section className="card">
        <div className="card-header">
          <h2 className="card-title">
            <ShieldAlert size={18} /> Security Audit Logs
          </h2>
        </div>
        <div className="empty-box">
          Audit log access requires <strong>ORGANIZATION_OWNER</strong> or <strong>ADMIN</strong> role. Current role: <span className="pill">{userRole}</span>.
        </div>
      </section>
    );
  }

  const visible = rows.filter((r) => {
    if (!searchText.trim()) return true;
    const q = searchText.trim().toLowerCase();
    return (
      r.action.toLowerCase().includes(q) ||
      (r.actorEmail ?? '').toLowerCase().includes(q) ||
      r.resourceType.toLowerCase().includes(q) ||
      (r.resourceId ?? '').toLowerCase().includes(q) ||
      (r.details ?? '').toLowerCase().includes(q)
    );
  });

  return (
    <section className="card">
      <div className="card-header">
        <div>
          <h2 className="card-title">
            <FileClock size={18} /> Immutable Security &amp; Operations Audit Logs ({totalElements})
          </h2>
          <p className="muted" style={{ margin: '4px 0 0', fontSize: '0.82rem' }}>
            Tenant-isolated audit trail covering authentication, RBAC changes, API key rotation, experiments, deployments, and remediations.
          </p>
        </div>
        <button
          type="button"
          className="btn btn-secondary btn-sm"
          disabled={loading}
          onClick={() => void loadLogs()}
        >
          <RefreshCw size={13} /> {loading ? 'Loading...' : 'Refresh'}
        </button>
      </div>

      <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap', marginBottom: 14 }}>
        <input
          className="input"
          style={{ width: 220 }}
          placeholder="Filter exact action (e.g. ORG_UPDATED)"
          aria-label="Filter by audit action"
          value={actionFilter}
          onChange={(e) => {
            setPage(0);
            setActionFilter(e.target.value);
          }}
        />
        <div style={{ position: 'relative', flex: 1, minWidth: 220 }}>
          <Search size={14} style={{ position: 'absolute', left: 11, top: 11, color: '#8c8e99' }} />
          <input
            className="input"
            style={{ paddingLeft: 32 }}
            placeholder="Search actor email, resource, correlation ID, or details..."
            aria-label="Search loaded audit logs"
            value={searchText}
            onChange={(e) => setSearchText(e.target.value)}
          />
        </div>
        <select
          className="select"
          style={{ width: 'auto' }}
          aria-label="Audit logs page size"
          value={size}
          onChange={(e) => {
            setPage(0);
            setSize(Number(e.target.value));
          }}
        >
          <option value={10}>10 / page</option>
          <option value={20}>20 / page</option>
          <option value={50}>50 / page</option>
        </select>
      </div>

      {error && <div className="error-banner" role="alert">{error}</div>}

      {loading && rows.length === 0 ? (
        <div className="empty-box">Loading audit trail...</div>
      ) : visible.length === 0 ? (
        <div className="empty-box">No audit events match the active filters.</div>
      ) : (
        <div className="list">
          {visible.map((log) => (
            <div key={log.id} className="event-row">
              <div className="row-between" style={{ marginBottom: 4 }}>
                <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                  <span className="pill">{log.action}</span>
                  <strong>{log.resourceType}</strong>
                  {log.resourceId && <span className="muted mono">{log.resourceId.slice(0, 14)}</span>}
                </div>
                <span className="muted mono" style={{ fontSize: '0.76rem' }}>
                  {new Date(log.createdAt).toLocaleString()}
                </span>
              </div>
              <div style={{ fontSize: '0.84rem' }}>{log.details || '—'}</div>
              <div className="muted mono" style={{ fontSize: '0.73rem', marginTop: 4 }}>
                actor={log.actorEmail || 'system'}
                {log.correlationId ? ` · corr=${log.correlationId}` : ''}
              </div>
            </div>
          ))}
        </div>
      )}

      <div className="row-between" style={{ marginTop: 14 }}>
        <span className="muted" style={{ fontSize: '0.8rem' }}>
          Page {totalPages === 0 ? 0 : page + 1} of {totalPages} · {totalElements} total records
        </span>
        <div style={{ display: 'flex', gap: 8 }}>
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            disabled={page <= 0 || loading}
            onClick={() => setPage((p) => Math.max(0, p - 1))}
          >
            Previous
          </button>
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            disabled={page + 1 >= totalPages || loading}
            onClick={() => setPage((p) => p + 1)}
          >
            Next
          </button>
        </div>
      </div>
    </section>
  );
};
