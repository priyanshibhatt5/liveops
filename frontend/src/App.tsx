import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Activity,
  BarChart3,
  Bell,
  BellRing,
  BookOpen,
  CheckCircle2,
  GitBranch,
  GitCommit,
  LogOut,
  MessageSquare,
  Play,
  Plus,
  RefreshCw,
  Search,
  Send,
  Shield,
  Trash2,
  Users,
  Wifi,
  WifiOff,
} from 'lucide-react';
import { api } from './api';
import { createLiveOpsStompClient } from './ws';
import { DependencyGraph } from './components/DependencyGraph';
import { IncidentReplay } from './components/IncidentReplay';
import { OverviewBento } from './components/OverviewBento';
import { AuthScreen } from './components/AuthScreen';
import { OnboardingWizard } from './components/OnboardingWizard';
import type {
  AnalyticsView,
  ApplicationView,
  AuthResponse,
  BlastRadiusView,
  EscalationPolicyView,
  GitHubActivityView,
  HealthCheckLogView,
  IncidentEventView,
  IncidentSeverity,
  IncidentStatus,
  IncidentView,
  NotificationChannelView,
  NotificationLogView,
  OnlineResponderView,
  OutboxEventView,
  Role,
  RunbookView,
  ServiceDependencyView,
  ServiceView,
  TeamView,
  UserView,
} from './types';

const TOKEN_STORAGE_KEY = 'liveops_token';
const REFRESH_STORAGE_KEY = 'liveops_refresh_token';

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
  const [refreshToken, setRefreshToken] = useState<string | null>(() =>
    localStorage.getItem(REFRESH_STORAGE_KEY)
  );
  const [user, setUser] = useState<UserView | null>(null);
  const [showOnboarding, setShowOnboarding] = useState(false);
  const [wsConnected, setWsConnected] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // Workspace data
  const [activeTab, setActiveTab] = useState<
    'overview' | 'incidents' | 'services' | 'topology' | 'runbooks' | 'analytics' | 'team'
  >('overview');
  const [searchOpen, setSearchOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [services, setServices] = useState<ServiceView[]>([]);
  const [incidents, setIncidents] = useState<IncidentView[]>([]);
  const [members, setMembers] = useState<UserView[]>([]);
  const [onlineResponders, setOnlineResponders] = useState<OnlineResponderView[]>([]);
  const [analytics, setAnalytics] = useState<AnalyticsView | null>(null);
  const [policies, setPolicies] = useState<EscalationPolicyView[]>([]);
  const [outboxEvents, setOutboxEvents] = useState<OutboxEventView[]>([]);
  const [dependencies, setDependencies] = useState<ServiceDependencyView[]>([]);
  const [blastRadius, setBlastRadius] = useState<BlastRadiusView | null>(null);
  const [githubActivities, setGithubActivities] = useState<GitHubActivityView[]>([]);
  const [runbooks, setRunbooks] = useState<RunbookView[]>([]);
  const [channels, setChannels] = useState<NotificationChannelView[]>([]);
  const [notificationLogs, setNotificationLogs] = useState<NotificationLogView[]>([]);

  const [statusFilter, setStatusFilter] = useState<IncidentStatus | 'ALL'>('ALL');
  const [selectedIncidentId, setSelectedIncidentId] = useState<string | null>(null);
  const [incidentEvents, setIncidentEvents] = useState<IncidentEventView[]>([]);
  const [replayVisibleCount, setReplayVisibleCount] = useState<number | null>(null);
  const [chatText, setChatText] = useState('');

  // Service creation & logs
  const [showServiceForm, setShowServiceForm] = useState(false);
  const [svcName, setSvcName] = useState('');
  const [svcUrl, setSvcUrl] = useState('http://localhost:8080/actuator/health');
  const [svcInterval, setSvcInterval] = useState(30);
  const [svcThreshold, setSvcThreshold] = useState(2);
  const [svcRepo, setSvcRepo] = useState('');
  const [svcGhSecret, setSvcGhSecret] = useState('');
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

  // Runbook & Channel forms
  const [rbTitle, setRbTitle] = useState('');
  const [rbServiceId, setRbServiceId] = useState('');
  const [rbSteps, setRbSteps] = useState('1. Check error logs\n2. Inspect DB connection pool');
  const [rbActionLabel, setRbActionLabel] = useState('');
  const [rbActionUrl, setRbActionUrl] = useState('');
  const [chName, setChName] = useState('On-Call Slack');
  const [chType, setChType] = useState<'SLACK' | 'WEBHOOK' | 'EMAIL'>('EMAIL');
  const [chTarget, setChTarget] = useState('oncall@acme.io');
  const [chSeverity, setChSeverity] = useState<IncidentSeverity>('HIGH');

  // Team member & org team creation
  const [teams, setTeams] = useState<TeamView[]>([]);
  const [, setApplications] = useState<ApplicationView[]>([]);
  const [newTeamName, setNewTeamName] = useState('');
  const [newTeamDesc, setNewTeamDesc] = useState('');
  const [memberName, setMemberName] = useState('');
  const [memberEmail, setMemberEmail] = useState('');
  const [memberPassword, setMemberPassword] = useState('Password123!');
  const [memberRole, setMemberRole] = useState<Role>('ENGINEER');

  const canAdmin = user?.role === 'ORGANIZATION_OWNER' || user?.role === 'ADMIN';
  const canMutate = canAdmin || user?.role === 'ENGINEER';

  const loadWorkspace = useCallback(async (jwt: string) => {
    try {
      const [
        me,
        svcs,
        incs,
        team,
        stats,
        pols,
        deps,
        outbox,
        online,
        gh,
        rbs,
        chs,
        nLogs,
        orgTeams,
        apps,
      ] = await Promise.all([
        api.me(jwt),
        api.listServices(jwt),
        api.listIncidents(jwt),
        api.members(jwt),
        api.analytics(jwt),
        api.listPolicies(jwt),
        api.listDependencies(jwt),
        api.listOutbox(jwt),
        api.listOnline(jwt),
        api.listGithubActivities(jwt),
        api.listRunbooks(jwt),
        api.listNotificationChannels(jwt),
        api.listNotifications(jwt),
        api.listTeams(jwt),
        api.listApplications(jwt),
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
      setGithubActivities(gh);
      setRunbooks(rbs);
      setChannels(chs);
      setNotificationLogs(nLogs);
      setTeams(orgTeams);
      setApplications(apps);
      setSelectedIncidentId((prev) => prev ?? incs[0]?.id ?? null);
    } catch (err) {
      const storedRefresh = localStorage.getItem(REFRESH_STORAGE_KEY);
      if (storedRefresh) {
        try {
          const refreshed = await api.refresh(storedRefresh);
          localStorage.setItem(TOKEN_STORAGE_KEY, refreshed.token);
          localStorage.setItem(REFRESH_STORAGE_KEY, refreshed.refreshToken);
          setToken(refreshed.token);
          setRefreshToken(refreshed.refreshToken);
          setUser(refreshed.user);
          return;
        } catch {
          // refresh token invalid/expired; fall through to logout
        }
      }
      localStorage.removeItem(TOKEN_STORAGE_KEY);
      localStorage.removeItem(REFRESH_STORAGE_KEY);
      setToken(null);
      setRefreshToken(null);
      setUser(null);
      setError(err instanceof Error ? err.message : 'Session expired');
    }
  }, []);

  const refreshOpsPanels = useCallback(async (jwt: string) => {
    try {
      const [stats, outbox, online, nLogs, gh] = await Promise.all([
        api.analytics(jwt),
        api.listOutbox(jwt),
        api.listOnline(jwt),
        api.listNotifications(jwt),
        api.listGithubActivities(jwt),
      ]);
      setAnalytics(stats);
      setOutboxEvents(outbox);
      setOnlineResponders(online);
      setNotificationLogs(nLogs);
      setGithubActivities(gh);
    } catch {
      // ignore transient refresh error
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

  const handleAuthenticated = (resp: AuthResponse, isNewRegistration: boolean) => {
    localStorage.setItem(TOKEN_STORAGE_KEY, resp.token);
    localStorage.setItem(REFRESH_STORAGE_KEY, resp.refreshToken);
    setToken(resp.token);
    setRefreshToken(resp.refreshToken);
    setUser(resp.user);
    setError(null);
    setShowOnboarding(isNewRegistration);
  };

  const handleLogout = async () => {
    try {
      await api.logout(refreshToken);
    } catch {
      // clear local session regardless
    }
    localStorage.removeItem(TOKEN_STORAGE_KEY);
    localStorage.removeItem(REFRESH_STORAGE_KEY);
    setToken(null);
    setRefreshToken(null);
    setUser(null);
    setShowOnboarding(false);
    setIncidents([]);
    setServices([]);
    setMembers([]);
    setTeams([]);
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
        githubRepo: svcRepo || null,
        githubWebhookSecret: svcGhSecret || null,
      });
      setServices((prev) => [created, ...prev.filter((s) => s.id !== created.id)]);
      setSvcName('');
      setSvcRepo('');
      setSvcGhSecret('');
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

  const handleSimulateGithubPush = async (service: ServiceView) => {
    if (!user) return;
    setError(null);
    try {
      const created = await api.simulateGithubPush(
        service.serviceKey,
        service.githubRepo || `org/${service.name.toLowerCase().replace(/\s+/g, '-')}`,
        user.fullName
      );
      setGithubActivities((prev) => [...created, ...prev]);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'GitHub simulation failed');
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

  const handleCreateRunbook = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!token) return;
    setError(null);
    try {
      const created = await api.createRunbook(token, {
        serviceId: rbServiceId || null,
        title: rbTitle,
        markdownSteps: rbSteps,
        actionLabel: rbActionLabel || null,
        actionWebhookUrl: rbActionUrl || null,
      });
      setRunbooks((prev) => [created, ...prev]);
      setRbTitle('');
      setRbActionLabel('');
      setRbActionUrl('');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create runbook');
    }
  };

  const handleCreateChannel = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!token) return;
    setError(null);
    try {
      const created = await api.createNotificationChannel(token, {
        name: chName,
        channelType: chType,
        target: chTarget,
        minSeverity: chSeverity,
      });
      setChannels((prev) => [created, ...prev]);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create notification channel');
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
      incidents.filter((i) => {
        const statusOk = statusFilter === 'ALL' || i.status === statusFilter;
        const q = searchQuery.trim().toLowerCase();
        const queryOk =
          !q ||
          i.title.toLowerCase().includes(q) ||
          (i.serviceName?.toLowerCase().includes(q) ?? false);
        return statusOk && queryOk;
      }),
    [incidents, statusFilter, searchQuery]
  );

  const selectedIncident = useMemo(
    () => incidents.find((i) => i.id === selectedIncidentId) ?? null,
    [incidents, selectedIncidentId]
  );

  const visibleEvents = useMemo(
    () =>
      replayVisibleCount === null
        ? incidentEvents
        : incidentEvents.slice(0, replayVisibleCount),
    [incidentEvents, replayVisibleCount]
  );

  const selectedIncidentCommits = useMemo(() => {
    if (!selectedIncident?.serviceId) return [];
    return githubActivities.filter((a) => a.serviceId === selectedIncident.serviceId);
  }, [githubActivities, selectedIncident]);

  const selectedIncidentRunbooks = useMemo(() => {
    if (!selectedIncident) return [];
    return runbooks.filter(
      (r) => r.serviceId === null || r.serviceId === selectedIncident.serviceId
    );
  }, [runbooks, selectedIncident]);

  const kpis = useMemo(() => {
    const open = incidents.filter((i) => i.status === 'OPEN').length;
    const acked = incidents.filter((i) => i.status === 'ACKNOWLEDGED').length;
    const criticalActive = incidents.filter(
      (i) => i.status !== 'RESOLVED' && i.severity === 'CRITICAL'
    ).length;
    const healthyServices = services.filter((s) => s.currentStatus === 'HEALTHY').length;
    return { open, acked, criticalActive, healthyServices };
  }, [incidents, services]);

  if (!token || !user) {
    return (
      <AuthScreen
        initialError={error}
        onAuthenticated={handleAuthenticated}
      />
    );
  }

  if (showOnboarding) {
    return (
      <OnboardingWizard
        token={token}
        user={user}
        onTeamCreated={(team) => setTeams((prev) => [...prev, team])}
        onAppCreated={(app) => setApplications((prev) => [app, ...prev])}
        onMemberInvited={(member) => setMembers((prev) => [...prev, member])}
        onFinish={() => {
          setShowOnboarding(false);
          setActiveTab('overview');
        }}
      />
    );
  }

  const userInitials = user.fullName
    .split(/\s+/)
    .slice(0, 2)
    .map((p) => p[0]?.toUpperCase() ?? '')
    .join('');

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand-row" style={{ cursor: 'pointer' }} onClick={() => setActiveTab('overview')}>
          <span className="brand-dot" />
          <span>LiveOps</span>
          <span className="pill">{user.tenantName}</span>
        </div>

        <nav className="nav-pill-group">
          <button
            type="button"
            className={`nav-pill-btn ${activeTab === 'overview' ? 'active' : ''}`}
            onClick={() => setActiveTab('overview')}
          >
            Overview
          </button>
          <button
            type="button"
            className={`nav-pill-btn ${activeTab === 'incidents' ? 'active' : ''}`}
            onClick={() => setActiveTab('incidents')}
          >
            Incidents ({kpis.open + kpis.acked})
          </button>
          <button
            type="button"
            className={`nav-pill-btn ${activeTab === 'services' ? 'active' : ''}`}
            onClick={() => setActiveTab('services')}
          >
            Services ({services.length})
          </button>
          <button
            type="button"
            className={`nav-pill-btn ${activeTab === 'topology' ? 'active' : ''}`}
            onClick={() => setActiveTab('topology')}
          >
            SLA &amp; Topology
          </button>
          <button
            type="button"
            className={`nav-pill-btn ${activeTab === 'runbooks' ? 'active' : ''}`}
            onClick={() => setActiveTab('runbooks')}
          >
            Runbooks
          </button>
          <button
            type="button"
            className={`nav-pill-btn ${activeTab === 'analytics' ? 'active' : ''}`}
            onClick={() => {
              setActiveTab('analytics');
              if (token) void refreshOpsPanels(token);
            }}
          >
            Metrics
          </button>
          <button
            type="button"
            className={`nav-pill-btn ${activeTab === 'team' ? 'active' : ''}`}
            onClick={() => setActiveTab('team')}
          >
            Teams ({onlineResponders.length})
          </button>
        </nav>

        <div className="topbar-right">
          <span className={`pill ${wsConnected ? 'pill-live' : 'pill-offline'}`}>
            {wsConnected ? <Wifi size={12} /> : <WifiOff size={12} />}
            {wsConnected ? 'LIVE' : 'OFFLINE'}
          </span>

          <button
            type="button"
            className="icon-circle-btn"
            title="Search incidents"
            onClick={() => {
              setSearchOpen((v) => !v);
              setActiveTab('incidents');
            }}
          >
            <Search size={15} />
          </button>

          <button
            type="button"
            className="icon-circle-btn"
            title="Notifications & Runbooks"
            onClick={() => setActiveTab('runbooks')}
          >
            <Bell size={15} />
          </button>

          <div className="avatar-circle" title={`${user.fullName} (${user.role})`}>
            {userInitials}
          </div>

          <button
            type="button"
            className="icon-circle-btn"
            title="Sign out"
            onClick={handleLogout}
          >
            <LogOut size={15} />
          </button>
        </div>
      </header>

      <main className="main-content">
        {error && <div className="error-banner">{error}</div>}

        {searchOpen && (
          <div style={{ display: 'flex', gap: 10 }}>
            <input
              className="input"
              placeholder="Search incidents by title or service..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
            />
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              onClick={() => {
                setSearchQuery('');
                setSearchOpen(false);
              }}
            >
              Clear
            </button>
          </div>
        )}

        {activeTab === 'overview' && (
          <OverviewBento
            user={user}
            incidents={incidents}
            services={services}
            analytics={analytics}
            members={members}
            outboxEvents={outboxEvents}
            runbooks={runbooks}
            onNavigate={setActiveTab}
            onSelectIncident={(id) => setSelectedIncidentId(id)}
            onQuickDeclare={async (title) => {
              if (!token) return;
              try {
                const created = await api.createIncident(token, {
                  title,
                  severity: 'HIGH',
                });
                setSelectedIncidentId(created.id);
                setActiveTab('incidents');
                void refreshOpsPanels(token);
              } catch (err) {
                setError(err instanceof Error ? err.message : 'Failed to create incident');
              }
            }}
          />
        )}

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
                    <div className="row-between" style={{ marginBottom: 12 }}>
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

                  {selectedIncidentCommits.length > 0 && (
                    <div style={{ marginBottom: 12 }}>
                      <div className="muted" style={{ fontWeight: 600, marginBottom: 6 }}>
                        <GitCommit size={13} style={{ verticalAlign: 'text-bottom' }} /> Recent GitHub Activity ({selectedIncident.serviceName})
                      </div>
                      <div className="list">
                        {selectedIncidentCommits.slice(0, 3).map((gh) => (
                          <div key={gh.id} className="event-row row-between">
                            <span>
                              <span className="badge health-UNKNOWN">{gh.refOrSha ?? gh.eventType}</span>{' '}
                              <span style={{ fontSize: '0.85rem' }}>{gh.title}</span>
                            </span>
                            <span className="muted">{gh.actor} · {formatTime(gh.occurredAt)}</span>
                          </div>
                        ))}
                      </div>
                    </div>
                  )}

                  {selectedIncidentRunbooks.length > 0 && (
                    <div style={{ marginBottom: 12 }}>
                      <div className="muted" style={{ fontWeight: 600, marginBottom: 6 }}>
                        <BookOpen size={13} style={{ verticalAlign: 'text-bottom' }} /> Applicable Runbooks
                      </div>
                      <div className="list">
                        {selectedIncidentRunbooks.slice(0, 2).map((rb) => (
                          <div key={rb.id} className="event-row row-between">
                            <div>
                              <strong style={{ fontSize: '0.86rem' }}>{rb.title}</strong>
                              <div className="muted" style={{ whiteSpace: 'pre-line' }}>
                                {rb.markdownSteps}
                              </div>
                            </div>
                            {canMutate && (
                              <button
                                type="button"
                                className="btn btn-sm"
                                onClick={() =>
                                  token && api.executeRunbook(token, rb.id, selectedIncident.id)
                                }
                              >
                                <Play size={12} /> {rb.actionLabel || 'Run Runbook'}
                              </button>
                            )}
                          </div>
                        ))}
                      </div>
                    </div>
                  )}

                  <h3 style={{ fontSize: '0.9rem', marginBottom: 8 }}>
                    <MessageSquare size={15} style={{ verticalAlign: 'text-bottom' }} />{' '}
                    Live Timeline & Responder Chat
                  </h3>

                  <IncidentReplay
                    events={incidentEvents}
                    onVisibleCountChange={setReplayVisibleCount}
                  />

                  <div className="timeline">
                    {visibleEvents.map((ev) => (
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
                <input
                  className="input"
                  placeholder="GitHub repo (owner/repo)"
                  value={svcRepo}
                  onChange={(e) => setSvcRepo(e.target.value)}
                />
                <input
                  className="input"
                  placeholder="GitHub webhook secret (optional)"
                  value={svcGhSecret}
                  onChange={(e) => setSvcGhSecret(e.target.value)}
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
                      <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                        <strong>{svc.name}</strong>
                        <span className={`badge health-${svc.currentStatus}`}>
                          {svc.currentStatus}
                        </span>
                        {svc.githubRepo && <span className="pill">{svc.githubRepo}</span>}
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
                              Simulate Alert
                            </button>
                            <button
                              type="button"
                              className="btn btn-secondary btn-sm"
                              onClick={() => handleSimulateGithubPush(svc)}
                            >
                              <GitCommit size={13} /> Simulate Commit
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
                      Alert Webhook: POST /api/webhooks/alerts/{svc.serviceKey} · GitHub Webhook: /api/webhooks/github/{svc.serviceKey}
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

              {canAdmin && (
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
                      {canAdmin && (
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
                  <GitBranch size={17} /> Service Dependency Graph & Blast Radius
                </h2>
              </div>

              <DependencyGraph
                services={services}
                dependencies={dependencies}
                blastRadius={blastRadius}
                onSelectService={async (svcId) => {
                  if (!token) return;
                  const res = await api.blastRadius(token, svcId);
                  setBlastRadius(res);
                }}
              />

              {blastRadius && (
                <div className="event-row" style={{ marginTop: 10 }}>
                  <strong>Blast radius for {blastRadius.rootServiceName}:</strong>{' '}
                  {blastRadius.impactedServices.length === 0 ? (
                    <span className="muted">No downstream dependents affected.</span>
                  ) : (
                    <span>
                      {blastRadius.impactedServices.map((s) => s.serviceName).join(', ')} impacted
                    </span>
                  )}
                </div>
              )}

              {canMutate && services.length >= 2 && (
                <form className="inline-form" style={{ marginTop: 12 }} onSubmit={handleAddDependency}>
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

              <div className="list" style={{ marginTop: 10 }}>
                {dependencies.map((d) => (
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
                ))}
              </div>
            </div>
          </section>
        )}

        {activeTab === 'runbooks' && (
          <section className="workspace-grid">
            <div className="card">
              <div className="card-header">
                <h2 className="card-title">
                  <BookOpen size={17} /> Automated Runbooks & Checklists
                </h2>
              </div>

              {canMutate && (
                <form className="inline-form" onSubmit={handleCreateRunbook}>
                  <input
                    className="input"
                    placeholder="Runbook title"
                    required
                    value={rbTitle}
                    onChange={(e) => setRbTitle(e.target.value)}
                  />
                  <select
                    className="select"
                    value={rbServiceId}
                    onChange={(e) => setRbServiceId(e.target.value)}
                  >
                    <option value="">All services</option>
                    {services.map((s) => (
                      <option key={s.id} value={s.id}>
                        {s.name}
                      </option>
                    ))}
                  </select>
                  <input
                    className="input"
                    placeholder="Action button label (optional)"
                    value={rbActionLabel}
                    onChange={(e) => setRbActionLabel(e.target.value)}
                  />
                  <input
                    className="input"
                    placeholder="Action webhook URL (optional)"
                    value={rbActionUrl}
                    onChange={(e) => setRbActionUrl(e.target.value)}
                  />
                  <textarea
                    className="textarea"
                    style={{ gridColumn: '1 / -1' }}
                    rows={3}
                    required
                    value={rbSteps}
                    onChange={(e) => setRbSteps(e.target.value)}
                  />
                  <button className="btn btn-sm" type="submit">
                    <Plus size={14} /> Save Runbook
                  </button>
                </form>
              )}

              <div className="list">
                {runbooks.length === 0 ? (
                  <div className="muted">No runbooks created yet.</div>
                ) : (
                  runbooks.map((rb) => (
                    <div key={rb.id} className="event-row">
                      <div className="row-between" style={{ marginBottom: 4 }}>
                        <strong>{rb.title}</strong>
                        <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
                          <span className="pill">{rb.serviceName || 'Global'}</span>
                          {canMutate && (
                            <button
                              type="button"
                              className="btn btn-secondary btn-sm"
                              onClick={async () => {
                                if (!token) return;
                                await api.deleteRunbook(token, rb.id);
                                setRunbooks((prev) => prev.filter((item) => item.id !== rb.id));
                              }}
                            >
                              <Trash2 size={13} />
                            </button>
                          )}
                        </div>
                      </div>
                      <div className="muted" style={{ whiteSpace: 'pre-line' }}>
                        {rb.markdownSteps}
                      </div>
                    </div>
                  ))
                )}
              </div>
            </div>

            <div className="card">
              <div className="card-header">
                <h2 className="card-title">
                  <Bell size={17} /> Smart Notification Channels & Delivery Log
                </h2>
              </div>

              {canAdmin && (
                <form className="inline-form" onSubmit={handleCreateChannel}>
                  <input
                    className="input"
                    placeholder="Channel name"
                    required
                    value={chName}
                    onChange={(e) => setChName(e.target.value)}
                  />
                  <select
                    className="select"
                    value={chType}
                    onChange={(e) =>
                      setChType(e.target.value as 'SLACK' | 'WEBHOOK' | 'EMAIL')
                    }
                  >
                    <option value="EMAIL">EMAIL</option>
                    <option value="SLACK">SLACK</option>
                    <option value="WEBHOOK">WEBHOOK</option>
                  </select>
                  <input
                    className="input"
                    placeholder="Email address or webhook URL"
                    required
                    value={chTarget}
                    onChange={(e) => setChTarget(e.target.value)}
                  />
                  <select
                    className="select"
                    value={chSeverity}
                    onChange={(e) => setChSeverity(e.target.value as IncidentSeverity)}
                  >
                    <option value="CRITICAL">CRITICAL only</option>
                    <option value="HIGH">HIGH+</option>
                    <option value="MEDIUM">MEDIUM+</option>
                    <option value="LOW">ALL (LOW+)</option>
                  </select>
                  <button className="btn btn-sm" type="submit">
                    <Plus size={14} /> Add Channel
                  </button>
                </form>
              )}

              <div className="list" style={{ marginBottom: 14 }}>
                {channels.map((ch) => (
                  <div key={ch.id} className="event-row row-between">
                    <div>
                      <strong>{ch.name}</strong>{' '}
                      <span className="pill">{ch.channelType}</span>{' '}
                      <span className={`badge sev-${ch.minSeverity}`}>{ch.minSeverity}+</span>
                      <div className="muted mono">{ch.target}</div>
                    </div>
                    {canAdmin && (
                      <button
                        type="button"
                        className="btn btn-secondary btn-sm"
                        onClick={async () => {
                          if (!token) return;
                          const updated = await api.toggleNotificationChannel(
                            token,
                            ch.id,
                            !ch.enabled
                          );
                          setChannels((prev) =>
                            prev.map((item) => (item.id === updated.id ? updated : item))
                          );
                        }}
                      >
                        {ch.enabled ? 'Disable' : 'Enable'}
                      </button>
                    )}
                  </div>
                ))}
              </div>

              <h3 style={{ fontSize: '0.88rem', marginBottom: 8 }}>Recent Notifications</h3>
              <div className="list">
                {notificationLogs.length === 0 ? (
                  <div className="muted">No notifications dispatched yet.</div>
                ) : (
                  notificationLogs.slice(0, 8).map((n) => (
                    <div key={n.id} className="event-row row-between">
                      <span>
                        <span className={`badge ${n.status === 'SENT' ? 'health-HEALTHY' : 'health-DOWN'}`}>
                          {n.status}
                        </span>{' '}
                        <strong>{n.channel}</strong> · <span className="muted">{n.detail}</span>
                      </span>
                      <span className="muted">{formatTime(n.createdAt)}</span>
                    </div>
                  ))
                )}
              </div>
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
                  <div className="kpi-value" style={{ color: '#22c55e' }}>
                    {analytics.healthCheckUptimePercent}%
                  </div>
                </div>
                <div className="kpi-card">
                  <div className="kpi-label">Duplicate Alerts Collapsed</div>
                  <div className="kpi-value" style={{ color: '#4f5dff' }}>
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
          <section className="workspace-grid">
            <div className="card">
              <div className="card-header">
                <h2 className="card-title">
                  <Users size={17} /> Organization Members, Roles &amp; Presence
                </h2>
                {canAdmin && (
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    onClick={() => setShowOnboarding(true)}
                  >
                    Onboarding Setup
                  </button>
                )}
              </div>

              {canAdmin && (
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
                    <option value="ENGINEER">ENGINEER</option>
                    <option value="VIEWER">VIEWER</option>
                    <option value="ADMIN">ADMIN</option>
                    {user.role === 'ORGANIZATION_OWNER' && (
                      <option value="ORGANIZATION_OWNER">ORGANIZATION_OWNER</option>
                    )}
                  </select>
                  <button className="btn btn-sm" type="submit">
                    <Plus size={14} /> Invite Member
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
                        <span className={`pill ${isOnline ? 'pill-live' : ''}`}>
                          {isOnline ? 'ONLINE' : 'OFFLINE'}
                        </span>
                        {canAdmin && m.id !== user.id ? (
                          <select
                            className="select"
                            style={{ width: 'auto', padding: '4px 10px', fontSize: '0.76rem' }}
                            value={m.role}
                            onChange={async (e) => {
                              if (!token) return;
                              setError(null);
                              try {
                                const updated = await api.updateMemberRole(
                                  token,
                                  m.id,
                                  e.target.value as Role
                                );
                                setMembers((prev) =>
                                  prev.map((item) =>
                                    item.id === m.id ? { ...item, role: updated.role } : item
                                  )
                                );
                              } catch (err) {
                                setError(err instanceof Error ? err.message : 'Role update failed');
                              }
                            }}
                          >
                            <option value="VIEWER">VIEWER</option>
                            <option value="ENGINEER">ENGINEER</option>
                            <option value="ADMIN">ADMIN</option>
                            <option value="ORGANIZATION_OWNER">ORGANIZATION_OWNER</option>
                          </select>
                        ) : (
                          <span className="pill">{m.role}</span>
                        )}
                        {canAdmin && m.id !== user.id && (
                          <button
                            type="button"
                            className="btn btn-secondary btn-sm"
                            title="Remove member"
                            onClick={async () => {
                              if (!token) return;
                              setError(null);
                              try {
                                await api.removeMember(token, m.id);
                                setMembers((prev) => prev.filter((item) => item.id !== m.id));
                              } catch (err) {
                                setError(err instanceof Error ? err.message : 'Failed to remove member');
                              }
                            }}
                          >
                            <Trash2 size={13} />
                          </button>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>

            <div className="card">
              <div className="card-header">
                <h2 className="card-title">
                  <Shield size={17} /> Engineering Teams
                </h2>
              </div>

              {canAdmin && (
                <form
                  className="inline-form"
                  onSubmit={async (e) => {
                    e.preventDefault();
                    if (!token || !newTeamName.trim()) return;
                    setError(null);
                    try {
                      const created = await api.createTeam(token, {
                        name: newTeamName.trim(),
                        description: newTeamDesc.trim() || undefined,
                      });
                      setTeams((prev) => [...prev, created]);
                      setNewTeamName('');
                      setNewTeamDesc('');
                    } catch (err) {
                      setError(err instanceof Error ? err.message : 'Failed to create team');
                    }
                  }}
                >
                  <input
                    className="input"
                    placeholder="Team name"
                    required
                    value={newTeamName}
                    onChange={(e) => setNewTeamName(e.target.value)}
                  />
                  <input
                    className="input"
                    placeholder="Description"
                    value={newTeamDesc}
                    onChange={(e) => setNewTeamDesc(e.target.value)}
                  />
                  <button className="btn btn-sm" type="submit">
                    <Plus size={14} /> Create Team
                  </button>
                </form>
              )}

              <div className="list">
                {teams.length === 0 ? (
                  <div className="muted">No teams created yet.</div>
                ) : (
                  teams.map((t) => (
                    <div key={t.id} className="event-row row-between">
                      <div>
                        <strong>{t.name}</strong>
                        {t.description && <div className="muted">{t.description}</div>}
                      </div>
                      <span className="pill">{t.memberCount} members</span>
                    </div>
                  ))
                )}
              </div>
            </div>
          </section>
        )}
      </main>
    </div>
  );
}
