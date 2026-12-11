import React, { useCallback, useEffect, useState } from 'react';
import { Boxes, Check, Copy, KeyRound, Plus, RefreshCw, Terminal, Trash2 } from 'lucide-react';
import { api } from '../api';
import type { ApiKeyMetadata, ApplicationView, CreatedApiKeyView, ServiceView, TeamView } from '../types';

interface ApplicationsPanelProps {
  token: string;
  applications: ApplicationView[];
  services: ServiceView[];
  teams: TeamView[];
  canMutate: boolean;
  canAdmin: boolean;
  onApplicationCreated: (app: ApplicationView) => void;
  onSelectApplicationServices: (appId: string) => void;
}

export const ApplicationsPanel: React.FC<ApplicationsPanelProps> = ({
  token,
  applications,
  services,
  teams,
  canMutate,
  canAdmin,
  onApplicationCreated,
  onSelectApplicationServices,
}) => {
  const [selectedAppId, setSelectedAppId] = useState<string | null>(applications[0]?.id ?? null);
  const [keys, setKeys] = useState<ApiKeyMetadata[]>([]);
  const [loadingKeys, setLoadingKeys] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [freshKey, setFreshKey] = useState<CreatedApiKeyView | null>(null);
  const [copied, setCopied] = useState(false);

  // Registration form state
  const [showCreateForm, setShowCreateForm] = useState(false);
  const [appName, setAppName] = useState('');
  const [appEnv, setAppEnv] = useState('staging');
  const [appRepo, setAppRepo] = useState('');
  const [ownerTeamId, setOwnerTeamId] = useState('');
  const [newKeyName, setNewKeyName] = useState('');

  useEffect(() => {
    if (!selectedAppId && applications.length > 0) {
      setSelectedAppId(applications[0].id);
    }
  }, [applications, selectedAppId]);

  const loadKeys = useCallback(
    async (appId: string) => {
      setLoadingKeys(true);
      setError(null);
      try {
        const result = await api.listApiKeys(token, appId);
        setKeys(result);
      } catch (err) {
        setError(err instanceof Error ? err.message : 'Failed to load API keys');
      } finally {
        setLoadingKeys(false);
      }
    },
    [token]
  );

  useEffect(() => {
    if (selectedAppId) {
      void loadKeys(selectedAppId);
    } else {
      setKeys([]);
    }
  }, [selectedAppId, loadKeys]);

  const selectedApp = applications.find((a) => a.id === selectedAppId) ?? null;
  const appServices = services.filter((s) => s.applicationId === selectedAppId);

  const handleCreateApp = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    try {
      const created = await api.createApplication(token, {
        name: appName.trim(),
        environment: appEnv,
        repoUrl: appRepo.trim() || undefined,
        ownerTeamId: ownerTeamId || null,
      });
      onApplicationCreated(created);
      setSelectedAppId(created.id);
      setAppName('');
      setAppRepo('');
      setOwnerTeamId('');
      setShowCreateForm(false);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to register application');
    }
  };

  const handleIssueKey = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedAppId || !newKeyName.trim()) return;
    setError(null);
    try {
      const created = await api.createApiKey(token, selectedAppId, newKeyName.trim());
      setFreshKey(created);
      setNewKeyName('');
      await loadKeys(selectedAppId);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to issue ingestion API key');
    }
  };

  const handleRotateKey = async (keyId: string) => {
    if (!selectedAppId) return;
    setError(null);
    try {
      const rotated = await api.rotateApiKey(token, selectedAppId, keyId);
      setFreshKey(rotated);
      await loadKeys(selectedAppId);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to rotate API key');
    }
  };

  const handleRevokeKey = async (keyId: string) => {
    if (!selectedAppId) return;
    setError(null);
    try {
      await api.revokeApiKey(token, selectedAppId, keyId);
      await loadKeys(selectedAppId);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to revoke API key');
    }
  };

  const copyRawKey = async (value: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      // clipboard unavailable in non-HTTPS test contexts
    }
  };

  return (
    <section className="workspace-grid">
      <div className="card">
        <div className="card-header">
          <h2 className="card-title">
            <Boxes size={17} /> Registered Applications ({applications.length})
          </h2>
          {canMutate && (
            <button
              type="button"
              className="btn btn-sm"
              onClick={() => setShowCreateForm((v) => !v)}
            >
              <Plus size={14} /> Register Application
            </button>
          )}
        </div>

        {error && <div className="error-banner" style={{ marginBottom: 12 }}>{error}</div>}

        {showCreateForm && (
          <form className="inline-form" onSubmit={handleCreateApp}>
            <input
              className="input"
              placeholder="Application name (e.g. ShopFlow)"
              required
              value={appName}
              onChange={(e) => setAppName(e.target.value)}
            />
            <select
              className="select"
              value={appEnv}
              onChange={(e) => setAppEnv(e.target.value)}
            >
              <option value="production">production</option>
              <option value="staging">staging</option>
              <option value="development">development</option>
            </select>
            <input
              className="input"
              placeholder="Git repository URL (optional)"
              value={appRepo}
              onChange={(e) => setAppRepo(e.target.value)}
            />
            <select
              className="select"
              value={ownerTeamId}
              onChange={(e) => setOwnerTeamId(e.target.value)}
            >
              <option value="">Owner team (optional)</option>
              {teams.map((t) => (
                <option key={t.id} value={t.id}>
                  {t.name}
                </option>
              ))}
            </select>
            <button className="btn btn-sm" type="submit">
              Create Application
            </button>
          </form>
        )}

        <div className="list">
          {applications.length === 0 ? (
            <div className="muted">
              No applications registered yet. Register an application (such as ShopFlow) to generate ingestion API credentials and attach monitored services.
            </div>
          ) : (
            applications.map((app) => {
              const linkedCount = services.filter((s) => s.applicationId === app.id).length;
              return (
                <div
                  key={app.id}
                  className={`item-card ${selectedAppId === app.id ? 'selected' : ''}`}
                  onClick={() => setSelectedAppId(app.id)}
                >
                  <div className="row-between" style={{ marginBottom: 6 }}>
                    <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                      <strong>{app.name}</strong>
                      <span className="pill">{app.environment}</span>
                      <span className="pill">{linkedCount} services</span>
                    </div>
                    <button
                      type="button"
                      className="btn btn-secondary btn-sm"
                      onClick={(e) => {
                        e.stopPropagation();
                        onSelectApplicationServices(app.id);
                      }}
                    >
                      View Services
                    </button>
                  </div>
                  <div className="muted mono" style={{ fontSize: '0.78rem' }}>
                    slug: {app.slug}
                    {app.ownerTeamName ? ` · team: ${app.ownerTeamName}` : ''}
                    {app.repoUrl ? ` · ${app.repoUrl}` : ''}
                  </div>
                </div>
              );
            })
          )}
        </div>
      </div>

      <div className="card">
        <div className="card-header">
          <h2 className="card-title">
            <KeyRound size={17} /> Ingestion API Credentials &amp; Integration
          </h2>
          {selectedApp && <span className="pill">{selectedApp.name}</span>}
        </div>

        {!selectedApp ? (
          <div className="muted">Select an application on the left to manage X-LiveOps-Key credentials.</div>
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
            {freshKey && freshKey.metadata.applicationId === selectedApp.id && (
              <div
                style={{
                  padding: 12,
                  borderRadius: 12,
                  border: '1px solid rgba(34, 197, 94, 0.35)',
                  background: 'rgba(34, 197, 94, 0.08)',
                }}
              >
                <div className="row-between" style={{ marginBottom: 6 }}>
                  <strong style={{ color: '#4ade80' }}>
                    Save this key now — raw secret is shown only once
                  </strong>
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    onClick={() => copyRawKey(freshKey.rawKey)}
                  >
                    {copied ? <Check size={13} /> : <Copy size={13} />}{' '}
                    {copied ? 'Copied' : 'Copy Key'}
                  </button>
                </div>
                <div className="mono" style={{ wordBreak: 'break-all', fontSize: '0.84rem' }}>
                  {freshKey.rawKey}
                </div>
              </div>
            )}

            {canAdmin && (
              <form className="inline-form" onSubmit={handleIssueKey}>
                <input
                  className="input"
                  placeholder="Key label (e.g. shopflow-agent)"
                  required
                  value={newKeyName}
                  onChange={(e) => setNewKeyName(e.target.value)}
                />
                <button className="btn btn-sm" type="submit">
                  <Plus size={14} /> Issue X-LiveOps-Key
                </button>
              </form>
            )}

            <div className="list">
              {loadingKeys ? (
                <div className="muted">Loading API credentials...</div>
              ) : keys.length === 0 ? (
                <div className="muted">No API keys issued for this application yet.</div>
              ) : (
                keys.map((k) => (
                  <div key={k.id} className="event-row row-between">
                    <div>
                      <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                        <strong>{k.name}</strong>
                        <span className={`badge ${k.active ? 'health-HEALTHY' : 'health-DOWN'}`}>
                          {k.active ? 'ACTIVE' : 'REVOKED'}
                        </span>
                      </div>
                      <div className="muted mono" style={{ fontSize: '0.78rem', marginTop: 4 }}>
                        prefix: {k.keyPrefix} · last used:{' '}
                        {k.lastUsedAt ? new Date(k.lastUsedAt).toLocaleString() : 'never'}
                      </div>
                    </div>
                    {canAdmin && k.active && (
                      <div style={{ display: 'flex', gap: 6 }}>
                        <button
                          type="button"
                          className="btn btn-secondary btn-sm"
                          onClick={() => handleRotateKey(k.id)}
                          title="Rotate key"
                        >
                          <RefreshCw size={13} /> Rotate
                        </button>
                        <button
                          type="button"
                          className="btn btn-danger btn-sm"
                          onClick={() => handleRevokeKey(k.id)}
                          title="Revoke key"
                        >
                          <Trash2 size={13} /> Revoke
                        </button>
                      </div>
                    )}
                  </div>
                ))
              )}
            </div>

            <div
              style={{
                padding: 12,
                borderRadius: 12,
                background: 'var(--panel-inner)',
                border: '1px solid var(--border)',
              }}
            >
              <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 8 }}>
                <Terminal size={15} />
                <strong>External App &amp; OTLP / Prometheus Integration</strong>
              </div>
              <pre
                className="mono muted"
                style={{
                  margin: 0,
                  whiteSpace: 'pre-wrap',
                  fontSize: '0.76rem',
                  lineHeight: 1.5,
                }}
              >{`# 1. Push metrics via X-LiveOps-Key
curl -X POST http://localhost:8080/api/v1/telemetry/metrics \\
  -H "X-LiveOps-Key: <RAW_KEY>" -H "Content-Type: application/json" \\
  -d '{"serviceId":"${appServices[0]?.id ?? '<SERVICE_UUID>'}","metricName":"http.latency.p95","value":42.5,"unit":"ms"}'

# 2. Or push OpenTelemetry OTLP-JSON to /api/v1/telemetry/otel/{metrics,logs}
# 3. Or configure prometheusScrapeUrl on a service & run Prometheus scrape`}</pre>
            </div>
          </div>
        )}
      </div>
    </section>
  );
};
