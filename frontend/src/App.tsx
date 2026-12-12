import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Activity,
  BarChart3,
  Bell,
  BookOpen,
  Brain,
  Building2,
  FileClock,
  FlaskConical,
  GitBranch,
  GitPullRequest,
  History,
  Layers,
  LayoutDashboard,
  LogOut,
  Menu,
  MessageSquare,
  Plus,
  Rocket,
  Search,
  Server,
  Shield,
  ShieldAlert,
  ShieldCheck,
  Trash2,
  Users,
  Wifi,
  WifiOff,
  Wrench,
  X,
} from 'lucide-react';
import { api } from './api';
import { createLiveOpsStompClient, type LiveOpsSocketHandle } from './ws';
import { AlertsPanel } from './components/AlertsPanel';
import { AnalyticsPanel } from './components/AnalyticsPanel';
import { ApplicationsPanel } from './components/ApplicationsPanel';
import { AuditLogsPanel } from './components/AuditLogsPanel';
import { DependencyGraph } from './components/DependencyGraph';
import { HistoricalIncidentsPanel } from './components/HistoricalIncidentsPanel';
import { IncidentsPanel } from './components/IncidentsPanel';
import { IntelligencePanel } from './components/IntelligencePanel';
import { OrgSettingsPanel } from './components/OrgSettingsPanel';
import { RegressionPanel } from './components/RegressionPanel';
import { DeploymentsPanel } from './components/DeploymentsPanel';
import { RemediationPanel } from './components/RemediationPanel';
import { OverviewBento } from './components/OverviewBento';
import { AuthScreen } from './components/AuthScreen';
import { OnboardingWizard } from './components/OnboardingWizard';
import { ServicesPanel } from './components/ServicesPanel';
import { TelemetryPanel } from './components/TelemetryPanel';
import type {
  AnalyticsView,
  ApplicationView,
  AuthResponse,
  BlastRadiusView,
  DeadLetterEventView,
  EscalationPolicyView,
  GitHubActivityView,
  IncidentEventView,
  IncidentView,
  NotificationChannelView,
  NotificationLogView,
  OnlineResponderView,
  OutboxEventView,
  ReliabilityAnalyticsView,
  Role,
  RoomParticipantView,
  RunbookView,
  ServiceDependencyView,
  ServiceView,
  SharedNotesView,
  TeamView,
  UserView,
  WorkspaceTab,
} from './types';

const TOKEN_STORAGE_KEY = 'liveops_token';
const REFRESH_STORAGE_KEY = 'liveops_refresh_token';

const VALID_TABS = new Set<WorkspaceTab>([
  'overview',
  'applications',
  'services',
  'topology',
  'telemetry',
  'alerts',
  'incidents',
  'incident-details',
  'incident-room',
  'historical-incidents',
  'intelligence',
  'regression',
  'experiments',
  'deployments',
  'integrations',
  'runbooks',
  'analytics',
  'org-settings',
  'team',
  'audit-logs',
]);

function readTabFromHash(): WorkspaceTab {
  if (typeof window === 'undefined') return 'overview';
  const raw = window.location.hash.replace(/^#\/?/, '').trim() as WorkspaceTab;
  return VALID_TABS.has(raw) ? raw : 'overview';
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
  const [activeTab, setActiveTabState] = useState<WorkspaceTab>(() => readTabFromHash());
  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [appFilterForServices, setAppFilterForServices] = useState<string>('ALL');
  const [telemetryServiceId, setTelemetryServiceId] = useState<string | null>(null);
  const [searchOpen, setSearchOpen] = useState(false);
  const [searchQuery, setSearchQuery] = useState('');
  const [services, setServices] = useState<ServiceView[]>([]);
  const [incidents, setIncidents] = useState<IncidentView[]>([]);
  const [members, setMembers] = useState<UserView[]>([]);
  const [onlineResponders, setOnlineResponders] = useState<OnlineResponderView[]>([]);
  const [analytics, setAnalytics] = useState<AnalyticsView | null>(null);
  const [reliabilityAnalytics, setReliabilityAnalytics] = useState<ReliabilityAnalyticsView | null>(null);
  const [loadingReliability, setLoadingReliability] = useState(false);
  const [policies, setPolicies] = useState<EscalationPolicyView[]>([]);
  const [outboxEvents, setOutboxEvents] = useState<OutboxEventView[]>([]);
  const [deadLetters, setDeadLetters] = useState<DeadLetterEventView[]>([]);
  const [dependencies, setDependencies] = useState<ServiceDependencyView[]>([]);
  const [blastRadius, setBlastRadius] = useState<BlastRadiusView | null>(null);
  const [githubActivities, setGithubActivities] = useState<GitHubActivityView[]>([]);
  const [runbooks, setRunbooks] = useState<RunbookView[]>([]);
  const [channels, setChannels] = useState<NotificationChannelView[]>([]);
  const [notificationLogs, setNotificationLogs] = useState<NotificationLogView[]>([]);

  const [selectedIncidentId, setSelectedIncidentId] = useState<string | null>(null);
  const [selectedScenarioId, setSelectedScenarioId] = useState<string | null>(null);
  const [remediationIncidentId, setRemediationIncidentId] = useState<string | null>(null);
  const [incidentEvents, setIncidentEvents] = useState<IncidentEventView[]>([]);
  const [roomParticipants, setRoomParticipants] = useState<RoomParticipantView[]>([]);
  const [sharedNotes, setSharedNotes] = useState<SharedNotesView | null>(null);

  const socketRef = useRef<LiveOpsSocketHandle | null>(null);
  const selectedIncidentIdRef = useRef<string | null>(null);
  const incidentEventsRef = useRef<IncidentEventView[]>([]);
  selectedIncidentIdRef.current = selectedIncidentId;
  incidentEventsRef.current = incidentEvents;

  // Team member assignment & org team creation
  const [teams, setTeams] = useState<TeamView[]>([]);
  const [applications, setApplications] = useState<ApplicationView[]>([]);
  const [newTeamName, setNewTeamName] = useState('');
  const [newTeamDesc, setNewTeamDesc] = useState('');
  const [assignTeamId, setAssignTeamId] = useState('');
  const [assignUserId, setAssignUserId] = useState('');
  const [memberName, setMemberName] = useState('');
  const [memberEmail, setMemberEmail] = useState('');
  const [memberPassword, setMemberPassword] = useState('Password123!');
  const [memberRole, setMemberRole] = useState<Role>('ENGINEER');

  // Dependency & Runbook forms
  const [depSourceId, setDepSourceId] = useState('');
  const [depTargetId, setDepTargetId] = useState('');
  const [rbTitle, setRbTitle] = useState('');
  const [rbServiceId, setRbServiceId] = useState('');
  const [rbSteps, setRbSteps] = useState('1. Check error logs\n2. Inspect DB connection pool');
  const [rbActionLabel, setRbActionLabel] = useState('');
  const [rbActionUrl, setRbActionUrl] = useState('');

  const setActiveTab = useCallback((nextTab: WorkspaceTab) => {
    setActiveTabState(nextTab);
    setMobileNavOpen(false);
    if (typeof window !== 'undefined' && window.location.hash !== `#/${nextTab}`) {
      window.location.hash = `#/${nextTab}`;
    }
  }, []);

  useEffect(() => {
    const handleHash = () => {
      setActiveTabState(readTabFromHash());
    };
    window.addEventListener('hashchange', handleHash);
    return () => window.removeEventListener('hashchange', handleHash);
  }, []);

  const canAdmin = user?.role === 'ORGANIZATION_OWNER' || user?.role === 'ADMIN';
  const canMutate = canAdmin || user?.role === 'ENGINEER';

  const loadWorkspace = useCallback(async (jwt: string) => {
    setLoadingReliability(true);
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
        dlq,
        relStats,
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
        api.listDeadLetters(jwt),
        api.reliabilityAnalytics(jwt),
      ]);
      setUser(me);
      setServices(svcs);
      setIncidents(incs);
      setMembers(team);
      setAnalytics(stats);
      setReliabilityAnalytics(relStats);
      setPolicies(pols);
      setDependencies(deps);
      setOutboxEvents(outbox);
      setDeadLetters(dlq);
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
    } finally {
      setLoadingReliability(false);
    }
  }, []);

  const refreshOpsPanels = useCallback(async (jwt: string) => {
    try {
      const [stats, relStats, outbox, online, nLogs, gh, dlq] = await Promise.all([
        api.analytics(jwt),
        api.reliabilityAnalytics(jwt),
        api.listOutbox(jwt),
        api.listOnline(jwt),
        api.listNotifications(jwt),
        api.listGithubActivities(jwt),
        api.listDeadLetters(jwt),
      ]);
      setAnalytics(stats);
      setReliabilityAnalytics(relStats);
      setOutboxEvents(outbox);
      setDeadLetters(dlq);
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

  // Keep member directory & teams synced when navigating to Teams & Users
  useEffect(() => {
    if (!token || activeTab !== 'team') return;
    void Promise.all([api.members(token), api.listTeams(token)])
      .then(([m, t]) => {
        setMembers(m);
        setTeams(t);
      })
      .catch(() => {
        // retain loaded state on transient error
      });
  }, [token, activeTab]);

  // Responder presence heartbeat every 20s
  useEffect(() => {
    if (!token) return;
    void api.heartbeat(token).then(() => api.listOnline(token).then(setOnlineResponders));
    const timer = window.setInterval(() => {
      void api.heartbeat(token).then(() => api.listOnline(token).then(setOnlineResponders));
    }, 20000);
    return () => window.clearInterval(timer);
  }, [token]);

  // Load room snapshot + subscribe STOMP room when selected incident changes
  useEffect(() => {
    if (!token || !selectedIncidentId) {
      setIncidentEvents([]);
      setRoomParticipants([]);
      setSharedNotes(null);
      socketRef.current?.subscribeRoom(null);
      return;
    }
    socketRef.current?.subscribeRoom(selectedIncidentId);
    api
      .getIncidentRoom(token, selectedIncidentId)
      .then((room) => {
        if (selectedIncidentIdRef.current !== selectedIncidentId) return;
        setIncidentEvents(room.events);
        setRoomParticipants(room.participants);
        setSharedNotes(room.sharedNotes);
      })
      .catch((err) => setError(err instanceof Error ? err.message : 'Failed to load incident room'));
  }, [token, selectedIncidentId]);

  // Keep active incident room STOMP presence fresh
  useEffect(() => {
    if (!wsConnected || !selectedIncidentId) return;
    socketRef.current?.publish(`/app/incidents/${selectedIncidentId}/heartbeat`, {});
    const hbTimer = window.setInterval(() => {
      if (selectedIncidentIdRef.current) {
        socketRef.current?.publish(`/app/incidents/${selectedIncidentIdRef.current}/heartbeat`, {});
      }
    }, 20000);
    return () => window.clearInterval(hbTimer);
  }, [wsConnected, selectedIncidentId]);

  // Persistent STOMP WebSocket connection across incident switches
  useEffect(() => {
    if (!token || !user?.tenantId) return;

    const handle = createLiveOpsStompClient(token, user.tenantId, {
      onConnectionChange: setWsConnected,
      onReconnect: () => {
        const incId = selectedIncidentIdRef.current;
        if (!incId) return;
        const events = incidentEventsRef.current;
        const afterIso = events.length > 0 ? events[events.length - 1].createdAt : undefined;
        void api
          .getIncidentRoom(token, incId, afterIso)
          .then((delta) => {
            if (selectedIncidentIdRef.current !== incId) return;
            setIncidents((prev) =>
              prev.map((i) => (i.id === delta.incident.id ? delta.incident : i))
            );
            if (delta.events.length > 0) {
              setIncidentEvents((prev) => {
                const seen = new Set(prev.map((e) => e.id));
                const next = delta.events.filter((e) => !seen.has(e.id));
                return next.length > 0 ? [...prev, ...next] : prev;
              });
            }
            setRoomParticipants(delta.participants);
            setSharedNotes(delta.sharedNotes);
          })
          .catch(() => {
            // fallback gracefully if transient error on catch-up
          });
      },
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

        if (msg.latestEvent && msg.incident.id === selectedIncidentIdRef.current) {
          setIncidentEvents((prev) => {
            if (prev.some((e) => e.id === msg.latestEvent!.id)) return prev;
            return [...prev, msg.latestEvent!];
          });
        }
        void refreshOpsPanels(token);
      },
      onRoomEvent: (roomEvt) => {
        if (roomEvt.incident) {
          const inc = roomEvt.incident;
          setIncidents((prev) =>
            prev.map((i) => (i.id === inc.id ? inc : i))
          );
        }
        if (roomEvt.incidentId === selectedIncidentIdRef.current) {
          if (roomEvt.participants) {
            setRoomParticipants(roomEvt.participants);
          }
          if (roomEvt.sharedNotes) {
            setSharedNotes(roomEvt.sharedNotes);
          }
          if (roomEvt.latestEvent) {
            const ev = roomEvt.latestEvent;
            setIncidentEvents((prev) =>
              prev.some((item) => item.id === ev.id) ? prev : [...prev, ev]
            );
          }
        }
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

    socketRef.current = handle;
    if (selectedIncidentIdRef.current) {
      handle.subscribeRoom(selectedIncidentIdRef.current);
    }

    return () => {
      socketRef.current = null;
      void handle.deactivate();
      setWsConnected(false);
    };
  }, [token, user?.tenantId, refreshOpsPanels]);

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

  const handleSimulateWebhook = async (service: ServiceView) => {
    setError(null);
    try {
      const inc = await api.sendWebhookAlert(
        service.serviceKey,
        {
          title: `${service.name} high error rate (5xx spike)`,
          description: 'Simulated alert from LiveOps Ops Console webhook test',
          severity: 'CRITICAL',
          fingerprint: `sim-${service.serviceKey}-5xx`,
        },
        token ?? undefined
      );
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
        user.fullName,
        token ?? undefined
      );
      setGithubActivities((prev) => [...created, ...prev]);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'GitHub simulation failed');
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

  const kpis = useMemo(() => {
    const open = incidents.filter((i) => i.status === 'OPEN').length;
    const acked = incidents.filter(
      (i) => i.status === 'ACKNOWLEDGED' || i.status === 'INVESTIGATING'
    ).length;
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

  const navGroups: Array<{
    group: string;
    items: Array<{ id: WorkspaceTab; label: string; badge?: number; icon: React.ReactNode }>;
  }> = [
    {
      group: 'Operations & Response',
      items: [
        { id: 'overview', label: 'Main Dashboard', icon: <LayoutDashboard size={15} /> },
        { id: 'alerts', label: 'Alerts', icon: <ShieldAlert size={15} /> },
        { id: 'incidents', label: 'Incident List', badge: kpis.open + kpis.acked, icon: <Bell size={15} /> },
        { id: 'incident-details', label: 'Incident Details', icon: <Activity size={15} /> },
        { id: 'incident-room', label: 'Live Incident Room', icon: <MessageSquare size={15} /> },
        { id: 'historical-incidents', label: 'Historical Incidents', icon: <History size={15} /> },
      ],
    },
    {
      group: 'Systems & Telemetry',
      items: [
        { id: 'applications', label: 'Applications', badge: applications.length, icon: <Layers size={15} /> },
        { id: 'services', label: 'Services', badge: services.length, icon: <Server size={15} /> },
        { id: 'telemetry', label: 'Metrics & Health', icon: <Activity size={15} /> },
        { id: 'topology', label: 'Service Topology', icon: <GitBranch size={15} /> },
      ],
    },
    {
      group: 'Intelligence & Prevention',
      items: [
        { id: 'intelligence', label: 'Intelligence Centre', icon: <Brain size={15} /> },
        { id: 'regression', label: 'Regression Scenarios', icon: <ShieldCheck size={15} /> },
        { id: 'experiments', label: 'Experiment Execution', icon: <FlaskConical size={15} /> },
        { id: 'runbooks', label: 'Remediation & Runbooks', icon: <Wrench size={15} /> },
      ],
    },
    {
      group: 'Release Governance',
      items: [
        { id: 'deployments', label: 'Deployment Risk', icon: <Rocket size={15} /> },
        { id: 'integrations', label: 'GitHub Integrations', icon: <GitPullRequest size={15} /> },
      ],
    },
    {
      group: 'Analytics & Admin',
      items: [
        { id: 'analytics', label: 'Reliability Analytics', icon: <BarChart3 size={15} /> },
        { id: 'org-settings', label: 'Organization Settings', icon: <Building2 size={15} /> },
        { id: 'team', label: 'Teams & Users', badge: onlineResponders.length, icon: <Users size={15} /> },
        { id: 'audit-logs', label: 'Audit Logs', icon: <FileClock size={15} /> },
      ],
    },
  ];

  return (
    <div className="app-shell">
      <header className="topbar">
        <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
          <button
            type="button"
            className="icon-circle-btn nav-toggle-btn"
            aria-label={mobileNavOpen ? 'Close navigation menu' : 'Open navigation menu'}
            aria-expanded={mobileNavOpen}
            onClick={() => setMobileNavOpen((v) => !v)}
          >
            {mobileNavOpen ? <X size={16} /> : <Menu size={16} />}
          </button>
          <div className="brand-row" style={{ cursor: 'pointer' }} onClick={() => setActiveTab('overview')}>
            <span className="brand-dot" />
            <span>LiveOps</span>
            <span className="pill">{user.tenantName}</span>
          </div>
        </div>

        <nav className="nav-pill-group" aria-label="Quick navigation">
          {(
            [
              ['overview', 'Dashboard'],
              ['incidents', `Incidents (${kpis.open + kpis.acked})`],
              ['intelligence', 'Intelligence'],
              ['regression', 'Regression'],
              ['deployments', 'Deployments'],
              ['runbooks', 'Remediation'],
              ['analytics', 'Analytics'],
            ] as Array<[WorkspaceTab, string]>
          ).map(([tabId, label]) => (
            <button
              key={tabId}
              type="button"
              className={`nav-pill-btn ${activeTab === tabId ? 'active' : ''}`}
              aria-current={activeTab === tabId ? 'page' : undefined}
              onClick={() => {
                setActiveTab(tabId);
                if (tabId === 'analytics' && token) void refreshOpsPanels(token);
              }}
            >
              {label}
            </button>
          ))}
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
            aria-label="Search incidents"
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
            aria-label="Notifications and Remediation"
            onClick={() => setActiveTab('runbooks')}
          >
            <Bell size={15} />
          </button>

          <button
            type="button"
            className="avatar-circle"
            style={{ border: 'none', cursor: 'pointer' }}
            title={`${user.fullName} (${user.role}) — Organization Settings`}
            aria-label="Organization Settings"
            onClick={() => setActiveTab('org-settings')}
          >
            {userInitials}
          </button>

          <button
            type="button"
            className="icon-circle-btn"
            title="Sign out"
            aria-label="Sign out"
            onClick={handleLogout}
          >
            <LogOut size={15} />
          </button>
        </div>
      </header>

      <div className="workspace-layout">
        <aside
          className={`side-nav ${mobileNavOpen ? 'mobile-open' : ''}`}
          aria-label="Primary sections"
        >
          {navGroups.map((group) => (
            <div key={group.group}>
              <div className="side-nav-group-label">{group.group}</div>
              <div style={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
                {group.items.map((item) => (
                  <button
                    key={item.id}
                    type="button"
                    className={`side-nav-btn ${activeTab === item.id ? 'active' : ''}`}
                    aria-current={activeTab === item.id ? 'page' : undefined}
                    onClick={() => {
                      if (item.id === 'services') setAppFilterForServices('ALL');
                      setActiveTab(item.id);
                      if (item.id === 'analytics' && token) void refreshOpsPanels(token);
                    }}
                  >
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
                      {item.icon}
                      <span>{item.label}</span>
                    </span>
                    {typeof item.badge === 'number' && (
                      <span className="pill" style={{ padding: '1px 7px', fontSize: '0.7rem' }}>
                        {item.badge}
                      </span>
                    )}
                  </button>
                ))}
              </div>
            </div>
          ))}
        </aside>

        <main className="main-content" style={{ minWidth: 0 }}>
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
            reliabilityAnalytics={reliabilityAnalytics}
            loadingAnalytics={loadingReliability}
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
                setActiveTab('incident-details');
                void refreshOpsPanels(token);
              } catch (err) {
                setError(err instanceof Error ? err.message : 'Failed to create incident');
              }
            }}
          />
        )}

        {activeTab === 'alerts' && token && (
          <AlertsPanel
            token={token}
            services={services}
            onOpenIncident={(incId) => {
              setSelectedIncidentId(incId);
              setActiveTab('incident-details');
            }}
          />
        )}

        {(activeTab === 'incidents' ||
          activeTab === 'incident-details' ||
          activeTab === 'incident-room') &&
          token && (
          <IncidentsPanel
            token={token}
            incidents={incidents}
            services={services}
            members={members}
            runbooks={runbooks}
            githubActivities={githubActivities}
            selectedIncidentId={selectedIncidentId}
            incidentEvents={incidentEvents}
            roomParticipants={roomParticipants}
            sharedNotes={sharedNotes}
            wsConnected={wsConnected}
            canMutate={canMutate}
            viewMode={
              activeTab === 'incident-details'
                ? 'details'
                : activeTab === 'incident-room'
                ? 'room'
                : 'split'
            }
            initialSearchQuery={searchQuery}
            onSelectIncident={(id) => setSelectedIncidentId(id)}
            onOpenMode={(mode) => setActiveTab(mode)}
            onSendStompChat={(incId, msg, clientMessageId) =>
              socketRef.current?.publish(`/app/incidents/${incId}/chat`, {
                message: msg,
                clientMessageId,
              }) ?? false
            }
            onSendStompNote={(incId, note, clientMessageId) =>
              socketRef.current?.publish(`/app/incidents/${incId}/note`, {
                note,
                clientMessageId,
              }) ?? false
            }
            onSharedNotesUpdated={(notes) => setSharedNotes(notes)}
            onGenerateRegressionScenario={async (incId) => {
              const scenario = await api.generateScenarioFromIncident(token, incId, {
                targetEnvironment: 'STAGING',
              });
              setSelectedScenarioId(scenario.id);
              setActiveTab('regression');
            }}
            onOpenRemediation={(incId) => {
              setRemediationIncidentId(incId);
              setActiveTab('runbooks');
            }}
            onIncidentUpdated={(updated) => {
              setIncidents((prev) => {
                const exists = prev.some((i) => i.id === updated.id);
                const next = exists
                  ? prev.map((i) => (i.id === updated.id ? updated : i))
                  : [updated, ...prev];
                return [...next].sort(
                  (a, b) => new Date(b.updatedAt).getTime() - new Date(a.updatedAt).getTime()
                );
              });
            }}
            onEventAppended={(ev) =>
              setIncidentEvents((prev) =>
                prev.some((item) => item.id === ev.id) ? prev : [...prev, ev]
              )
            }
            onRefreshOps={() => void refreshOpsPanels(token)}
          />
        )}

        {activeTab === 'historical-incidents' && token && (
          <HistoricalIncidentsPanel
            incidents={incidents}
            services={services}
            canMutate={canMutate}
            onOpenDetails={(incId) => {
              setSelectedIncidentId(incId);
              setActiveTab('incident-details');
            }}
            onOpenIntelligence={(incId) => {
              setSelectedIncidentId(incId);
              setActiveTab('intelligence');
            }}
            onGenerateRegressionScenario={async (incId) => {
              const scenario = await api.generateScenarioFromIncident(token, incId, {
                targetEnvironment: 'STAGING',
              });
              setSelectedScenarioId(scenario.id);
              setActiveTab('regression');
            }}
          />
        )}

        {activeTab === 'intelligence' && token && (
          <IntelligencePanel
            token={token}
            incidents={incidents}
            services={services}
            selectedIncidentId={selectedIncidentId}
            canMutate={canMutate}
            onSelectIncident={(id) => {
              setSelectedIncidentId(id);
            }}
          />
        )}

        {(activeTab === 'regression' || activeTab === 'experiments') && token && (
          <RegressionPanel
            token={token}
            services={services}
            incidents={incidents}
            canMutate={canMutate}
            initialFocus={activeTab === 'experiments' ? 'executions' : 'scenarios'}
            preselectedScenarioId={selectedScenarioId}
            onScenarioConsumed={() => setSelectedScenarioId(null)}
          />
        )}

        {(activeTab === 'deployments' || activeTab === 'integrations') && token && (
          <DeploymentsPanel
            token={token}
            services={services}
            canMutate={canMutate}
            canAdmin={canAdmin}
            initialSubView={activeTab === 'integrations' ? 'pr-github' : 'risk'}
          />
        )}

        {activeTab === 'applications' && token && (
          <ApplicationsPanel
            token={token}
            applications={applications}
            services={services}
            teams={teams}
            canMutate={canMutate}
            canAdmin={canAdmin}
            onApplicationCreated={(app) =>
              setApplications((prev) => [app, ...prev.filter((a) => a.id !== app.id)])
            }
            onSelectApplicationServices={(appId) => {
              setAppFilterForServices(appId);
              setActiveTab('services');
            }}
          />
        )}

        {activeTab === 'services' && token && (
          <ServicesPanel
            token={token}
            services={services}
            applications={applications}
            initialAppFilter={appFilterForServices}
            canMutate={canMutate}
            onServiceCreated={(svc) =>
              setServices((prev) => [svc, ...prev.filter((s) => s.id !== svc.id)])
            }
            onServiceUpdated={(svc) =>
              setServices((prev) => prev.map((s) => (s.id === svc.id ? svc : s)))
            }
            onSimulateWebhook={handleSimulateWebhook}
            onSimulateGithubPush={handleSimulateGithubPush}
            onOpenTelemetry={(svcId) => {
              setTelemetryServiceId(svcId);
              setActiveTab('telemetry');
            }}
          />
        )}

        {activeTab === 'telemetry' && token && (
          <TelemetryPanel
            token={token}
            services={services}
            initialServiceId={telemetryServiceId}
          />
        )}

        {activeTab === 'topology' && (
          <section className="card">
            <div className="card-header">
              <h2 className="card-title">
                <GitBranch size={17} /> Service Dependency Topology &amp; Blast Radius
              </h2>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                onClick={() => setActiveTab('org-settings')}
              >
                SLA &amp; Escalation Policies
              </button>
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
              {dependencies.length === 0 ? (
                <div className="empty-box">
                  No service dependencies linked yet. Link upstream and downstream services above to compute blast radius automatically.
                </div>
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
                        aria-label={`Remove dependency ${d.sourceServiceName} to ${d.dependsOnServiceName}`}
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
          </section>
        )}

        {activeTab === 'runbooks' && token && (
          <>
            <RemediationPanel
              token={token}
              services={services}
              incidents={incidents}
              runbooks={runbooks}
              canMutate={canMutate}
              canAdmin={canAdmin}
              preselectedIncidentId={remediationIncidentId}
              onIncidentConsumed={() => setRemediationIncidentId(null)}
            />
            <section className="card">
              <div className="card-header">
                <h2 className="card-title">
                  <BookOpen size={17} /> Automated Runbooks &amp; Checklists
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
            </section>
          </>
        )}

        {activeTab === 'analytics' && token && (
          <AnalyticsPanel
            token={token}
            user={user}
            applications={applications}
            services={services}
            outboxEvents={outboxEvents}
            deadLetters={deadLetters}
            canAdmin={canAdmin}
            onReplayDeadLetter={async (dlqId) => {
              const updated = await api.replayDeadLetter(token, dlqId);
              setDeadLetters((prev) =>
                prev.map((item) => (item.id === updated.id ? updated : item))
              );
              void refreshOpsPanels(token);
            }}
            onRefreshOps={() => void refreshOpsPanels(token)}
            onOpenIncident={(incId) => {
              setSelectedIncidentId(incId);
              setActiveTab('incident-details');
            }}
          />
        )}

        {activeTab === 'org-settings' && token && (
          <OrgSettingsPanel
            token={token}
            user={user}
            members={members}
            policies={policies}
            channels={channels}
            notificationLogs={notificationLogs}
            canAdmin={canAdmin}
            onOrganizationUpdated={(newName) =>
              setUser((prev) => (prev ? { ...prev, tenantName: newName } : prev))
            }
            onPolicyCreated={(p) => setPolicies((prev) => [p, ...prev])}
            onPolicyUpdated={(updated) =>
              setPolicies((prev) => prev.map((p) => (p.id === updated.id ? updated : p)))
            }
            onChannelCreated={(ch) => setChannels((prev) => [ch, ...prev])}
            onChannelUpdated={(updated) =>
              setChannels((prev) => prev.map((c) => (c.id === updated.id ? updated : c)))
            }
            onOpenOnboarding={() => setShowOnboarding(true)}
          />
        )}

        {activeTab === 'audit-logs' && token && (
          <AuditLogsPanel token={token} userRole={user.role} />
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

              {canAdmin && teams.length > 0 && members.length > 0 && (
                <form
                  className="inline-form"
                  style={{ marginTop: 12, marginBottom: 0 }}
                  onSubmit={async (e) => {
                    e.preventDefault();
                    if (!token || !assignTeamId || !assignUserId) return;
                    setError(null);
                    try {
                      await api.addTeamMember(token, assignTeamId, {
                        userId: assignUserId,
                        role: 'MEMBER',
                      });
                      const updatedTeams = await api.listTeams(token);
                      setTeams(updatedTeams);
                    } catch (err) {
                      setError(err instanceof Error ? err.message : 'Failed to assign user to team');
                    }
                  }}
                >
                  <select
                    className="select"
                    required
                    aria-label="Select team for member assignment"
                    value={assignTeamId}
                    onChange={(e) => setAssignTeamId(e.target.value)}
                  >
                    <option value="">Select team...</option>
                    {teams.map((t) => (
                      <option key={t.id} value={t.id}>
                        {t.name}
                      </option>
                    ))}
                  </select>
                  <select
                    className="select"
                    required
                    aria-label="Select member to assign"
                    value={assignUserId}
                    onChange={(e) => setAssignUserId(e.target.value)}
                  >
                    <option value="">Select user...</option>
                    {members.map((m) => (
                      <option key={m.id} value={m.id}>
                        {m.fullName}
                      </option>
                    ))}
                  </select>
                  <button className="btn btn-sm" type="submit">
                    Assign to Team
                  </button>
                </form>
              )}
            </div>
          </section>
        )}
      </main>
      </div>
    </div>
  );
}
