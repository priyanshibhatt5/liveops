import React, { useMemo, useState } from 'react';
import {
  ArrowUpRight,
  BookOpen,
  CalendarClock,
  FileText,
  PieChart,
  Server,
  Sparkles,
  Zap,
} from 'lucide-react';
import type {
  AnalyticsView,
  IncidentView,
  OutboxEventView,
  ReliabilityAnalyticsView,
  RunbookView,
  ServiceView,
  UserView,
  WorkspaceTab,
} from '../types';

interface OverviewBentoProps {
  user: UserView;
  incidents: IncidentView[];
  services: ServiceView[];
  analytics: AnalyticsView | null;
  reliabilityAnalytics: ReliabilityAnalyticsView | null;
  loadingAnalytics?: boolean;
  members: UserView[];
  outboxEvents: OutboxEventView[];
  runbooks: RunbookView[];
  onNavigate: (tab: WorkspaceTab) => void;
  onSelectIncident: (incidentId: string) => void;
  onQuickDeclare: (title: string) => void;
}

function getInitials(name: string): string {
  return name
    .split(/\s+/)
    .slice(0, 2)
    .map((p) => p[0]?.toUpperCase() ?? '')
    .join('');
}

function relativeTime(iso: string): string {
  const diffSec = Math.max(0, Math.floor((Date.now() - new Date(iso).getTime()) / 1000));
  if (diffSec < 60) return `${diffSec}s`;
  const mins = Math.floor(diffSec / 60);
  if (mins < 60) return `${mins}m`;
  const hrs = Math.floor(mins / 60);
  return `${hrs}h ${mins % 60}m`;
}

export const OverviewBento: React.FC<OverviewBentoProps> = ({
  user,
  incidents,
  services,
  analytics,
  reliabilityAnalytics,
  loadingAnalytics = false,
  members,
  outboxEvents,
  runbooks,
  onNavigate,
  onSelectIncident,
  onQuickDeclare,
}) => {
  const [timeframe, setTimeframe] = useState<'30d' | '14d' | '1w'>('30d');
  const [incSort, setIncSort] = useState<'newest' | 'severity'>('newest');
  const [incFilter, setIncFilter] = useState<'ALL' | 'OPEN' | 'ACKNOWLEDGED'>('ALL');
  const [assistantInput, setAssistantInput] = useState('');

  const firstName = user.fullName.split(' ')[0] || user.fullName;

  const stats = useMemo(() => {
    const open = incidents.filter((i) => i.status === 'OPEN').length;
    const acked = incidents.filter(
      (i) => i.status === 'ACKNOWLEDGED' || i.status === 'INVESTIGATING'
    ).length;
    const resolved = incidents.filter((i) => i.status === 'RESOLVED').length;
    const critical = incidents.filter(
      (i) => i.status !== 'RESOLVED' && i.severity === 'CRITICAL'
    ).length;
    const total = Math.max(1, incidents.length);
    const healthyPct =
      services.length === 0
        ? 100
        : Math.round(
            (services.filter((s) => s.currentStatus === 'HEALTHY').length * 100) /
              services.length
          );
    const slaPct = Math.round(analytics?.slaCompliancePercent ?? 100);
    const totalAlerts = analytics?.totalAlertsIngested ?? incidents.length;
    const dedupPct =
      totalAlerts === 0
        ? 0
        : Math.min(
            100,
            Math.round(((analytics?.deduplicatedAlertsSaved ?? 0) * 100) / totalAlerts)
          );
    const outboxPublished = outboxEvents.filter((e) => e.status === 'PUBLISHED').length;
    const outboxPct =
      outboxEvents.length === 0
        ? 100
        : Math.round((outboxPublished * 100) / outboxEvents.length);

    const openPct = incidents.length === 0 ? 0 : Math.round((open * 100) / total);
    const ackPct = incidents.length === 0 ? 0 : Math.round((acked * 100) / total);
    const resPct = incidents.length === 0 ? 0 : Math.max(0, 100 - openPct - ackPct);

    return {
      open,
      acked,
      resolved,
      critical,
      healthyPct,
      slaPct,
      dedupPct,
      outboxPct,
      openPct,
      ackPct,
      resPct,
      totalAlerts,
    };
  }, [incidents, services, analytics, outboxEvents]);

  const activeIncidents = useMemo(() => {
    const base = incidents.filter((i) =>
      incFilter === 'ALL' ? i.status !== 'RESOLVED' : i.status === incFilter
    );
    const list = base.length > 0 ? base : incidents;
    if (incSort === 'severity') {
      const rank = { CRITICAL: 4, HIGH: 3, MEDIUM: 2, LOW: 1 };
      return [...list].sort((a, b) => rank[b.severity] - rank[a.severity]).slice(0, 2);
    }
    return [...list]
      .sort((a, b) => new Date(b.updatedAt).getTime() - new Date(a.updatedAt).getTime())
      .slice(0, 2);
  }, [incidents, incFilter, incSort]);

  const handleAssistantSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const trimmed = assistantInput.trim();
    if (!trimmed) return;
    onQuickDeclare(trimmed);
    setAssistantInput('');
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 18 }}>
      {/* Hero Greeting + Capsule Bars + Big Thin KPI Counters */}
      <section className="hero-row">
        <div>
          <h1 className="hero-title">
            Welcome in, <span>{firstName}</span>
          </h1>
          <div className="capsule-strip">
            <div className="capsule-item">
              <span className="capsule-label">Healthy services</span>
              <div className="capsule-pill capsule-pink">{stats.healthyPct}%</div>
            </div>
            <div className="capsule-item">
              <span className="capsule-label">SLA compliance</span>
              <div className="capsule-pill capsule-white">{stats.slaPct}%</div>
            </div>
            <div className="capsule-item">
              <span className="capsule-label">Alerts collapsed</span>
              <div className="capsule-pill capsule-slate">{stats.dedupPct}%</div>
            </div>
            <div className="capsule-item">
              <span className="capsule-label">Outbox synced</span>
              <div className="capsule-pill capsule-striped">{stats.outboxPct}%</div>
            </div>
          </div>
        </div>

        <div className="hero-metrics">
          <div className="hero-stat">
            <div className="hero-stat-top">
              <span className="trend-dot up">{stats.critical}</span>
              <span className="hero-stat-num">{stats.open + stats.acked}</span>
            </div>
            <span className="hero-stat-label">Active issues</span>
          </div>
          <div className="hero-stat">
            <div className="hero-stat-top">
              <span className="trend-dot up">{services.length}</span>
              <span className="hero-stat-num">{stats.healthyPct}%</span>
            </div>
            <span className="hero-stat-label">Service uptime</span>
          </div>
          <div className="hero-stat">
            <div className="hero-stat-top">
              <span className="trend-dot down">{stats.open}</span>
              <span className="hero-stat-num">{stats.totalAlerts}</span>
            </div>
            <span className="hero-stat-label">Total alerts</span>
          </div>
        </div>
      </section>

      {/* Top Bento Row: Summary + Frequency Chart + Blue Hero Card */}
      <section className="bento-top">
        <div className="bento-card">
          <div className="summary-chart-grid">
            <div>
              <h3 style={{ margin: '0 0 14px', fontSize: '0.96rem', fontWeight: 500 }}>
                Summary
              </h3>
              <div className="summary-pill-row">
                <span style={{ display: 'flex', alignItems: 'center', gap: 9, fontSize: '0.88rem' }}>
                  <span style={{ width: 8, height: 8, borderRadius: 99, background: '#4f5dff' }} />
                  Triage (Open)
                </span>
                <span className="summary-count-badge">{stats.open}</span>
              </div>
              <div className="summary-pill-row">
                <span style={{ display: 'flex', alignItems: 'center', gap: 9, fontSize: '0.88rem' }}>
                  <span style={{ width: 8, height: 8, borderRadius: 99, background: '#22c55e' }} />
                  Resolved
                </span>
                <span className="summary-count-badge">{stats.resolved}</span>
              </div>
              <div className="summary-pill-row">
                <span style={{ display: 'flex', alignItems: 'center', gap: 9, fontSize: '0.88rem' }}>
                  <span style={{ width: 8, height: 8, borderRadius: 99, background: '#ec2770' }} />
                  Investigating
                </span>
                <span className="summary-count-badge">{stats.acked}</span>
              </div>

              <div
                className="muted"
                style={{ display: 'flex', gap: 8, alignItems: 'flex-start', marginTop: 14, fontSize: '0.75rem' }}
              >
                <PieChart size={16} style={{ flexShrink: 0, marginTop: 2 }} />
                <span>
                  Real telemetry, alert dedup &amp; outbox delivery synced live.
                </span>
              </div>
            </div>

            <div>
              <div className="row-between" style={{ marginBottom: 10 }}>
                <h3 style={{ margin: 0, fontSize: '0.96rem', fontWeight: 500 }}>
                  Incident frequency
                </h3>
                <div className="tabs" style={{ margin: 0, padding: 3 }}>
                  {(
                    [
                      ['30d', '30 days'],
                      ['14d', '14 days'],
                      ['1w', '7 days'],
                    ] as const
                  ).map(([key, label]) => (
                    <button
                      key={key}
                      type="button"
                      className={`tab-btn ${timeframe === key ? 'active' : ''}`}
                      style={{ padding: '4px 12px', fontSize: '0.76rem' }}
                      onClick={() => setTimeframe(key)}
                    >
                      {label}
                    </button>
                  ))}
                </div>
              </div>

              {(() => {
                const fullSeries = reliabilityAnalytics?.incidentFrequency ?? [];
                const sliceCount = timeframe === '1w' ? 7 : timeframe === '14d' ? 14 : 30;
                const visibleSeries = fullSeries.slice(-Math.max(1, sliceCount));
                const anyIncidents = visibleSeries.some((p) => p.total > 0);
                const maxVal = Math.max(1, ...visibleSeries.map((p) => p.total));

                if (loadingAnalytics && fullSeries.length === 0) {
                  return (
                    <div className="empty-box" style={{ height: 195, display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
                      Loading real-time incident series...
                    </div>
                  );
                }

                if (!anyIncidents) {
                  return (
                    <div className="empty-box" style={{ height: 195, display: 'flex', alignItems: 'center', justifyContent: 'center', textAlign: 'center', padding: 16 }}>
                      No incidents recorded in this {timeframe === '1w' ? '7-day' : timeframe === '14d' ? '14-day' : '30-day'} window. Real incidents and alerts will chart here automatically.
                    </div>
                  );
                }

                return (
                  <div style={{ position: 'relative', height: 195 }}>
                    <svg viewBox="0 0 600 185" style={{ width: '100%', height: '100%' }}>
                      {[0, 0.5, 1].map((frac, idx) => {
                        const y = 26 + frac * 114;
                        const labelVal = Math.round(maxVal * (1 - frac));
                        return (
                          <g key={idx}>
                            <line
                              x1="34"
                              y1={y}
                              x2="586"
                              y2={y}
                              stroke="rgba(255,255,255,0.06)"
                              strokeDasharray="3 4"
                            />
                            <text x="6" y={y + 4} fill="#6b6d78" fontSize="10">
                              {labelVal}
                            </text>
                          </g>
                        );
                      })}

                      {(() => {
                        const pts = visibleSeries.map((p, idx) => {
                          const x =
                            visibleSeries.length === 1
                              ? 310
                              : 40 + (idx / (visibleSeries.length - 1)) * 540;
                          const yTot = 140 - (p.total / maxVal) * 114;
                          const yRes = 140 - (p.resolved / maxVal) * 114;
                          return { x, yTot, yRes, p };
                        });
                        const totLine = pts.map((pt) => `${pt.x.toFixed(1)},${pt.yTot.toFixed(1)}`).join(' ');
                        const resLine = pts.map((pt) => `${pt.x.toFixed(1)},${pt.yRes.toFixed(1)}`).join(' ');
                        return (
                          <>
                            <polyline fill="none" stroke="#4f5dff" strokeWidth="2.4" points={totLine} />
                            <polyline fill="none" stroke="#ec2770" strokeWidth="2.0" strokeDasharray="4 3" points={resLine} />
                            {pts.map((pt, idx) => (
                              <g key={pt.p.date}>
                                {pt.p.total > 0 && (
                                  <circle cx={pt.x} cy={pt.yTot} r="4" fill="#9aa5ff" stroke="#ffffff" strokeWidth="1.5">
                                    <title>{`${pt.p.date}: ${pt.p.total} incident(s), ${pt.p.resolved} resolved`}</title>
                                  </circle>
                                )}
                                {(idx === 0 || idx === pts.length - 1 || idx % Math.max(1, Math.floor(pts.length / 5)) === 0) && (
                                  <text x={pt.x} y="172" fill="#7e808c" fontSize="9.5" textAnchor="middle">
                                    {pt.p.date.slice(5)}
                                  </text>
                                )}
                              </g>
                            ))}
                          </>
                        );
                      })()}
                    </svg>
                    <div className="chart-legend" style={{ marginTop: -8 }}>
                      <span><i style={{ background: '#4f5dff' }} /> Total Incidents</span>
                      <span><i style={{ background: '#ec2770' }} /> Resolved</span>
                    </div>
                  </div>
                );
              })()}
            </div>
          </div>
        </div>

        {/* Vivid Blue Card matching "Vulnerability" in image 1 */}
        <div className="blue-hero-card">
          <div>
            <div className="row-between" style={{ marginBottom: 10 }}>
              <span style={{ fontSize: '1.05rem', fontWeight: 600 }}>SLA &amp; Posture</span>
              <button
                type="button"
                className="blue-arrow-btn"
                title="Open SLA & Topology"
                onClick={() => onNavigate('topology')}
              >
                <ArrowUpRight size={16} />
              </button>
            </div>
            <p style={{ margin: 0, fontSize: '0.8rem', lineHeight: 1.45, color: 'rgba(255,255,255,0.88)' }}>
              Automated outbox delivery, HMAC-verified GitHub alerts &amp; SLA escalation active.
            </p>
          </div>

          <div className="tilted-stack">
            <div
              className="tilted-white-card"
              onClick={() => onNavigate('org-settings')}
            >
              <span>Priority (Critical)</span>
              <span className="tilted-badge">{stats.critical}</span>
            </div>
            <div
              className="tilted-white-card second"
              onClick={() => onNavigate('runbooks')}
            >
              <span>Runbooks</span>
              <span className="tilted-badge">{runbooks.length}</span>
            </div>
          </div>
        </div>
      </section>

      {/* Bottom Bento Row: Active Incidents + Bubble Statistics + Quick Ops Assistant */}
      <section className="bento-bottom">
        {/* Active Incidents */}
        <div className="bento-card">
          <div className="row-between" style={{ marginBottom: 14 }}>
            <h3 style={{ margin: 0, fontSize: '0.98rem', fontWeight: 500 }}>
              Active incidents
            </h3>
            <div style={{ display: 'flex', gap: 8 }}>
              <select
                className="select"
                style={{ width: 'auto', padding: '5px 12px', borderRadius: 999, fontSize: '0.78rem' }}
                value={incSort}
                onChange={(e) => setIncSort(e.target.value as 'newest' | 'severity')}
              >
                <option value="newest">Newest</option>
                <option value="severity">Severity</option>
              </select>
              <select
                className="select"
                style={{ width: 'auto', padding: '5px 12px', borderRadius: 999, fontSize: '0.78rem' }}
                value={incFilter}
                onChange={(e) =>
                  setIncFilter(e.target.value as 'ALL' | 'OPEN' | 'ACKNOWLEDGED')
                }
              >
                <option value="ALL">All</option>
                <option value="OPEN">Open</option>
                <option value="ACKNOWLEDGED">Investigating</option>
              </select>
            </div>
          </div>

          {activeIncidents.length === 0 ? (
            <div className="muted" style={{ padding: '22px 0' }}>
              No incidents recorded yet. Use <strong>Declare Incident</strong> or simulate an alert from Services.
            </div>
          ) : (
            <div className="mini-incident-grid">
              {activeIncidents.map((inc) => {
                const assignee =
                  members.find((m) => m.id === inc.assignedToId) ?? members[0];
                const statusLabel =
                  inc.status === 'RESOLVED'
                    ? 'Fixed'
                    : inc.status === 'ACKNOWLEDGED'
                    ? 'Investigating'
                    : 'Triage';
                const pillStyle =
                  inc.status === 'RESOLVED'
                    ? { background: '#ffffff', color: '#121216' }
                    : inc.status === 'ACKNOWLEDGED'
                    ? { background: '#ec2770', color: '#ffffff' }
                    : { background: '#1b73f3', color: '#ffffff' };

                return (
                  <div
                    key={inc.id}
                    className="mini-incident-card"
                    onClick={() => {
                      onSelectIncident(inc.id);
                      onNavigate('incidents');
                    }}
                  >
                    <div>
                      <div className="row-between" style={{ marginBottom: 10 }}>
                        <span
                          className="badge"
                          style={{ ...pillStyle, padding: '4px 12px', textTransform: 'none' }}
                        >
                          {statusLabel}
                        </span>
                        <div style={{ textAlign: 'right' }}>
                          <div className="mono" style={{ fontSize: '0.72rem', color: '#c4c6d0' }}>
                            INC-{inc.id.slice(0, 4).toUpperCase()}
                          </div>
                          <div className="muted" style={{ fontSize: '0.7rem' }}>
                            {relativeTime(inc.createdAt)}
                          </div>
                        </div>
                      </div>
                      <div style={{ fontSize: '0.86rem', lineHeight: 1.4, fontWeight: 500 }}>
                        {inc.title}
                      </div>
                    </div>

                    <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                      <div className="avatar-circle" style={{ width: 32, height: 32, fontSize: '0.72rem' }}>
                        {getInitials(inc.assignedToName || assignee?.fullName || 'LO')}
                      </div>
                      <div style={{ overflow: 'hidden' }}>
                        <div style={{ fontSize: '0.8rem', fontWeight: 600 }}>
                          {inc.assignedToName || assignee?.fullName || 'Unassigned'}
                        </div>
                        <div
                          className="muted"
                          style={{ fontSize: '0.72rem', textOverflow: 'ellipsis', overflow: 'hidden' }}
                        >
                          {assignee?.email || inc.source}
                        </div>
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>

        {/* Overlapping Bubble Statistics Card */}
        <div className="bento-card">
          <div className="row-between">
            <h3 style={{ margin: 0, fontSize: '0.98rem', fontWeight: 500 }}>Statistics</h3>
            <button
              type="button"
              className="icon-circle-btn"
              style={{ width: 32, height: 32 }}
              onClick={() => onNavigate('analytics')}
              title="Open Analytics & Outbox"
            >
              <ArrowUpRight size={15} />
            </button>
          </div>

          <div className="bubble-stage">
            <div
              className="bubble-circle"
              style={{
                width: 118,
                height: 118,
                left: 16,
                top: 38,
                background: '#ec2770',
                zIndex: 2,
              }}
            >
              <span style={{ fontSize: '1.55rem', fontWeight: 300 }}>{stats.ackPct}%</span>
              <span style={{ fontSize: '0.68rem', opacity: 0.9 }}>Investigating</span>
            </div>

            <div
              className="bubble-circle"
              style={{
                width: 82,
                height: 82,
                left: 112,
                top: 8,
                background: '#3d3f4a',
                zIndex: 1,
              }}
            >
              <span style={{ fontSize: '1.05rem', fontWeight: 400 }}>{stats.resPct}%</span>
              <span style={{ fontSize: '0.66rem', color: '#c4c6d0' }}>Fixed</span>
            </div>

            <div
              className="bubble-circle"
              style={{
                width: 96,
                height: 96,
                left: 110,
                top: 88,
                background: '#4f5dff',
                zIndex: 3,
              }}
            >
              <span style={{ fontSize: '1.25rem', fontWeight: 400 }}>{stats.openPct}%</span>
              <span style={{ fontSize: '0.68rem', opacity: 0.92 }}>Triage</span>
            </div>
          </div>
        </div>

        {/* Hi, <User> Quick Ops Assistant Card */}
        <div className="bento-card" style={{ display: 'flex', flexDirection: 'column', justifyContent: 'space-between' }}>
          <div>
            <div style={{ fontSize: '0.95rem', color: '#d0d2dc', marginBottom: 4 }}>
              Hi, {firstName} 👋
            </div>
            <h3 style={{ margin: 0, fontSize: '1.08rem', fontWeight: 600 }}>
              How can I help you?
            </h3>

            <div className="assistant-grid">
              <button
                type="button"
                className="assistant-chip"
                onClick={() => onNavigate('incidents')}
              >
                <FileText size={14} color="#f59e0b" /> Incident Queue
              </button>
              <button
                type="button"
                className="assistant-chip"
                onClick={() => onNavigate('runbooks')}
              >
                <BookOpen size={14} color="#ec2770" /> Automation
              </button>
              <button
                type="button"
                className="assistant-chip"
                onClick={() => onNavigate('services')}
              >
                <Server size={14} color="#4f5dff" /> Probe Services
              </button>
              <button
                type="button"
                className="assistant-chip"
                onClick={() => onNavigate('topology')}
              >
                <CalendarClock size={14} color="#22c55e" /> SLA Policies
              </button>
            </div>
          </div>

          <form
            onSubmit={handleAssistantSubmit}
            style={{ position: 'relative', display: 'flex', alignItems: 'center' }}
          >
            <input
              className="input"
              style={{ borderRadius: 999, paddingRight: 42 }}
              placeholder="Declare quick incident..."
              value={assistantInput}
              onChange={(e) => setAssistantInput(e.target.value)}
            />
            <button
              type="submit"
              title="Declare quick incident"
              style={{
                position: 'absolute',
                right: 6,
                width: 30,
                height: 30,
                borderRadius: 999,
                border: 'none',
                background: 'transparent',
                color: '#ec2770',
                cursor: 'pointer',
                display: 'inline-flex',
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              {assistantInput.trim() ? <Zap size={16} /> : <Sparkles size={16} />}
            </button>
          </form>
        </div>
      </section>
    </div>
  );
};
