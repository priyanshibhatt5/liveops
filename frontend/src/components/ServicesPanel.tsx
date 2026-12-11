import React, { useMemo, useState } from 'react';
import {
  Activity,
  BarChart2,
  Download,
  GitCommit,
  Plus,
  RefreshCw,
  Save,
  Sliders,
} from 'lucide-react';
import { api } from '../api';
import type {
  ApplicationView,
  HealthCheckLogView,
  ServiceHealthStatus,
  ServiceView,
} from '../types';

interface ServicesPanelProps {
  token: string;
  services: ServiceView[];
  applications: ApplicationView[];
  initialAppFilter?: string;
  canMutate: boolean;
  onServiceCreated: (svc: ServiceView) => void;
  onServiceUpdated: (svc: ServiceView) => void;
  onSimulateWebhook: (svc: ServiceView) => void;
  onSimulateGithubPush: (svc: ServiceView) => void;
  onOpenTelemetry: (serviceId: string) => void;
}

export const ServicesPanel: React.FC<ServicesPanelProps> = ({
  token,
  services,
  applications,
  initialAppFilter = 'ALL',
  canMutate,
  onServiceCreated,
  onServiceUpdated,
  onSimulateWebhook,
  onSimulateGithubPush,
  onOpenTelemetry,
}) => {
  const [appFilter, setAppFilter] = useState<string>(initialAppFilter);
  const [healthFilter, setHealthFilter] = useState<ServiceHealthStatus | 'ALL'>('ALL');
  const [selectedServiceId, setSelectedServiceId] = useState<string | null>(services[0]?.id ?? null);
  const [checkLogs, setCheckLogs] = useState<HealthCheckLogView[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);

  // Registration form
  const [showCreate, setShowCreate] = useState(false);
  const [svcName, setSvcName] = useState('');
  const [svcAppId, setSvcAppId] = useState(applications[0]?.id ?? '');
  const [svcHealthUrl, setSvcHealthUrl] = useState('http://localhost:8095/health');
  const [svcInterval, setSvcInterval] = useState(30);
  const [svcThreshold, setSvcThreshold] = useState(2);
  const [svcTier, setSvcTier] = useState('CRITICAL_PATH');
  const [svcRuntime, setSvcRuntime] = useState('python-fastapi');
  const [svcVersion, setSvcVersion] = useState('v1-stable');
  const [svcPromUrl, setSvcPromUrl] = useState('');
  const [svcRepo, setSvcRepo] = useState('');

  // Monitoring config / metadata editor state
  const [editing, setEditing] = useState(false);
  const [editHealthUrl, setEditHealthUrl] = useState('');
  const [editInterval, setEditInterval] = useState(30);
  const [editThreshold, setEditThreshold] = useState(2);
  const [editTier, setEditTier] = useState('STANDARD');
  const [editRuntime, setEditRuntime] = useState('');
  const [editVersion, setEditVersion] = useState('');
  const [editPromUrl, setEditPromUrl] = useState('');
  const [editAppId, setEditAppId] = useState('');

  const filteredServices = useMemo(() => {
    return services.filter((s) => {
      if (appFilter !== 'ALL' && s.applicationId !== appFilter) return false;
      if (healthFilter !== 'ALL' && s.currentStatus !== healthFilter) return false;
      return true;
    });
  }, [services, appFilter, healthFilter]);

  const selectedService =
    services.find((s) => s.id === selectedServiceId) ?? filteredServices[0] ?? null;

  const selectService = async (svc: ServiceView) => {
    setSelectedServiceId(svc.id);
    setEditing(false);
    setStatusMessage(null);
    try {
      const logs = await api.listServiceChecks(token, svc.id);
      setCheckLogs(logs);
    } catch {
      setCheckLogs([]);
    }
  };

  const startEdit = (svc: ServiceView) => {
    setEditHealthUrl(svc.healthUrl);
    setEditInterval(svc.checkIntervalSeconds);
    setEditThreshold(svc.failureThreshold);
    setEditTier(svc.tier || 'STANDARD');
    setEditRuntime(svc.runtime || '');
    setEditVersion(svc.versionTag || '');
    setEditPromUrl(svc.prometheusScrapeUrl || '');
    setEditAppId(svc.applicationId || '');
    setEditing(true);
  };

  const handleCreate = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setStatusMessage(null);
    try {
      const created = await api.createService(token, {
        name: svcName.trim(),
        healthUrl: svcHealthUrl.trim(),
        checkIntervalSeconds: svcInterval,
        failureThreshold: svcThreshold,
        applicationId: svcAppId || null,
        githubRepo: svcRepo.trim() || null,
        tier: svcTier,
        runtime: svcRuntime.trim() || null,
        versionTag: svcVersion.trim() || null,
        prometheusScrapeUrl: svcPromUrl.trim() || null,
      });
      onServiceCreated(created);
      setSelectedServiceId(created.id);
      setSvcName('');
      setSvcPromUrl('');
      setSvcRepo('');
      setShowCreate(false);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to register service');
    }
  };

  const handleSaveConfig = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedService) return;
    setError(null);
    setStatusMessage(null);
    try {
      const updated = await api.updateService(token, selectedService.id, {
        healthUrl: editHealthUrl.trim(),
        checkIntervalSeconds: editInterval,
        failureThreshold: editThreshold,
        applicationId: editAppId || null,
        tier: editTier,
        runtime: editRuntime.trim(),
        versionTag: editVersion.trim(),
        prometheusScrapeUrl: editPromUrl.trim(),
      });
      onServiceUpdated(updated);
      setEditing(false);
      setStatusMessage('Updated monitoring configuration & metadata.');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update service config');
    }
  };

  const handleScrapeProm = async (svc: ServiceView) => {
    setError(null);
    setStatusMessage(null);
    try {
      const res = await api.scrapeServicePrometheus(token, svc.id);
      setStatusMessage(
        `Scraped ${res.acceptedCount} Prometheus metric(s) into LiveOps telemetry storage.`
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Prometheus scrape failed');
    }
  };

  const appNameFor = (appId: string | null) =>
    appId ? applications.find((a) => a.id === appId)?.name ?? 'Linked App' : 'Unassigned';

  return (
    <section className="workspace-grid">
      <div className="card">
        <div className="card-header">
          <h2 className="card-title">
            <Activity size={17} /> Monitored Services ({filteredServices.length})
          </h2>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <select
              className="select"
              style={{ width: 'auto', padding: '5px 10px' }}
              value={appFilter}
              onChange={(e) => setAppFilter(e.target.value)}
            >
              <option value="ALL">All Applications</option>
              {applications.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.name}
                </option>
              ))}
            </select>
            <select
              className="select"
              style={{ width: 'auto', padding: '5px 10px' }}
              value={healthFilter}
              onChange={(e) => setHealthFilter(e.target.value as ServiceHealthStatus | 'ALL')}
            >
              <option value="ALL">All Health States</option>
              <option value="HEALTHY">HEALTHY</option>
              <option value="DEGRADED">DEGRADED</option>
              <option value="DOWN">DOWN</option>
              <option value="UNKNOWN">UNKNOWN</option>
            </select>
            {canMutate && (
              <button
                type="button"
                className="btn btn-sm"
                onClick={() => setShowCreate((v) => !v)}
              >
                <Plus size={14} /> Register Service
              </button>
            )}
          </div>
        </div>

        {error && <div className="error-banner" style={{ marginBottom: 12 }}>{error}</div>}
        {statusMessage && (
          <div
            style={{
              marginBottom: 12,
              padding: '8px 12px',
              borderRadius: 10,
              background: 'rgba(34,197,94,0.1)',
              border: '1px solid rgba(34,197,94,0.35)',
              color: '#4ade80',
              fontSize: '0.84rem',
            }}
          >
            {statusMessage}
          </div>
        )}

        {showCreate && (
          <form className="inline-form" onSubmit={handleCreate}>
            <input
              className="input"
              placeholder="Service name (e.g. payment-service)"
              required
              value={svcName}
              onChange={(e) => setSvcName(e.target.value)}
            />
            <select
              className="select"
              value={svcAppId}
              onChange={(e) => setSvcAppId(e.target.value)}
            >
              <option value="">Application (recommended)</option>
              {applications.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.name} ({a.environment})
                </option>
              ))}
            </select>
            <input
              className="input"
              placeholder="Health URL"
              required
              value={svcHealthUrl}
              onChange={(e) => setSvcHealthUrl(e.target.value)}
            />
            <input
              className="input"
              placeholder="Prometheus /metrics URL (optional)"
              value={svcPromUrl}
              onChange={(e) => setSvcPromUrl(e.target.value)}
            />
            <select className="select" value={svcTier} onChange={(e) => setSvcTier(e.target.value)}>
              <option value="CRITICAL_PATH">CRITICAL_PATH</option>
              <option value="STANDARD">STANDARD</option>
              <option value="WORKER">WORKER</option>
              <option value="DATASTORE">DATASTORE</option>
            </select>
            <input
              className="input"
              placeholder="Runtime (e.g. python-fastapi)"
              value={svcRuntime}
              onChange={(e) => setSvcRuntime(e.target.value)}
            />
            <input
              className="input"
              placeholder="Version tag (e.g. v1-stable)"
              value={svcVersion}
              onChange={(e) => setSvcVersion(e.target.value)}
            />
            <input
              className="input"
              type="number"
              min={5}
              max={3600}
              value={svcInterval}
              onChange={(e) => setSvcInterval(Number(e.target.value))}
              title="Probe interval (sec)"
            />
            <input
              className="input"
              type="number"
              min={1}
              max={20}
              value={svcThreshold}
              onChange={(e) => setSvcThreshold(Number(e.target.value))}
              title="Failure threshold"
            />
            <input
              className="input"
              placeholder="GitHub repo (owner/repo)"
              value={svcRepo}
              onChange={(e) => setSvcRepo(e.target.value)}
            />
            <button className="btn btn-sm" type="submit">
              Save Service
            </button>
          </form>
        )}

        <div className="list">
          {filteredServices.length === 0 ? (
            <div className="muted">No monitored services match the current filter.</div>
          ) : (
            filteredServices.map((svc) => (
              <div
                key={svc.id}
                className={`item-card ${selectedService?.id === svc.id ? 'selected' : ''}`}
                onClick={() => void selectService(svc)}
              >
                <div className="row-between" style={{ marginBottom: 6 }}>
                  <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                    <strong>{svc.name}</strong>
                    <span className={`badge health-${svc.currentStatus}`}>
                      {svc.currentStatus}
                    </span>
                    <span className="pill">{svc.tier || 'STANDARD'}</span>
                    <span className="pill">{appNameFor(svc.applicationId)}</span>
                    {!svc.enabled && <span className="pill">PAUSED</span>}
                  </div>
                  <span className="muted mono" style={{ fontSize: '0.78rem' }}>
                    {svc.consecutiveFailures}/{svc.failureThreshold} fails
                  </span>
                </div>
                <div className="muted mono" style={{ fontSize: '0.78rem' }}>
                  {svc.healthUrl} · interval {svc.checkIntervalSeconds}s
                  {svc.runtime ? ` · ${svc.runtime}` : ''}
                  {svc.versionTag ? ` (${svc.versionTag})` : ''}
                </div>
              </div>
            ))
          )}
        </div>
      </div>

      <div className="card">
        <div className="card-header">
          <h2 className="card-title">
            <Sliders size={17} /> Service Details &amp; Health
          </h2>
          {selectedService && (
            <button
              type="button"
              className="btn btn-sm"
              onClick={() => onOpenTelemetry(selectedService.id)}
            >
              <BarChart2 size={14} /> Open Metric Charts
            </button>
          )}
        </div>

        {!selectedService ? (
          <div className="muted">Select a service to view its metadata, monitoring config, and health history.</div>
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
            <div
              style={{
                padding: 12,
                borderRadius: 12,
                background: 'var(--panel-inner)',
                border: '1px solid var(--border)',
              }}
            >
              <div className="row-between" style={{ marginBottom: 8 }}>
                <div>
                  <strong style={{ fontSize: '1.05rem' }}>{selectedService.name}</strong>{' '}
                  <span className={`badge health-${selectedService.currentStatus}`}>
                    {selectedService.currentStatus}
                  </span>
                </div>
                {canMutate && (
                  <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                    <button
                      type="button"
                      className="btn btn-secondary btn-sm"
                      onClick={async () => {
                        const updated = await api.probeService(token, selectedService.id);
                        onServiceUpdated(updated);
                        await selectService(updated);
                      }}
                    >
                      <RefreshCw size={13} /> Probe Now
                    </button>
                    {selectedService.prometheusScrapeUrl && (
                      <button
                        type="button"
                        className="btn btn-secondary btn-sm"
                        onClick={() => void handleScrapeProm(selectedService)}
                      >
                        <Download size={13} /> Scrape /metrics
                      </button>
                    )}
                    <button
                      type="button"
                      className="btn btn-secondary btn-sm"
                      onClick={() => startEdit(selectedService)}
                    >
                      Edit Config
                    </button>
                  </div>
                )}
              </div>

              <div className="muted mono" style={{ fontSize: '0.78rem', lineHeight: 1.7 }}>
                Service ID: {selectedService.id}
                <br />
                Service Key: {selectedService.serviceKey}
                <br />
                Application: {appNameFor(selectedService.applicationId)} · Tier: {selectedService.tier}
                {selectedService.runtime ? ` · Runtime: ${selectedService.runtime}` : ''}
                {selectedService.versionTag ? ` · Release: ${selectedService.versionTag}` : ''}
                <br />
                Health URL: {selectedService.healthUrl}
                {selectedService.prometheusScrapeUrl && (
                  <>
                    <br />
                    Prometheus URL: {selectedService.prometheusScrapeUrl}
                  </>
                )}
              </div>

              {canMutate && (
                <div style={{ display: 'flex', gap: 6, marginTop: 10, flexWrap: 'wrap' }}>
                  <button
                    type="button"
                    className="btn btn-danger btn-sm"
                    onClick={() => onSimulateWebhook(selectedService)}
                  >
                    Simulate Alert
                  </button>
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    onClick={() => onSimulateGithubPush(selectedService)}
                  >
                    <GitCommit size={13} /> Simulate Commit
                  </button>
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    onClick={async () => {
                      const updated = await api.toggleService(
                        token,
                        selectedService.id,
                        !selectedService.enabled
                      );
                      onServiceUpdated(updated);
                    }}
                  >
                    {selectedService.enabled ? 'Pause Probes' : 'Resume Probes'}
                  </button>
                </div>
              )}
            </div>

            {editing && (
              <form className="inline-form" onSubmit={handleSaveConfig}>
                <select
                  className="select"
                  value={editAppId}
                  onChange={(e) => setEditAppId(e.target.value)}
                >
                  <option value="">No Application</option>
                  {applications.map((a) => (
                    <option key={a.id} value={a.id}>
                      {a.name}
                    </option>
                  ))}
                </select>
                <input
                  className="input"
                  value={editHealthUrl}
                  onChange={(e) => setEditHealthUrl(e.target.value)}
                  placeholder="Health URL"
                  required
                />
                <input
                  className="input"
                  value={editPromUrl}
                  onChange={(e) => setEditPromUrl(e.target.value)}
                  placeholder="Prometheus /metrics URL"
                />
                <select
                  className="select"
                  value={editTier}
                  onChange={(e) => setEditTier(e.target.value)}
                >
                  <option value="CRITICAL_PATH">CRITICAL_PATH</option>
                  <option value="STANDARD">STANDARD</option>
                  <option value="WORKER">WORKER</option>
                  <option value="DATASTORE">DATASTORE</option>
                </select>
                <input
                  className="input"
                  value={editRuntime}
                  onChange={(e) => setEditRuntime(e.target.value)}
                  placeholder="Runtime"
                />
                <input
                  className="input"
                  value={editVersion}
                  onChange={(e) => setEditVersion(e.target.value)}
                  placeholder="Version Tag"
                />
                <input
                  className="input"
                  type="number"
                  min={5}
                  max={3600}
                  value={editInterval}
                  onChange={(e) => setEditInterval(Number(e.target.value))}
                />
                <input
                  className="input"
                  type="number"
                  min={1}
                  max={20}
                  value={editThreshold}
                  onChange={(e) => setEditThreshold(Number(e.target.value))}
                />
                <button type="submit" className="btn btn-sm">
                  <Save size={13} /> Save Changes
                </button>
              </form>
            )}

            <div>
              <strong style={{ display: 'block', marginBottom: 8 }}>
                Recent Health Check Probes ({checkLogs.length})
              </strong>
              <div className="list">
                {checkLogs.length === 0 ? (
                  <div className="muted">
                    No probe checks recorded yet. Click "Probe Now" to execute a live health check.
                  </div>
                ) : (
                  checkLogs.slice(0, 12).map((l) => (
                    <div key={l.id} className="event-row row-between">
                      <span>
                        <span className={`badge ${l.healthy ? 'health-HEALTHY' : 'health-DOWN'}`}>
                          {l.healthy ? 'OK' : 'FAIL'}
                        </span>{' '}
                        <span className="mono">{l.message}</span>
                      </span>
                      <span className="muted mono" style={{ fontSize: '0.78rem' }}>
                        {l.latencyMs} ms · {new Date(l.checkedAt).toLocaleTimeString()}
                      </span>
                    </div>
                  ))
                )}
              </div>
            </div>
          </div>
        )}
      </div>
    </section>
  );
};
