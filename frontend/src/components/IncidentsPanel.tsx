import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  AlertCircle,
  Bell,
  BellRing,
  BookOpen,
  CheckCircle2,
  Clock,
  FlaskConical,
  GitCommit,
  MessageSquare,
  Play,
  Plus,
  RotateCcw,
  Search,
  Send,
  ShieldAlert,
  StickyNote,
  Wrench,
} from 'lucide-react';
import { api } from '../api';
import type {
  AlertRecordView,
  GitHubActivityView,
  IncidentEventView,
  IncidentSeverity,
  IncidentStatus,
  IncidentView,
  NotificationLogView,
  RunbookView,
  ServiceView,
  SharedNotesView,
  RoomParticipantView,
  UserView,
} from '../types';
import { IncidentReplay } from './IncidentReplay';
import { IncidentIntelligenceCard } from './IntelligencePanel';

interface IncidentsPanelProps {
  token: string;
  incidents: IncidentView[];
  services: ServiceView[];
  members: UserView[];
  runbooks: RunbookView[];
  githubActivities: GitHubActivityView[];
  selectedIncidentId: string | null;
  incidentEvents: IncidentEventView[];
  roomParticipants?: RoomParticipantView[];
  sharedNotes?: SharedNotesView | null;
  wsConnected?: boolean;
  canMutate: boolean;
  viewMode?: 'split' | 'details' | 'room';
  initialSearchQuery?: string;
  onSelectIncident: (id: string) => void;
  onOpenMode?: (mode: 'incidents' | 'incident-details' | 'incident-room') => void;
  onIncidentUpdated: (inc: IncidentView) => void;
  onEventAppended: (ev: IncidentEventView) => void;
  onSendStompChat?: (incidentId: string, message: string, clientMessageId: string) => boolean;
  onSendStompNote?: (incidentId: string, note: string, clientMessageId: string) => boolean;
  onSharedNotesUpdated?: (notes: SharedNotesView) => void;
  onGenerateRegressionScenario?: (incidentId: string) => Promise<void> | void;
  onOpenRemediation?: (incidentId: string) => void;
  onRefreshOps: () => void;
}

function formatTime(iso: string | null): string {
  if (!iso) return '—';
  return new Date(iso).toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

function formatSlaCountdown(
  dueIso: string | null,
  doneIso: string | null,
  status: IncidentStatus,
  nowMs: number
): { label: string; tone: 'healthy' | 'warn' | 'breach' } {
  if (doneIso) {
    return { label: `Met @ ${formatTime(doneIso)}`, tone: 'healthy' };
  }
  if (!dueIso) {
    return { label: '—', tone: 'healthy' };
  }
  if (status === 'RESOLVED') {
    return { label: `Resolved`, tone: 'healthy' };
  }
  const diffSec = Math.floor((new Date(dueIso).getTime() - nowMs) / 1000);
  if (diffSec <= 0) {
    const overdue = Math.abs(diffSec);
    const m = Math.floor(overdue / 60);
    const s = overdue % 60;
    return { label: `Overdue by ${m}m ${s}s`, tone: 'breach' };
  }
  const m = Math.floor(diffSec / 60);
  const s = diffSec % 60;
  return {
    label: `${m}m ${s}s left`,
    tone: diffSec <= 180 ? 'warn' : 'healthy',
  };
}

export const IncidentsPanel: React.FC<IncidentsPanelProps> = ({
  token,
  incidents,
  services,
  members,
  runbooks,
  githubActivities,
  selectedIncidentId,
  incidentEvents,
  roomParticipants = [],
  sharedNotes = null,
  wsConnected = false,
  canMutate,
  viewMode = 'split',
  initialSearchQuery = '',
  onSelectIncident,
  onOpenMode,
  onIncidentUpdated,
  onEventAppended,
  onSendStompChat,
  onSendStompNote,
  onSharedNotesUpdated,
  onGenerateRegressionScenario,
  onOpenRemediation,
  onRefreshOps,
}) => {
  const [statusFilter, setStatusFilter] = useState<IncidentStatus | 'ALL'>('ALL');
  const [severityFilter, setSeverityFilter] = useState<IncidentSeverity | 'ALL'>('ALL');
  const [serviceFilter, setServiceFilter] = useState<string>('ALL');
  const [searchText, setSearchText] = useState(initialSearchQuery);
  const [listPage, setListPage] = useState(0);
  const PAGE_SIZE = 10;

  useEffect(() => {
    setSearchText(initialSearchQuery);
  }, [initialSearchQuery]);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const [error, setError] = useState<string | null>(null);

  // Create incident form
  const [showCreateForm, setShowCreateForm] = useState(false);
  const [incTitle, setIncTitle] = useState('');
  const [incDesc, setIncDesc] = useState('');
  const [incSeverity, setIncSeverity] = useState<IncidentSeverity>('HIGH');
  const [incServiceId, setIncServiceId] = useState('');

  // Detail sub-resources & inputs
  const [correlatedAlerts, setCorrelatedAlerts] = useState<AlertRecordView[]>([]);
  const [incidentNotifications, setIncidentNotifications] = useState<NotificationLogView[]>([]);
  const [replayVisibleCount, setReplayVisibleCount] = useState<number | null>(null);
  const [noteText, setNoteText] = useState('');
  const [chatText, setChatText] = useState('');
  const [sharedDraft, setSharedDraft] = useState('');
  const [savingSharedNotes, setSavingSharedNotes] = useState(false);
  const [reopenReason, setReopenReason] = useState('');
  const [showReopenBox, setShowReopenBox] = useState(false);

  // Live SLA timer tick every 1s
  useEffect(() => {
    const id = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, []);

  const filteredIncidents = useMemo(() => {
    const needle = searchText.trim().toLowerCase();
    return incidents.filter((inc) => {
      if (statusFilter !== 'ALL' && inc.status !== statusFilter) return false;
      if (severityFilter !== 'ALL' && inc.severity !== severityFilter) return false;
      if (serviceFilter !== 'ALL' && inc.serviceId !== serviceFilter) return false;
      if (!needle) return true;
      return (
        inc.title.toLowerCase().includes(needle) ||
        (inc.serviceName ?? '').toLowerCase().includes(needle) ||
        (inc.fingerprint ?? '').toLowerCase().includes(needle) ||
        (inc.groupKey ?? '').toLowerCase().includes(needle)
      );
    });
  }, [incidents, statusFilter, severityFilter, serviceFilter, searchText]);

  const selectedIncident =
    incidents.find((i) => i.id === selectedIncidentId) ?? filteredIncidents[0] ?? null;

  const totalListPages = Math.max(1, Math.ceil(filteredIncidents.length / PAGE_SIZE));
  const safeListPage = Math.min(listPage, totalListPages - 1);
  const pagedIncidents = filteredIncidents.slice(safeListPage * PAGE_SIZE, safeListPage * PAGE_SIZE + PAGE_SIZE);

  const loadIncidentExtras = useCallback(
    async (incId: string) => {
      try {
        const [alerts, notifs] = await Promise.all([
          api.listIncidentAlerts(token, incId),
          api.listIncidentNotifications(token, incId),
        ]);
        setCorrelatedAlerts(alerts);
        setIncidentNotifications(notifs);
      } catch {
        setCorrelatedAlerts([]);
        setIncidentNotifications([]);
      }
    },
    [token]
  );

  useEffect(() => {
    setReplayVisibleCount(null);
    setShowReopenBox(false);
    setReopenReason('');
    if (selectedIncident) {
      void loadIncidentExtras(selectedIncident.id);
    } else {
      setCorrelatedAlerts([]);
      setIncidentNotifications([]);
    }
  }, [selectedIncident?.id, selectedIncident?.alertCount, loadIncidentExtras]);

  useEffect(() => {
    setSharedDraft(sharedNotes?.content ?? '');
  }, [sharedNotes?.incidentId, sharedNotes?.version, sharedNotes?.content]);

  const visibleEvents =
    replayVisibleCount === null
      ? incidentEvents
      : incidentEvents.slice(0, replayVisibleCount);

  const selectedCommits = selectedIncident?.serviceId
    ? githubActivities.filter((g) => g.serviceId === selectedIncident.serviceId)
    : [];

  const selectedRunbooks = selectedIncident
    ? runbooks.filter(
        (r) => !r.serviceId || r.serviceId === selectedIncident.serviceId
      )
    : [];

  const handleTransition = async (action: () => Promise<IncidentView>) => {
    setError(null);
    try {
      const updated = await action();
      onIncidentUpdated(updated);
      onRefreshOps();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Transition rejected');
    }
  };

  const handleCreateIncident = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    try {
      const created = await api.createIncident(token, {
        serviceId: incServiceId || null,
        title: incTitle.trim(),
        description: incDesc.trim() || undefined,
        severity: incSeverity,
      });
      onIncidentUpdated(created);
      onSelectIncident(created.id);
      setIncTitle('');
      setIncDesc('');
      setShowCreateForm(false);
      onRefreshOps();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create incident');
    }
  };

  const handleAddNote = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedIncident || !noteText.trim()) return;
    setError(null);
    const bodyText = noteText.trim();
    const clientMsgId = crypto.randomUUID();
    try {
      if (wsConnected && onSendStompNote && onSendStompNote(selectedIncident.id, bodyText, clientMsgId)) {
        setNoteText('');
        return;
      }
      const ev = await api.addInvestigationNote(token, selectedIncident.id, bodyText, clientMsgId);
      setNoteText('');
      onEventAppended(ev);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save investigation note');
    }
  };

  const handleSendChat = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedIncident || !chatText.trim()) return;
    setError(null);
    const bodyText = chatText.trim();
    const clientMsgId = crypto.randomUUID();
    try {
      if (wsConnected && onSendStompChat && onSendStompChat(selectedIncident.id, bodyText, clientMsgId)) {
        setChatText('');
        return;
      }
      const ev = await api.sendIncidentChat(token, selectedIncident.id, bodyText, clientMsgId);
      setChatText('');
      onEventAppended(ev);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to send message');
    }
  };

  const handleSaveSharedNotes = async () => {
    if (!selectedIncident) return;
    setError(null);
    setSavingSharedNotes(true);
    try {
      const updated = await api.updateSharedNotes(token, selectedIncident.id, {
        content: sharedDraft,
        expectedVersion: sharedNotes?.version ?? -1,
        clientMessageId: crypto.randomUUID(),
      });
      onSharedNotesUpdated?.(updated);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save shared notes');
    } finally {
      setSavingSharedNotes(false);
    }
  };

  return (
    <section className={viewMode === 'split' ? 'workspace-grid' : ''}>
      {viewMode === 'split' && (
      <div className="card">
        <div className="card-header">
          <h2 className="card-title">
            <BellRing size={17} /> Incident Queue ({filteredIncidents.length})
          </h2>
          {canMutate && (
            <button
              type="button"
              className="btn btn-sm"
              onClick={() => setShowCreateForm((v) => !v)}
            >
              <Plus size={14} /> Declare Incident
            </button>
          )}
        </div>

        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 12 }}>
          <select
            className="select"
            style={{ width: 'auto', padding: '5px 10px' }}
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as IncidentStatus | 'ALL')}
          >
            <option value="ALL">All Statuses</option>
            <option value="OPEN">OPEN</option>
            <option value="ACKNOWLEDGED">ACKNOWLEDGED</option>
            <option value="INVESTIGATING">INVESTIGATING</option>
            <option value="RESOLVED">RESOLVED</option>
          </select>

          <select
            className="select"
            style={{ width: 'auto', padding: '5px 10px' }}
            value={severityFilter}
            onChange={(e) => setSeverityFilter(e.target.value as IncidentSeverity | 'ALL')}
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
            <Search size={13} style={{ position: 'absolute', left: 10, top: 10, color: '#8c8e99' }} />
            <input
              className="input"
              style={{ paddingLeft: 28 }}
              placeholder="Search title, service, group..."
              value={searchText}
              onChange={(e) => setSearchText(e.target.value)}
            />
          </div>
        </div>

        {error && <div className="error-banner" style={{ marginBottom: 12 }}>{error}</div>}

        {showCreateForm && (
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
              onChange={(e) => setIncSeverity(e.target.value as IncidentSeverity)}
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
          {pagedIncidents.length === 0 ? (
            <div className="muted">
              No incidents match the selected filters. Inject a ShopFlow fault or send an Alertmanager webhook to trigger automatic incident creation.
            </div>
          ) : (
            pagedIncidents.map((inc) => (
              <div
                key={inc.id}
                className={`item-card ${selectedIncident?.id === inc.id ? 'selected' : ''}`}
                onClick={() => onSelectIncident(inc.id)}
              >
                <div className="row-between" style={{ marginBottom: 6 }}>
                  <div style={{ display: 'flex', gap: 6, alignItems: 'center', flexWrap: 'wrap' }}>
                    <span className={`badge sev-${inc.severity}`}>{inc.severity}</span>
                    <span className={`badge stat-${inc.status}`}>{inc.status}</span>
                    {inc.escalated && <span className="badge sev-HIGH">ESCALATED</span>}
                    {inc.slaBreached && <span className="badge sev-CRITICAL">SLA BREACHED</span>}
                    {inc.alertCount > 1 && (
                      <span className="pill">{inc.alertCount} grouped alerts</span>
                    )}
                    {inc.reopenedCount > 0 && (
                      <span className="pill">reopened ×{inc.reopenedCount}</span>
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

        <div className="row-between" style={{ marginTop: 12 }}>
          <span className="muted" style={{ fontSize: '0.78rem' }}>
            Page {safeListPage + 1} of {totalListPages} ({filteredIncidents.length} total)
          </span>
          <div style={{ display: 'flex', gap: 6 }}>
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              disabled={safeListPage <= 0}
              onClick={() => setListPage((p) => Math.max(0, p - 1))}
            >
              Prev
            </button>
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              disabled={safeListPage + 1 >= totalListPages}
              onClick={() => setListPage((p) => Math.min(totalListPages - 1, p + 1))}
            >
              Next
            </button>
          </div>
        </div>
      </div>
      )}

      <div className="card">
        {viewMode !== 'split' && (
          <div className="row-between" style={{ marginBottom: 12, flexWrap: 'wrap', gap: 8 }}>
            <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
              <select
                className="select"
                style={{ width: 'auto', minWidth: 240 }}
                aria-label="Select active incident"
                value={selectedIncident?.id ?? ''}
                onChange={(e) => e.target.value && onSelectIncident(e.target.value)}
              >
                {incidents.length === 0 && <option value="">No incidents available</option>}
                {incidents.map((i) => (
                  <option key={i.id} value={i.id}>
                    [{i.severity}] {i.title} ({i.status})
                  </option>
                ))}
              </select>
            </div>
            {onOpenMode && (
              <div style={{ display: 'flex', gap: 6 }}>
                <button
                  type="button"
                  className="btn btn-secondary btn-sm"
                  onClick={() => onOpenMode('incidents')}
                >
                  Incident Queue
                </button>
                <button
                  type="button"
                  className={`btn btn-sm ${viewMode === 'details' ? '' : 'btn-secondary'}`}
                  onClick={() => onOpenMode('incident-details')}
                >
                  Details &amp; SLA
                </button>
                <button
                  type="button"
                  className={`btn btn-sm ${viewMode === 'room' ? '' : 'btn-secondary'}`}
                  onClick={() => onOpenMode('incident-room')}
                >
                  Live Room
                </button>
              </div>
            )}
          </div>
        )}
        {!selectedIncident ? (
          <div className="muted">Select an incident to inspect SLA timers, correlated alerts, timeline, and war-room chat.</div>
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
                  <span className="pill">Source: {selectedIncident.source}</span>
                  {selectedIncident.reopenedCount > 0 && (
                    <span className="pill">Reopened ×{selectedIncident.reopenedCount}</span>
                  )}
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
                        void handleTransition(() =>
                          api.acknowledgeIncident(token, selectedIncident.id)
                        )
                      }
                    >
                      Acknowledge
                    </button>
                  )}
                  {(selectedIncident.status === 'OPEN' ||
                    selectedIncident.status === 'ACKNOWLEDGED') && (
                    <button
                      type="button"
                      className="btn btn-secondary btn-sm"
                      onClick={() =>
                        void handleTransition(() =>
                          api.investigateIncident(token, selectedIncident.id)
                        )
                      }
                    >
                      Start Investigation
                    </button>
                  )}
                  {selectedIncident.status !== 'RESOLVED' && (
                    <>
                      {onOpenRemediation && selectedIncident.serviceId && (
                        <button
                          type="button"
                          className="btn btn-secondary btn-sm"
                          onClick={() => onOpenRemediation(selectedIncident.id)}
                        >
                          <Wrench size={13} /> Safe Remediation
                        </button>
                      )}
                      <button
                        type="button"
                        className="btn btn-success btn-sm"
                        onClick={() =>
                          void handleTransition(() =>
                            api.resolveIncident(token, selectedIncident.id)
                          )
                        }
                      >
                        <CheckCircle2 size={14} /> Resolve
                      </button>
                    </>
                  )}
                  {selectedIncident.status === 'RESOLVED' && (
                    <>
                      {onGenerateRegressionScenario && selectedIncident.serviceId && (
                        <button
                          type="button"
                          className="btn btn-sm"
                          onClick={() => void onGenerateRegressionScenario(selectedIncident.id)}
                        >
                          <FlaskConical size={13} /> Generate Regression Scenario
                        </button>
                      )}
                      <button
                        type="button"
                        className="btn btn-danger btn-sm"
                        onClick={() => setShowReopenBox((v) => !v)}
                      >
                        <RotateCcw size={13} /> Reopen
                      </button>
                    </>
                  )}
                </div>
              )}
            </div>

            {showReopenBox && selectedIncident.status === 'RESOLVED' && (
              <form
                className="inline-form"
                onSubmit={(e) => {
                  e.preventDefault();
                  void handleTransition(() =>
                    api.reopenIncident(token, selectedIncident.id, reopenReason.trim() || undefined)
                  ).then(() => {
                    setReopenReason('');
                    setShowReopenBox(false);
                  });
                }}
              >
                <input
                  className="input"
                  placeholder="Reason for reopening..."
                  value={reopenReason}
                  onChange={(e) => setReopenReason(e.target.value)}
                />
                <button className="btn btn-danger btn-sm" type="submit">
                  Confirm Reopen
                </button>
              </form>
            )}

            {selectedIncident.description && (
              <p className="muted" style={{ marginTop: 0 }}>
                {selectedIncident.description}
              </p>
            )}

            {/* Live Incident Room Participants */}
            <div
              style={{
                padding: '8px 12px',
                borderRadius: 10,
                background: 'var(--panel-inner)',
                border: '1px solid var(--border)',
                marginBottom: 12,
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 8,
                flexWrap: 'wrap',
              }}
            >
              <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
                <span className={`pill ${wsConnected ? 'pill-live' : 'pill-offline'}`}>
                  {wsConnected ? 'ROOM LIVE' : 'RECONNECTING'}
                </span>
                <span className="muted" style={{ fontSize: '0.8rem', fontWeight: 600 }}>
                  Active Responders in Room ({roomParticipants.length}):
                </span>
                {roomParticipants.length === 0 ? (
                  <span className="muted" style={{ fontSize: '0.78rem' }}>
                    Waiting for live participants...
                  </span>
                ) : (
                  roomParticipants.map((p) => (
                    <span key={p.sessionId} className="badge health-HEALTHY" style={{ fontSize: '0.74rem' }}>
                      {p.fullName} ({p.role})
                    </span>
                  ))
                )}
              </div>
            </div>

            {/* SLA Timers & Escalation Indicators */}
            {(() => {
              const ackSla = formatSlaCountdown(
                selectedIncident.ackDueAt,
                selectedIncident.acknowledgedAt,
                selectedIncident.status,
                nowMs
              );
              const resSla = formatSlaCountdown(
                selectedIncident.resolveDueAt,
                selectedIncident.resolvedAt,
                selectedIncident.status,
                nowMs
              );
              return (
                <div
                  style={{
                    padding: 12,
                    borderRadius: 12,
                    background: 'var(--panel-inner)',
                    border: '1px solid var(--border)',
                    marginBottom: 12,
                    display: 'grid',
                    gridTemplateColumns: 'repeat(auto-fit, minmax(170px, 1fr))',
                    gap: 10,
                  }}
                >
                  <div>
                    <div className="muted" style={{ fontSize: '0.75rem' }}>
                      <Clock size={12} style={{ verticalAlign: 'middle' }} /> ACK SLA
                    </div>
                    <div
                      style={{
                        fontWeight: 600,
                        fontSize: '0.86rem',
                        color:
                          ackSla.tone === 'breach'
                            ? '#ff7aa8'
                            : ackSla.tone === 'warn'
                            ? '#fde047'
                            : '#86efac',
                      }}
                    >
                      {ackSla.label}
                    </div>
                  </div>
                  <div>
                    <div className="muted" style={{ fontSize: '0.75rem' }}>
                      <Clock size={12} style={{ verticalAlign: 'middle' }} /> Resolution SLA
                    </div>
                    <div
                      style={{
                        fontWeight: 600,
                        fontSize: '0.86rem',
                        color:
                          selectedIncident.slaBreached || resSla.tone === 'breach'
                            ? '#ff7aa8'
                            : resSla.tone === 'warn'
                            ? '#fde047'
                            : '#86efac',
                      }}
                    >
                      {selectedIncident.slaBreached ? 'BREACHED · ' : ''}
                      {resSla.label}
                    </div>
                  </div>
                  <div>
                    <div className="muted" style={{ fontSize: '0.75rem' }}>
                      <ShieldAlert size={12} style={{ verticalAlign: 'middle' }} /> Escalation Status
                    </div>
                    <div style={{ fontWeight: 600, fontSize: '0.86rem' }}>
                      {selectedIncident.escalated ? (
                        <span style={{ color: '#fde047' }}>ESCALATED</span>
                      ) : (
                        <span className="muted">Within SLA Policy</span>
                      )}
                    </div>
                  </div>
                </div>
              );
            })()}

            {canMutate && (
              <div className="row-between" style={{ marginBottom: 12 }}>
                <span className="muted">Responder Assignment</span>
                <select
                  className="select"
                  style={{ maxWidth: 260 }}
                  value={selectedIncident.assignedToId ?? ''}
                  onChange={(e) => {
                    if (e.target.value) {
                      void handleTransition(() =>
                        api.assignIncident(token, selectedIncident.id, e.target.value)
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

            {correlatedAlerts.length > 0 && (
              <div style={{ marginBottom: 12 }}>
                <div className="muted" style={{ fontWeight: 600, marginBottom: 6 }}>
                  <AlertCircle size={13} style={{ verticalAlign: 'text-bottom' }} /> Grouped &amp; Correlated Alerts ({correlatedAlerts.length})
                </div>
                <div className="list">
                  {correlatedAlerts.slice(0, 5).map((al) => (
                    <div key={al.id} className="event-row row-between">
                      <span>
                        <span className={`badge sev-${al.severity}`}>{al.severity}</span>{' '}
                        <strong>{al.alertName}</strong>{' '}
                        <span className="pill">{al.source}</span>
                      </span>
                      <span className="muted mono" style={{ fontSize: '0.76rem' }}>
                        {al.status} · {formatTime(al.receivedAt)}
                      </span>
                    </div>
                  ))}
                </div>
              </div>
            )}

            {incidentNotifications.length > 0 && (
              <div style={{ marginBottom: 12 }}>
                <div className="muted" style={{ fontWeight: 600, marginBottom: 6 }}>
                  <Bell size={13} style={{ verticalAlign: 'text-bottom' }} /> Dispatched Notifications ({incidentNotifications.length})
                </div>
                <div className="list">
                  {incidentNotifications.slice(0, 4).map((n) => (
                    <div key={n.id} className="event-row row-between">
                      <span>
                        <span className={`badge ${n.status === 'SENT' ? 'health-HEALTHY' : 'health-DOWN'}`}>
                          {n.status}
                        </span>{' '}
                        <strong>{n.channel}</strong> · <span className="muted">{n.detail}</span>
                      </span>
                      <span className="muted">{formatTime(n.createdAt)}</span>
                    </div>
                  ))}
                </div>
              </div>
            )}

            {selectedCommits.length > 0 && (
              <div style={{ marginBottom: 12 }}>
                <div className="muted" style={{ fontWeight: 600, marginBottom: 6 }}>
                  <GitCommit size={13} style={{ verticalAlign: 'text-bottom' }} /> Recent GitHub Activity ({selectedIncident.serviceName})
                </div>
                <div className="list">
                  {selectedCommits.slice(0, 3).map((gh) => (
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

            {selectedRunbooks.length > 0 && (
              <div style={{ marginBottom: 12 }}>
                <div className="muted" style={{ fontWeight: 600, marginBottom: 6 }}>
                  <BookOpen size={13} style={{ verticalAlign: 'text-bottom' }} /> Applicable Runbooks
                </div>
                <div className="list">
                  {selectedRunbooks.slice(0, 2).map((rb) => (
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
                          onClick={() => api.executeRunbook(token, rb.id, selectedIncident.id)}
                        >
                          <Play size={12} /> {rb.actionLabel || 'Run Runbook'}
                        </button>
                      )}
                    </div>
                  ))}
                </div>
              </div>
            )}

            <IncidentIntelligenceCard
              token={token}
              incidentId={selectedIncident.id}
              canMutate={canMutate}
              compact
              onExecuteRunbook={async (runbookId) => {
                await api.executeRunbook(token, runbookId, selectedIncident.id);
                onRefreshOps();
              }}
            />

            <div
              style={{
                padding: 12,
                borderRadius: 12,
                background: 'var(--panel-inner)',
                border: '1px solid var(--border)',
                marginBottom: 12,
              }}
            >
              <div className="row-between" style={{ marginBottom: 6 }}>
                <div style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                  <StickyNote size={14} />
                  <strong style={{ fontSize: '0.86rem' }}>Shared Investigation Notes</strong>
                  <span className="badge">
                    {sharedNotes && sharedNotes.version >= 0 ? `v${sharedNotes.version + 1}` : 'draft'}
                  </span>
                </div>
                {sharedNotes?.updatedByName && (
                  <span className="muted" style={{ fontSize: '0.75rem' }}>
                    Last edited by {sharedNotes.updatedByName} at {formatTime(sharedNotes.updatedAt)}
                  </span>
                )}
              </div>
              <textarea
                className="input"
                rows={3}
                readOnly={!canMutate}
                placeholder="Shared investigation summary, hypotheses, and rollback checklist..."
                value={sharedDraft}
                onChange={(e) => setSharedDraft(e.target.value)}
                style={{ width: '100%', resize: 'vertical', marginBottom: canMutate ? 8 : 0 }}
              />
              {canMutate && (
                <div className="row-between">
                  <span className="muted" style={{ fontSize: '0.74rem' }}>
                    Optimistic version lock prevents overwriting concurrent edits.
                  </span>
                  <button
                    type="button"
                    className="btn btn-sm"
                    disabled={savingSharedNotes}
                    onClick={() => void handleSaveSharedNotes()}
                  >
                    {savingSharedNotes ? 'Saving...' : 'Save Shared Notes'}
                  </button>
                </div>
              )}
            </div>

            <h3 style={{ fontSize: '0.9rem', marginBottom: 8 }}>
              <MessageSquare size={15} style={{ verticalAlign: 'text-bottom' }} />{' '}
              Audit Timeline, Notes &amp; Live Chat
            </h3>

            <IncidentReplay
              events={incidentEvents}
              onVisibleCountChange={setReplayVisibleCount}
            />

            <div className="timeline">
              {visibleEvents.map((ev) => (
                <div
                  key={ev.id}
                  className={`event-row ${ev.eventType === 'CHAT_MESSAGE' ? 'chat' : ''}`}
                >
                  <div className="row-between" style={{ marginBottom: 4 }}>
                    <span style={{ fontWeight: 600, fontSize: '0.84rem' }}>
                      {ev.actorName} <span className="muted">· {ev.eventType}</span>
                    </span>
                    <span className="muted">{formatTime(ev.createdAt)}</span>
                  </div>
                  <div style={{ fontSize: '0.9rem' }}>{ev.message}</div>
                </div>
              ))}
            </div>

            {canMutate && (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 8, marginTop: 12 }}>
                <form onSubmit={handleAddNote} style={{ display: 'flex', gap: 8 }}>
                  <input
                    className="input"
                    placeholder="Record investigation note (persisted to timeline & audit)..."
                    value={noteText}
                    onChange={(e) => setNoteText(e.target.value)}
                  />
                  <button className="btn btn-secondary" type="submit">
                    <StickyNote size={14} /> Add Note
                  </button>
                </form>

                <form onSubmit={handleSendChat} style={{ display: 'flex', gap: 8 }}>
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
              </div>
            )}
          </>
        )}
      </div>
    </section>
  );
};
