import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Activity,
  AlertTriangle,
  BarChart3,
  BellRing,
  CheckCircle2,
  GitBranch,
  LogOut,
  MessageSquare,
  Plus,
  RefreshCw,
  Send,
  Server,
  Shield,
  Trash2,
  Users,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { api } from './api';
import { createLiveOpsStompClient } from './ws';
import type {
  AnalyticsView,
  AuthResponse,
  BlastRadiusView,
  EscalationPolicyView,
  HealthCheckLogView,
  IncidentEventView,
  IncidentSeverity,
  IncidentStatus,
  IncidentView,
  OnlineResponderView,
  OutboxEventView,
  Role,
  ServiceDependencyView,
  ServiceView,
  UserView,
} from './types';

const TOKEN_STORAGE_KEY = 'liveops_token';

function formatTime(iso: string | null): string {
  if (!iso) return '—';
  return new Date(iso).toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

function formatDurationSeconds(sec: number): string {
  if (!sec) return '0s';
  if (sec < 60) return `${Math.round(sec)}s`;
  const mins = Math.floor(sec / 60);
  const rem = Math.round(sec % 60);
  return `${mins}m ${rem}s`;
}

export default function App() {
  const [token, setToken] = useState<string | null>(() =>
    localStorage.getItem(TOKEN_STORAGE_KEY)
  );
  const [user, setUser] = useState<UserView | null>(null);
  const [wsConnected, setWsConnected] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Auth form state
  const [authMode, setAuthMode] = useState<'login' | 'register'>('register');
  const [orgName, setOrgName] = useState('Acme Engineering');
  const [fullName, setFullName] = useState('Alex Rivera');
  const [email, setEmail] = useState('alex@acme.io');
  const [password, setPassword] = useState('Password123!');
  const [authLoading, setAuthLoading] = useState(false);

  // Workspace data
  const [activeTab, setActiveTab] = useState<
    'incidents' | 'services' | 'topology' | 'analytics' | 'team'
  >('incidents');
  const [services, setServices] = useState<ServiceView[]>([]);
  const [incidents, setIncidents] = useState<IncidentView[]>([]);
  const [members, setMembers] = useState<UserView[]>([]);
  const [onlineResponders, setOnlineResponders] = useState<OnlineResponderView[]>([]);
  const [analytics, setAnalytics] = useState<AnalyticsView | null>(null);
  const [policies, setPolicies] = useState<EscalationPolicyView[]>([]);
  const [outboxEvents, setOutboxEvents] = useState<OutboxEventView[]>([]);
  const [dependencies, setDependencies] = useState<ServiceDependencyView[]>([]);
  const [blastRadius, setBlastRadius] = useState<BlastRadiusView | null>(null);

  const [statusFilter, setStatusFilter] = useState<IncidentStatus | 'ALL'>('ALL');
  const [selectedIncidentId, setSelectedIncidentId] = useState<string | null>(null);
  const [incidentEvents, setIncidentEvents] = useState<IncidentEventView[]>([]);
  const [chatText, setChatText] = useState('');

  // Service creation & logs
  const [showServiceForm, setShowServiceForm] = useState(false);
  const [svcName, setSvcName] = useState('');
  const [svcUrl, setSvcUrl] = useState('http://localhost:8080/actuator/health');
  const [svcInterval, setSvcInterval] = useState(30);
  const [svcThreshold, setSvcThreshold] = useState(2);
  const [selectedServiceLogs, setSelectedServiceLogs] = useState<{
    serviceName: string;
    logs: HealthCheckLogView[];
  } | null>(null);

  // Manual incident creation
  const [showIncidentForm, setShowIncidentForm] = useState(false);
  const [incTitle, setIncTitle] = useState('');
  const [incDesc, setIncDesc] = useState('');
  const [incSeverity, setIncSeverity] = useState<IncidentSeverity>('HIGH');
  const [incServiceId, setIncServiceId] = useState<string>('');

  // Policy & Dependency forms
  const [policyName, setPolicyName] = useState('Default P1 Escalation');
  const [ackTimeout, setAckTimeout] = useState(5);
  const [resolveSla, setResolveSla] = useState(30);
  const [escalateToUserId, setEscalateToUserId] = useState('');
  const [policyWebhookUrl, setPolicyWebhookUrl] = useState('');
  const [depSourceId, setDepSourceId] = useState('');
  const [depTargetId, setDepTargetId] = useState('');

  // Team member creation
  const [memberName, setMemberName] = useState('');
  const [memberEmail, setMemberEmail] = useState('');
  const [memberPassword, setMemberPassword] = useState('Password123!');
  const [memberRole, setMemberRole] = useState<Role>('RESPONDER');

  const canMutate = user?.role === 'ADMIN' || user?.role === 'RESPONDER';

  const loadWorkspace = useCallback(async (jwt: string) => {
    try {
      const [me, svcs, incs, team, stats, pols, deps, outbox, online] =
        await Promise.all([
          api.me(jwt),
          api.listServices(jwt),
          api.listIncidents(jwt),
          api.members(jwt),
          api.analytics(jwt),
          api.listPolicies(jwt),
          api.listDependencies(jwt),
          api.listOutbox(jwt),
          api.listOnline(jwt),
        ]);
      setUser(me);
      setServices(svcs);
      setIncidents(incs);
      setMembers(team);
      setAnalytics(stats);
      setPolicies(pols);
      setDependencies(deps);
      setOutboxEvents(outbox);
      setOnlineResponders(online);
      setSelectedIncidentId((prev) => prev ?? incs[0]?.id ?? null);
    } catch (err) {
      localStorage.removeItem(TOKEN_STORAGE_KEY);
      setToken(null);
      setUser(null);
      setError(err instanceof Error ? err.message : 'Session expired');
    }
  }, []);

  const refreshOpsPanels = useCallback(async (jwt: string) => {
    try {
      const [stats, outbox, online] = await Promise.all([
        api.analytics(jwt),
        api.listOutbox(jwt),
        api.listOnline(jwt),
      ]);
      setAnalytics(stats);
      setOutboxEvents(outbox);
      setOnlineResponders(online);
    } catch {
      // ignore transient background refresh error
    }
  }, []);

  useEffect(() => {
    if (token) {
      void loadWorkspace(token);
    }
  }, [token, loadWorkspace]);

  // Responder presence heartbeat every 20s
  useEffect(() => {
    if (!token) return;
    void api.heartbeat(token).then(() => api.listOnline(token).then(setOnlineResponders));
    const timer = window.setInterval(() => {
      void api.heartbeat(token).then(() => api.listOnline(token).then(setOnlineResponders));
    }, 20000);
    return () => window.clearInterval(timer);
  }, [token]);

  // Load events when selected incident changes
  useEffect(() => {
    if (!token || !selectedIncidentId) {
      setIncidentEvents([]);
      return;
    }
    api
      .listIncidentEvents(token, selectedIncidentId)
      .then(setIncidentEvents)
      .catch((err) => setError(err instanceof Error ? err.message : 'Failed to load events'));
  }, [token, selectedIncidentId]);

  // Live STOMP WebSocket connection
  useEffect(() => {
    if (!token || !user?.tenantId) return;

    const client = createLiveOpsStompClient(token, user.tenantId, {
      onConnectionChange: setWsConnected,
      onIncidentMessage: (msg) => {
        setIncidents((prev) => {
          const exists = prev.some((i) => i.id === msg.incident.id);
          const updated = exists
            ? prev.map((i) => (i.id === msg.incident.id ? msg.incident : i))
            : [msg.incident, ...prev];
          return [...updated].sort(
            (a, b) => new Date(b.updatedAt).getTime() - new Date(a.updatedAt).getTime()
          );
        });

        setSelectedIncidentId((curr) => curr ?? msg.incident.id);

        if (msg.latestEvent && msg.incident.id === selectedIncidentId) {
          setIncidentEvents((prev) => {
            if (prev.some((e) => e.id === msg.latestEvent!.id)) return prev;
            return [...prev, msg.latestEvent!];
          });
        }
        void refreshOpsPanels(token);
      },
      onServiceUpdate: (updatedSvc) => {
        setServices((prev) => {
          const exists = prev.some((s) => s.id === updatedSvc.id);
          return exists
            ? prev.map((s) => (s.id === updatedSvc.id ? updatedSvc : s))
            : [updatedSvc, ...prev];
        });
      },
    });

    return () => {
      void client.deactivate();
      setWsConnected(false);
    };
  }, [token, user?.tenantId, selectedIncidentId, refreshOpsPanels]);

  const handleAuthSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setAuthLoading(true);
    try {
      const resp: AuthResponse =
        authMode === 'register'
          ? await api.register({
              organizationName: orgName,
              fullName,
              email,
              password,
            })
          : await api.login({ email, password });

      localStorage.setItem(TOKEN_STORAGE_KEY, resp.token);
      setToken(resp.token);
      setUser(resp.user);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Authentication failed');
    } finally {
      setAuthLoading(false);
    }
  };

  const handleLogout = () => {
    localStorage.removeItem(TOKEN_STORAGE_KEY);
    setToken(null);
    setUser(null);
    setIncidents([]);
    setServices([]);
    setMembers([]);
    setSelectedIncidentId(null);
  };

  const handleCreateService = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!token) return;
    setError(null);
    try {
      const created = await api.createService(token, {
        name: svcName,
        healthUrl: svcUrl,
        checkIntervalSeconds: svcInterval,
        failureThreshold: svcThreshold,
      });
      setServices((prev) => [created, ...prev.filter((s) => s.id !== created.id)]);
      setSvcName('');
      setShowServiceForm(false);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create service');
    }
  };

  const handleCreateIncident = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!token) return;
    setError(null);
    try {
      const created = await api.createIncident(token, {
        serviceId: incServiceId || null,
        title: incTitle,
        description: incDesc || undefined,
        severity: incSeverity,
      });
      setSelectedIncidentId(created.id);
      setIncTitle('');
      setIncDesc('');
      setShowIncidentForm(false);
      void refreshOpsPanels(token);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create incident');
    }
  };

  const handleSimulateWebhook = async (service: ServiceView) => {
    setError(null);
    try {
      const inc = await api.sendWebhookAlert(service.serviceKey, {
        title: `${service.name} high error rate (5xx spike)`,
        description: 'Simulated alert from LiveOps Ops Console webhook test',
        severity: 'CRITICAL',
        fingerprint: `sim-${service.serviceKey}-5xx`,
      });
      setSelectedIncidentId(inc.id);
      setActiveTab('incidents');
      if (token) void refreshOpsPanels(token);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Webhook simulation failed');
    }
  };

  const handleSendChat = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!token || !selectedIncidentId || !chatText.trim()) return;
    setError(null);
    try {
      const msg = await api.sendIncidentChat(token, selectedIncidentId, chatText.trim());
      setChatText('');
      setIncidentEvents((prev) =>
        prev.some((ev) => ev.id === msg.id) ? prev : [...prev, msg]
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to send message');
    }
  };

  const handleCreatePolicy = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!token) return;
    setError(null);
    try {
      const created = await api.createPolicy(token, {
        name: policyName,
        ackTimeoutMinutes: ackTimeout,
        resolveSlaMinutes: resolveSla,
        escalateToUserId: escalateToUserId || null,
        webhookUrl: policyWebhookUrl || null,
      });
      setPolicies((prev) => [created, ...prev]);
      setPolicyWebhookUrl('');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create policy');
    }
  };

  const handleAddDependency = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!token || !depSourceId || !depTargetId) return;
    setError(null);
    try {
      const created = await api.addDependency(token, {
        sourceServiceId: depSourceId,
        dependsOnServiceId: depTargetId,
      });
      setDependencies((prev) => [...prev, created]);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to add dependency');
    }
  };

  const handleCreateMember = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!token) return;
    setError(null);
    try {
      const created = await api.createMember(token, {
        fullName: memberName,
        email: memberEmail,
        password: memberPassword,
        role: memberRole,
      });
      setMembers((prev) => [...prev, created]);
      setMemberName('');
      setMemberEmail('');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to add member');
    }
  };

  const filteredIncidents = useMemo(
    () =>
      statusFilter === 'ALL'
        ? incidents
        : incidents.filter((i) => i.status === statusFilter),
    [incidents, statusFilter]
  );

  const selectedIncident = useMemo(
    () => incidents.find((i) => i.id === selectedIncidentId) ?? null,
    [incidents, selectedIncidentId]
  );

  const kpis = useMemo(() => {
    const open = incidents.filter((i) => i.status === 'OPEN').length;
    const acked = incidents.filter((i) => i.status === 'ACKNOWLEDGED').length;
    const criticalActive = incidents.filter(
      (i) => i.status !== 'RESOLVED' && i.severity === 'CRITICAL'
    ).length;
    const healthyServices = services.filter((s) => s.currentStatus === 'HEALTHY').length;
    const correlatedAlerts = incidents.reduce((sum, i) => sum + i.alertCount, 0);
    return { open, acked, criticalActive, healthyServices, correlatedAlerts };
  }, [incidents, services]);

  if (!token || !user) {
    return (
      <div className="auth-shell">
        <div className="auth-card">
          <div className="brand-row">
            <span className="brand-dot" />
            <span>LiveOps</span>
            <span className="muted" style={{ fontWeight: 500 }}>
              Real-Time Incident Platform
            </span>
          </div>

          <div className="tabs">
            <button
              type="button"
              className={`tab-btn ${authMode === 'register' ? 'active' : ''}`}
              onClick={() => setAuthMode('register')}
            >
              Create Workspace
            </button>
            <button
              type="button"
              className={`tab-btn ${authMode === 'login' ? 'active' : ''}`}
              onClick={() => setAuthMode('login')}
            >
              Sign In
            </button>
          </div>

          {error && <div className="error-banner" style={{ marginBottom: 14 }}>{error}</div>}

          <form onSubmit={handleAuthSubmit}>
            {authMode === 'register' && (
              <>
                <div className="field">
                  <label>Organization Name</label>
                  <input
                    className="input"
                    required
                    value={orgName}
                    onChange={(e) => setOrgName(e.target.value)}
                  />
                </div>
                <div className="field">
                  <label>Your Full Name</label>
                  <input
                    className="input"
                    required
                    value={fullName}
                    onChange={(e) => setFullName(e.target.value)}
                  />
                </div>
              </>
            )}

            <div className="field">
              <label>Work Email</label>
              <input
                className="input"
                type="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
              />
            </div>

            <div className="field">
              <label>Password (min 8 chars)</label>
              <input
                className="input"
                type="password"
                minLength={8}
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
              />
            </div>

            <button className="btn" style={{ width: '100%' }} disabled={authLoading}>
              {authLoading
                ? 'Connecting...'
                : authMode === 'register'
                ? 'Launch Tenant Workspace'
                : 'Sign In to LiveOps'}
            </button>
          </form>
        </div>
      </div>
    );
  }

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand-row">
          <span className="brand-dot" />
          <span>LiveOps</span>
          <span className="pill">{user.tenantName}</span>
        </div>

        <div className="topbar-meta">
          <button
            type="button"
            className={`btn btn-sm ${activeTab === 'incidents' ? '' : 'btn-secondary'}`}
            onClick={() => setActiveTab('incidents')}
          >
            <AlertTriangle size={14} /> Incidents ({kpis.open + kpis.acked})
          </button>
          <button
            type="button"
            className={`btn btn-sm ${activeTab === 'services' ? '' : 'btn-secondary'}`}
            onClick={() => setActiveTab('services')}
          >
            <Server size={14} /> Services ({services.length})
          </button>
          <button
            type="button"
            className={`btn btn-sm ${activeTab === 'topology' ? '' : 'btn-secondary'}`}
            onClick={() => setActiveTab('topology')}
          >
            <GitBranch size={14} /> SLA & Topology
          </button>
          <button
            type="button"
            className={`btn btn-sm ${activeTab === 'analytics' ? '' : 'btn-secondary'}`}
            onClick={() => {
              setActiveTab('analytics');
              if (token) void refreshOpsPanels(token);
            }}
          >
            <BarChart3 size={14} /> Analytics & Outbox
          </button>
          <button
            type="button"
            className={`btn btn-sm ${activeTab === 'team' ? '' : 'btn-secondary'}`}
            onClick={() => setActiveTab('team')}
          >
            <Users size={14} /> Team ({onlineResponders.length} online)
          </button>

          <span className={`pill ${wsConnected ? 'pill-live' : 'pill-offline'}`}>
            {wsConnected ? <Wifi size={13} /> : <WifiOff size={13} />}
            {wsConnected ? 'STOMP LIVE' : 'RECONNECTING'}
          </span>

          <span className="pill">
            <Shield size={13} /> {user.fullName} · {user.role}
          </span>

          <button
            type="button"
            className="btn btn-secondary btn-sm"
            onClick={handleLogout}
          >
            <LogOut size={14} /> Sign out
          </button>
        </div>
      </header>

      <main className="main-content">
        {error && <div className="error-banner">{error}</div>}

        <section className="kpi-grid">
          <div className="kpi-card">
            <div className="kpi-label">Open Incidents</div>
            <div className="kpi-value" style={{ color: '#fca5a5' }}>{kpis.open}</div>
          </div>
          <div className="kpi-card">
            <div className="kpi-label">Acknowledged</div>
            <div className="kpi-value" style={{ color: '#fde047' }}>{kpis.acked}</div>
          </div>
          <div className="kpi-card">
            <div className="kpi-label">Critical Active</div>
            <div className="kpi-value" style={{ color: '#f87171' }}>{kpis.criticalActive}</div>
          </div>
          <div className="kpi-card">
            <div className="kpi-label">Healthy Services</div>
            <div className="kpi-value" style={{ color: '#86efac' }}>
              {kpis.healthyServices} / {services.length}
            </div>
          </div>
          <div className="kpi-card">
            <div className="kpi-label">SLA Compliance</div>
            <div className="kpi-value" style={{ color: '#7dd3fc' }}>
              {analytics ? `${analytics.slaCompliancePercent}%` : '100%'}
            </div>
          </div>
        </section>

        {activeTab === 'incidents' && (
          <section className="workspace-grid">
            <div className="card">
              <div className="card-header">
                <h2 className="card-title">
                  <BellRing size={17} /> Incident Queue
                </h2>
                <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                  <select
                    className="select"
                    style={{ width: 'auto', padding: '5px 10px' }}
                    value={statusFilter}
                    onChange={(e) =>
                      setStatusFilter(e.target.value as IncidentStatus | 'ALL')
                    }
                  >
                    <option value="ALL">All Statuses</option>
                    <option value="OPEN">Open</option>
                    <option value="ACKNOWLEDGED">Acknowledged</option>
                    <option value="RESOLVED">Resolved</option>
                  </select>
                  {canMutate && (
                    <button
                      type="button"
                      className="btn btn-sm"
                      onClick={() => setShowIncidentForm((v) => !v)}
                    >
                      <Plus size={14} /> Declare Incident
                    </button>
                  )}
                </div>
              </div>

              {showIncidentForm && (
                <form className="inline-form" onSubmit={handleCreateIncident}>
                  <input
                    className="input"
                    placeholder="Incident title"
                    required
                    value={incTitle}
                    onChange={(e) => setIncTitle(e.target.value)}
                  />
                  <select
                    className="select"
                    value={incSeverity}
                    onChange={(e) =>
                      setIncSeverity(e.target.value as IncidentSeverity)
                    }
                  >
                    <option value="CRITICAL">CRITICAL</option>
                    <option value="HIGH">HIGH</option>
                    <option value="MEDIUM">MEDIUM</option>
                    <option value="LOW">LOW</option>
                  </select>
                  <select
                    className="select"
                    value={incServiceId}
                    onChange={(e) => setIncServiceId(e.target.value)}
                  >
                    <option value="">No linked service</option>
                    {services.map((s) => (
                      <option key={s.id} value={s.id}>
                        {s.name}
                      </option>
                    ))}
                  </select>
                  <input
                    className="input"
                    placeholder="Short description"
                    value={incDesc}
                    onChange={(e) => setIncDesc(e.target.value)}
                  />
                  <button className="btn btn-sm" type="submit">
                    Create
                  </button>
                </form>
              )}

              <div className="list">
                {filteredIncidents.length === 0 ? (
                  <div className="muted">
                    No incidents yet. Register a service and probe it or trigger a webhook alert.
                  </div>
                ) : (
                  filteredIncidents.map((inc) => (
                    <div
                      key={inc.id}
                      className={`item-card ${
                        selectedIncidentId === inc.id ? 'selected' : ''
                      }`}
                      onClick={() => setSelectedIncidentId(inc.id)}
                    >
                      <div className="row-between" style={{ marginBottom: 6 }}>
                        <div style={{ display: 'flex', gap: 6, alignItems: 'center', flexWrap: 'wrap' }}>
                          <span className={`badge sev-${inc.severity}`}>{inc.severity}</span>
                          <span className={`badge stat-${inc.status}`}>{inc.status}</span>
                          {inc.escalated && (
                            <span className="badge sev-HIGH">ESCALATED</span>
                          )}
                          {inc.slaBreached && (
                            <span className="badge sev-CRITICAL">SLA BREACHED</span>
                          )}
                          {inc.alertCount > 1 && (
                            <span className="pill">{inc.alertCount} correlated alerts</span>
                          )}
                        </div>
                        <span className="muted">{formatTime(inc.updatedAt)}</span>
                      </div>
                      <div style={{ fontWeight: 600, marginBottom: 4 }}>{inc.title}</div>
                      <div className="muted">
                        {inc.serviceName ? `Service: ${inc.serviceName} · ` : ''}
                        Source: {inc.source}
                        {inc.assignedToName ? ` · Assigned: ${inc.assignedToName}` : ''}
                      </div>
                    </div>
                  ))
                )}
              </div>
            </div>

            <div className="card">
              {!selectedIncident ? (
                <div className="muted">Select an incident to view timeline & war-room chat.</div>
              ) : (
                <>
                  <div className="card-header">
                    <div>
                      <div style={{ display: 'flex', gap: 8, marginBottom: 6, flexWrap: 'wrap' }}>
                        <span className={`badge sev-${selectedIncident.severity}`}>
                          {selectedIncident.severity}
                        </span>
                        <span className={`badge stat-${selectedIncident.status}`}>
                          {selectedIncident.status}
                        </span>
                        <span className="pill">Alerts: {selectedIncident.alertCount}</span>
                        <span className="pill">
                          ACK due: {formatTime(selectedIncident.ackDueAt)}
                        </span>
                        <span className="pill">
                          SLA due: {formatTime(selectedIncident.resolveDueAt)}
                        </span>
                      </div>
                      <h2 className="card-title">{selectedIncident.title}</h2>
                    </div>

                    {canMutate && (
                      <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                        {selectedIncident.status === 'OPEN' && (
                          <button
                            type="button"
                            className="btn btn-sm"
                            onClick={() =>
                              token && api.acknowledgeIncident(token, selectedIncident.id)
                            }
                          >
                            Acknowledge
                          </button>
                        )}
                        {selectedIncident.status !== 'RESOLVED' && (
                          <button
                            type="button"
                            className="btn btn-success btn-sm"
                            onClick={() =>
                              token && api.resolveIncident(token, selectedIncident.id)
                            }
                          >
                            <CheckCircle2 size={14} /> Resolve
                          </button>
                        )}
                      </div>
                    )}
                  </div>

                  {selectedIncident.description && (
                    <p className="muted" style={{ marginTop: 0 }}>
                      {selectedIncident.description}
                    </p>
                  )}

                  {canMutate && (
                    <div className="row-between" style={{ marginBottom: 14 }}>
                      <span className="muted">Assignee</span>
                      <select
                        className="select"
                        style={{ maxWidth: 260 }}
                        value={selectedIncident.assignedToId ?? ''}
                        onChange={(e) => {
                          if (token && e.target.value) {
                            void api.assignIncident(
                              token,
                              selectedIncident.id,
                              e.target.value
                            );
                          }
                        }}
                      >
                        <option value="">Unassigned</option>
                        {members.map((m) => (
                          <option key={m.id} value={m.id}>
                            {m.fullName} ({m.role})
                          </option>
                        ))}
                      </select>
                    </div>
                  )}

                  <h3 style={{ fontSize: '0.9rem', marginBottom: 10 }}>
                    <MessageSquare size={15} style={{ verticalAlign: 'text-bottom' }} />{' '}
                    Live Timeline & Responder Chat
                  </h3>

                  <div className="timeline">
                    {incidentEvents.map((ev) => (
                      <div
                        key={ev.id}
                        className={`event-row ${
                          ev.eventType === 'CHAT_MESSAGE' ? 'chat' : ''
                        }`}
                      >
                        <div className="row-between" style={{ marginBottom: 4 }}>
                          <span style={{ fontWeight: 600, fontSize: '0.84rem' }}>
                            {ev.actorName}{' '}
                            <span className="muted">· {ev.eventType}</span>
                          </span>
                          <span className="muted">{formatTime(ev.createdAt)}</span>
                        </div>
                        <div style={{ fontSize: '0.9rem' }}>{ev.message}</div>
                      </div>
                    ))}
                  </div>

                  {canMutate && (
                    <form
                      onSubmit={handleSendChat}
                      style={{ display: 'flex', gap: 8, marginTop: 12 }}
                    >
                      <input
                        className="input"
                        placeholder="Send live update to war room..."
                        value={chatText}
                        onChange={(e) => setChatText(e.target.value)}
                      />
                      <button className="btn" type="submit">
                        <Send size={14} /> Send
                      </button>
                    </form>
                  )}
                </>
              )}
            </div>
          </section>
        )}

        {activeTab === 'services' && (
          <section className="card">
            <div className="card-header">
              <h2 className="card-title">
                <Activity size={17} /> Monitored Services & Health Checks
              </h2>
              {canMutate && (
                <button
                  type="button"
                  className="btn btn-sm"
                  onClick={() => setShowServiceForm((v) => !v)}
                >
                  <Plus size={14} /> Register Service
                </button>
              )}
            </div>

            {showServiceForm && (
              <form className="inline-form" onSubmit={handleCreateService}>
                <input
                  className="input"
                  placeholder="Service name (e.g. Auth API)"
                  required
                  value={svcName}
                  onChange={(e) => setSvcName(e.target.value)}
                />
                <input
                  className="input"
                  placeholder="Health endpoint URL"
                  required
                  value={svcUrl}
                  onChange={(e) => setSvcUrl(e.target.value)}
                />
                <input
                  className="input"
                  type="number"
                  min={5}
                  max={3600}
                  value={svcInterval}
                  onChange={(e) => setSvcInterval(Number(e.target.value))}
                  title="Check interval (seconds)"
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
                <button className="btn btn-sm" type="submit">
                  Save Service
                </button>
              </form>
            )}

            <div className="list">
              {services.length === 0 ? (
                <div className="muted">
                  No services registered yet. Add one (try{' '}
                  <span className="mono">http://localhost:8080/actuator/health</span> or a failing URL to test auto-incident creation!).
                </div>
              ) : (
                services.map((svc) => (
                  <div key={svc.id} className="item-card" style={{ cursor: 'default' }}>
                    <div className="row-between" style={{ marginBottom: 6 }}>
                      <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                        <strong>{svc.name}</strong>
                        <span className={`badge health-${svc.currentStatus}`}>
                          {svc.currentStatus}
                        </span>
                        {!svc.enabled && <span className="pill">PAUSED</span>}
                      </div>
                      <div style={{ display: 'flex', gap: 6, flexWrap: 'wrap' }}>
                        {canMutate && (
                          <>
                            <button
                              type="button"
                              className="btn btn-secondary btn-sm"
                              onClick={() => token && api.probeService(token, svc.id)}
                            >
                              <RefreshCw size={13} /> Probe Now
                            </button>
                            <button
                              type="button"
                              className="btn btn-danger btn-sm"
                              onClick={() => handleSimulateWebhook(svc)}
                            >
                              Simulate Webhook Alert
                            </button>
                            <button
                              type="button"
                              className="btn btn-secondary btn-sm"
                              onClick={() =>
                                token && api.toggleService(token, svc.id, !svc.enabled)
                              }
                            >
                              {svc.enabled ? 'Pause' : 'Resume'}
                            </button>
                          </>
                        )}
                        <button
                          type="button"
                          className="btn btn-secondary btn-sm"
                          onClick={async () => {
                            if (!token) return;
                            const logs = await api.listServiceChecks(token, svc.id);
                            setSelectedServiceLogs({ serviceName: svc.name, logs });
                          }}
                        >
                          Logs
                        </button>
                      </div>
                    </div>

                    <div className="muted mono" style={{ marginBottom: 4 }}>
                      GET {svc.healthUrl} · Interval {svc.checkIntervalSeconds}s · Threshold{' '}
                      {svc.consecutiveFailures}/{svc.failureThreshold}
                    </div>
                    <div className="muted mono">
                      Webhook: POST /api/webhooks/alerts/{svc.serviceKey} · Last checked:{' '}
                      {formatTime(svc.lastCheckedAt)}
                      {svc.lastError ? ` · Error: ${svc.lastError}` : ''}
                    </div>
                  </div>
                ))
              )}
            </div>

            {selectedServiceLogs && (
              <div style={{ marginTop: 18 }}>
                <div className="row-between" style={{ marginBottom: 8 }}>
                  <strong>Recent Health Checks: {selectedServiceLogs.serviceName}</strong>
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    onClick={() => setSelectedServiceLogs(null)}
                  >
                    Close
                  </button>
                </div>
                <div className="list">
                  {selectedServiceLogs.logs.map((l) => (
                    <div key={l.id} className="event-row row-between">
                      <span>
                        <span
                          className={`badge ${
                            l.healthy ? 'health-HEALTHY' : 'health-DOWN'
                          }`}
                        >
                          {l.healthy ? 'OK' : 'FAIL'}
                        </span>{' '}
                        <span className="mono">{l.message}</span>
                      </span>
                      <span className="muted mono">
                        {l.latencyMs} ms · {formatTime(l.checkedAt)}
                      </span>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </section>
        )}

        {activeTab === 'topology' && (
          <section className="workspace-grid">
            <div className="card">
              <div className="card-header">
                <h2 className="card-title">
                  <Shield size={17} /> Escalation & SLA Policies
                </h2>
              </div>

              {user.role === 'ADMIN' && (
                <form className="inline-form" onSubmit={handleCreatePolicy}>
                  <input
                    className="input"
                    placeholder="Policy name"
                    required
                    value={policyName}
                    onChange={(e) => setPolicyName(e.target.value)}
                  />
                  <input
                    className="input"
                    type="number"
                    min={1}
                    max={1440}
                    value={ackTimeout}
                    onChange={(e) => setAckTimeout(Number(e.target.value))}
                    title="ACK timeout (minutes)"
                  />
                  <input
                    className="input"
                    type="number"
                    min={1}
                    max={10080}
                    value={resolveSla}
                    onChange={(e) => setResolveSla(Number(e.target.value))}
                    title="Resolve SLA (minutes)"
                  />
                  <select
                    className="select"
                    value={escalateToUserId}
                    onChange={(e) => setEscalateToUserId(e.target.value)}
                  >
                    <option value="">Escalate to (optional)</option>
                    {members.map((m) => (
                      <option key={m.id} value={m.id}>
                        {m.fullName}
                      </option>
                    ))}
                  </select>
                  <input
                    className="input"
                    placeholder="Webhook URL (optional)"
                    value={policyWebhookUrl}
                    onChange={(e) => setPolicyWebhookUrl(e.target.value)}
                  />
                  <button className="btn btn-sm" type="submit">
                    <Plus size={14} /> Add Policy
                  </button>
                </form>
              )}

              <div className="list">
                {policies.length === 0 ? (
                  <div className="muted">
                    No custom policies yet. Default severity SLAs are active automatically.
                  </div>
                ) : (
                  policies.map((p) => (
                    <div key={p.id} className="event-row row-between">
                      <div>
                        <strong>{p.name}</strong>{' '}
                        <span className={`badge ${p.enabled ? 'health-HEALTHY' : 'health-UNKNOWN'}`}>
                          {p.enabled ? 'ENABLED' : 'PAUSED'}
                        </span>
                        <div className="muted">
                          ACK timeout: {p.ackTimeoutMinutes}m · Resolve SLA: {p.resolveSlaMinutes}m
                          {p.escalateToName ? ` · Target: ${p.escalateToName}` : ''}
                        </div>
                      </div>
                      {user.role === 'ADMIN' && (
                        <button
                          type="button"
                          className="btn btn-secondary btn-sm"
                          onClick={async () => {
                            if (!token) return;
                            const updated = await api.togglePolicy(token, p.id, !p.enabled);
                            setPolicies((prev) =>
                              prev.map((item) => (item.id === updated.id ? updated : item))
                            );
                          }}
                        >
                          {p.enabled ? 'Disable' : 'Enable'}
                        </button>
                      )}
                    </div>
                  ))
                )}
              </div>
            </div>

            <div className="card">
              <div className="card-header">
                <h2 className="card-title">
                  <GitBranch size={17} /> Service Dependency Map & Blast Radius
                </h2>
              </div>

              {canMutate && services.length >= 2 && (
                <form className="inline-form" onSubmit={handleAddDependency}>
                  <select
                    className="select"
                    required
                    value={depSourceId}
                    onChange={(e) => setDepSourceId(e.target.value)}
                  >
                    <option value="">Service...</option>
                    {services.map((s) => (
                      <option key={s.id} value={s.id}>
                        {s.name}
                      </option>
                    ))}
                  </select>
                  <select
                    className="select"
                    required
                    value={depTargetId}
                    onChange={(e) => setDepTargetId(e.target.value)}
                  >
                    <option value="">Depends on...</option>
                    {services.map((s) => (
                      <option key={s.id} value={s.id}>
                        {s.name}
                      </option>
                    ))}
                  </select>
                  <button className="btn btn-sm" type="submit">
                    <Plus size={14} /> Link Dependency
                  </button>
                </form>
              )}

              <div className="list" style={{ marginBottom: 14 }}>
                {dependencies.length === 0 ? (
                  <div className="muted">No service dependencies mapped yet.</div>
                ) : (
                  dependencies.map((d) => (
                    <div key={d.id} className="event-row row-between">
                      <span>
                        <strong>{d.sourceServiceName}</strong>{' '}
                        <span className="muted">depends on</span>{' '}
                        <strong>{d.dependsOnServiceName}</strong>
                      </span>
                      {canMutate && (
                        <button
                          type="button"
                          className="btn btn-secondary btn-sm"
                          onClick={async () => {
                            if (!token) return;
                            await api.deleteDependency(token, d.id);
                            setDependencies((prev) => prev.filter((item) => item.id !== d.id));
                          }}
                        >
                          <Trash2 size={13} />
                        </button>
                      )}
                    </div>
                  ))
                )}
              </div>

              {services.length > 0 && (
                <div>
                  <div className="row-between" style={{ marginBottom: 8 }}>
                    <span className="muted">Inspect failure blast radius for:</span>
                    <select
                      className="select"
                      style={{ maxWidth: 240 }}
                      defaultValue=""
                      onChange={async (e) => {
                        if (!token || !e.target.value) return;
                        const res = await api.blastRadius(token, e.target.value);
                        setBlastRadius(res);
                      }}
                    >
                      <option value="">Select root service...</option>
                      {services.map((s) => (
                        <option key={s.id} value={s.id}>
                          {s.name}
                        </option>
                      ))}
                    </select>
                  </div>
                  {blastRadius && (
                    <div className="event-row">
                      <strong>If {blastRadius.rootServiceName} fails:</strong>{' '}
                      {blastRadius.impactedServices.length === 0 ? (
                        <span className="muted">No downstream dependents affected.</span>
                      ) : (
                        <span>
                          {blastRadius.impactedServices.map((s) => s.serviceName).join(', ')} impacted
                        </span>
                      )}
                    </div>
                  )}
                </div>
              )}
            </div>
          </section>
        )}

        {activeTab === 'analytics' && (
          <section className="list">
            {analytics && (
              <div className="kpi-grid">
                <div className="kpi-card">
                  <div className="kpi-label">MTTA (Mean Time to Ack)</div>
                  <div className="kpi-value">
                    {formatDurationSeconds(analytics.meanTimeToAckSeconds)}
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">MTTR (Mean Time to Resolve)</div>
                  <div className="kpi-value">
                    {formatDurationSeconds(analytics.meanTimeToResolveSeconds)}
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Health Check Uptime</div>
                  <div className="kpi-value" style={{ color: '#86efac' }}>
                    {analytics.healthCheckUptimePercent}%
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Duplicate Alerts Collapsed</div>
                  <div className="kpi-value" style={{ color: '#7dd3fc' }}>
                    {analytics.deduplicatedAlertsSaved}
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Outbox Published / Pending</div>
                  <div className="kpi-value">
                    {analytics.outboxPublishedCount} / {analytics.outboxPendingCount}
                  </div>
                </div>
              </div>
            )}

            <div className="card">
              <div className="card-header">
                <h2 className="card-title">
                  <BarChart3 size={17} /> Transactional Outbox Delivery Log (Kafka / Event Bus)
                </h2>
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  onClick={() => token && refreshOpsPanels(token)}
                >
                  <RefreshCw size={13} /> Refresh
                </button>
              </div>
              <div className="list">
                {outboxEvents.length === 0 ? (
                  <div className="muted">No outbox events recorded yet.</div>
                ) : (
                  outboxEvents.map((ev) => (
                    <div key={ev.id} className="event-row row-between">
                      <div>
                        <span
                          className={`badge ${
                            ev.status === 'PUBLISHED'
                              ? 'health-HEALTHY'
                              : ev.status === 'PENDING'
                              ? 'health-DEGRADED'
                              : 'health-DOWN'
                          }`}
                        >
                          {ev.status}
                        </span>{' '}
                        <strong>{ev.eventType}</strong>{' '}
                        <span className="muted mono">topic={ev.topic}</span>
                      </div>
                      <span className="muted mono">
                        retries={ev.retryCount} · {formatTime(ev.publishedAt ?? ev.createdAt)}
                      </span>
                    </div>
                  ))
                )}
              </div>
            </div>
          </section>
        )}

        {activeTab === 'team' && (
          <section className="card">
            <div className="card-header">
              <h2 className="card-title">
                <Users size={17} /> Organization Team, RBAC & Live Presence
              </h2>
            </div>

            {user.role === 'ADMIN' && (
              <form className="inline-form" onSubmit={handleCreateMember}>
                <input
                  className="input"
                  placeholder="Full name"
                  required
                  value={memberName}
                  onChange={(e) => setMemberName(e.target.value)}
                />
                <input
                  className="input"
                  type="email"
                  placeholder="Email"
                  required
                  value={memberEmail}
                  onChange={(e) => setMemberEmail(e.target.value)}
                />
                <input
                  className="input"
                  type="password"
                  minLength={8}
                  placeholder="Temp password"
                  required
                  value={memberPassword}
                  onChange={(e) => setMemberPassword(e.target.value)}
                />
                <select
                  className="select"
                  value={memberRole}
                  onChange={(e) => setMemberRole(e.target.value as Role)}
                >
                  <option value="RESPONDER">RESPONDER</option>
                  <option value="VIEWER">VIEWER</option>
                  <option value="ADMIN">ADMIN</option>
                </select>
                <button className="btn btn-sm" type="submit">
                  <Plus size={14} /> Add Member
                </button>
              </form>
            )}

            <div className="list">
              {members.map((m) => {
                const isOnline = onlineResponders.some((o) => o.userId === m.id);
                return (
                  <div key={m.id} className="event-row row-between">
                    <div>
                      <strong>{m.fullName}</strong>{' '}
                      <span className="muted">{m.email}</span>
                    </div>
                    <div style={{ display: 'flex', gap: 8, alignItems: 'center' }}>
                      <span
                        className={`pill ${isOnline ? 'pill-live' : ''}`}
                      >
                        {isOnline ? 'ONLINE' : 'OFFLINE'}
                      </span>
                      <span className="pill">{m.role}</span>
                    </div>
                  </div>
                );
              })}
            </div>
          </section>
        )}
      </main>
    </div>
  );
}
