import React, { useCallback, useEffect, useState } from 'react';
import { Bell, Building2, Plus, RefreshCw, Save, Shield, Wand2 } from 'lucide-react';
import { api } from '../api';
import type {
  EscalationPolicyView,
  IncidentSeverity,
  NotificationChannelView,
  NotificationLogView,
  OrganizationView,
  UserView,
} from '../types';

interface OrgSettingsPanelProps {
  token: string;
  user: UserView;
  members: UserView[];
  policies: EscalationPolicyView[];
  channels: NotificationChannelView[];
  notificationLogs: NotificationLogView[];
  canAdmin: boolean;
  onOrganizationUpdated: (orgName: string) => void;
  onPolicyCreated: (p: EscalationPolicyView) => void;
  onPolicyUpdated: (p: EscalationPolicyView) => void;
  onChannelCreated: (ch: NotificationChannelView) => void;
  onChannelUpdated: (ch: NotificationChannelView) => void;
  onOpenOnboarding: () => void;
}

export const OrgSettingsPanel: React.FC<OrgSettingsPanelProps> = ({
  token,
  user,
  members,
  policies,
  channels,
  notificationLogs,
  canAdmin,
  onOrganizationUpdated,
  onPolicyCreated,
  onPolicyUpdated,
  onChannelCreated,
  onChannelUpdated,
  onOpenOnboarding,
}) => {
  const [org, setOrg] = useState<OrganizationView | null>(null);
  const [orgName, setOrgName] = useState(user.tenantName);
  const [loadingOrg, setLoadingOrg] = useState(false);
  const [savingOrg, setSavingOrg] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);

  const [policyName, setPolicyName] = useState('Default P1 Escalation');
  const [ackTimeout, setAckTimeout] = useState(5);
  const [resolveSla, setResolveSla] = useState(30);
  const [escalateToUserId, setEscalateToUserId] = useState('');
  const [policyWebhookUrl, setPolicyWebhookUrl] = useState('');

  const [chName, setChName] = useState('On-Call Slack');
  const [chType, setChType] = useState<'SLACK' | 'WEBHOOK' | 'EMAIL'>('EMAIL');
  const [chTarget, setChTarget] = useState('oncall@acme.io');
  const [chSeverity, setChSeverity] = useState<IncidentSeverity>('HIGH');

  const loadOrganization = useCallback(async () => {
    setLoadingOrg(true);
    setError(null);
    try {
      const current = await api.getOrganization(token);
      setOrg(current);
      setOrgName(current.name);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load organization details');
    } finally {
      setLoadingOrg(false);
    }
  }, [token]);

  useEffect(() => {
    void loadOrganization();
  }, [loadOrganization]);

  const handleSaveOrg = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canAdmin || !orgName.trim()) return;
    setSavingOrg(true);
    setError(null);
    setStatusMsg(null);
    try {
      const updated = await api.updateOrganization(token, orgName.trim());
      setOrg(updated);
      setOrgName(updated.name);
      onOrganizationUpdated(updated.name);
      setStatusMsg(`Organization renamed to "${updated.name}"`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update organization');
    } finally {
      setSavingOrg(false);
    }
  };

  const handleCreatePolicy = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    try {
      const created = await api.createPolicy(token, {
        name: policyName,
        ackTimeoutMinutes: ackTimeout,
        resolveSlaMinutes: resolveSla,
        escalateToUserId: escalateToUserId || null,
        webhookUrl: policyWebhookUrl || null,
      });
      onPolicyCreated(created);
      setPolicyWebhookUrl('');
      setStatusMsg(`Escalation policy "${created.name}" added`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create policy');
    }
  };

  const handleCreateChannel = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    try {
      const created = await api.createNotificationChannel(token, {
        name: chName,
        channelType: chType,
        target: chTarget,
        minSeverity: chSeverity,
      });
      onChannelCreated(created);
      setStatusMsg(`Notification channel "${created.name}" created`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create notification channel');
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      {error && <div className="error-banner" role="alert">{error}</div>}
      {statusMsg && <div className="status-banner">{statusMsg}</div>}

      <section className="card">
        <div className="card-header">
          <div>
            <h2 className="card-title">
              <Building2 size={18} /> Organization Settings &amp; Multi-Tenant Profile
            </h2>
            <p className="muted" style={{ margin: '4px 0 0', fontSize: '0.82rem' }}>
              Tenant isolation ID: <span className="mono">{user.tenantId}</span> · Slug: <span className="mono">{org?.slug ?? user.tenantSlug}</span>
            </p>
          </div>
          <div style={{ display: 'flex', gap: 8 }}>
            <button
              type="button"
              className="btn btn-secondary btn-sm"
              disabled={loadingOrg}
              onClick={() => void loadOrganization()}
            >
              <RefreshCw size={13} /> Refresh
            </button>
            {canAdmin && (
              <button
                type="button"
                className="btn btn-sm"
                onClick={onOpenOnboarding}
              >
                <Wand2 size={13} /> Launch Onboarding Wizard
              </button>
            )}
          </div>
        </div>

        <form className="inline-form" onSubmit={handleSaveOrg} style={{ alignItems: 'flex-end' }}>
          <div className="field" style={{ marginBottom: 0, flex: 1 }}>
            <label htmlFor="org-name-input">Organization Display Name</label>
            <input
              id="org-name-input"
              className="input"
              value={orgName}
              disabled={!canAdmin || savingOrg}
              required
              onChange={(e) => setOrgName(e.target.value)}
            />
          </div>
          <div className="field" style={{ marginBottom: 0 }}>
            <label>Active Members</label>
            <input className="input" value={String(org?.memberCount ?? members.length)} disabled />
          </div>
          <div className="field" style={{ marginBottom: 0 }}>
            <label>Your Role</label>
            <input className="input" value={user.role} disabled />
          </div>
          {canAdmin && (
            <button type="submit" className="btn btn-sm" disabled={savingOrg}>
              <Save size={14} /> {savingOrg ? 'Saving...' : 'Save Settings'}
            </button>
          )}
        </form>
      </section>

      <section className="workspace-grid">
        <div className="card">
          <div className="card-header">
            <h3 className="card-title">
              <Shield size={16} /> Escalation &amp; SLA Policies ({policies.length})
            </h3>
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
              <div className="muted">No custom policies yet. Default severity SLAs are active.</div>
            ) : (
              policies.map((p) => (
                <div key={p.id} className="event-row row-between">
                  <div>
                    <strong>{p.name}</strong>{' '}
                    <span className={`badge ${p.enabled ? 'health-HEALTHY' : 'health-UNKNOWN'}`}>
                      {p.enabled ? 'ENABLED' : 'PAUSED'}
                    </span>
                    <div className="muted">
                      ACK: {p.ackTimeoutMinutes}m · Resolve SLA: {p.resolveSlaMinutes}m
                      {p.escalateToName ? ` · Target: ${p.escalateToName}` : ''}
                    </div>
                  </div>
                  {canAdmin && (
                    <button
                      type="button"
                      className="btn btn-secondary btn-sm"
                      onClick={async () => {
                        const updated = await api.togglePolicy(token, p.id, !p.enabled);
                        onPolicyUpdated(updated);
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
            <h3 className="card-title">
              <Bell size={16} /> Smart Notification Channels ({channels.length})
            </h3>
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
                onChange={(e) => setChType(e.target.value as 'SLACK' | 'WEBHOOK' | 'EMAIL')}
              >
                <option value="EMAIL">EMAIL</option>
                <option value="SLACK">SLACK</option>
                <option value="WEBHOOK">WEBHOOK</option>
              </select>
              <input
                className="input"
                placeholder="Email or webhook URL"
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
                <option value="LOW">LOW+</option>
              </select>
              <button className="btn btn-sm" type="submit">
                <Plus size={14} /> Add Channel
              </button>
            </form>
          )}

          <div className="list" style={{ marginBottom: 12 }}>
            {channels.length === 0 ? (
              <div className="muted">No notification channels configured yet.</div>
            ) : (
              channels.map((ch) => (
                <div key={ch.id} className="event-row row-between">
                  <div>
                    <strong>{ch.name}</strong> <span className="pill">{ch.channelType}</span>{' '}
                    <span className={`badge sev-${ch.minSeverity}`}>{ch.minSeverity}+</span>
                    <div className="muted mono">{ch.target}</div>
                  </div>
                  {canAdmin && (
                    <button
                      type="button"
                      className="btn btn-secondary btn-sm"
                      onClick={async () => {
                        const updated = await api.toggleNotificationChannel(token, ch.id, !ch.enabled);
                        onChannelUpdated(updated);
                      }}
                    >
                      {ch.enabled ? 'Disable' : 'Enable'}
                    </button>
                  )}
                </div>
              ))
            )}
          </div>

          <h4 style={{ fontSize: '0.84rem', margin: '0 0 8px' }}>Recent Delivery Attempts</h4>
          <div className="list">
            {notificationLogs.length === 0 ? (
              <div className="muted">No notification deliveries logged yet.</div>
            ) : (
              notificationLogs.slice(0, 6).map((n) => (
                <div key={n.id} className="event-row row-between">
                  <span>
                    <span className={`badge ${n.status === 'SENT' ? 'health-HEALTHY' : 'health-DOWN'}`}>
                      {n.status}
                    </span>{' '}
                    <strong>{n.channel}</strong> · <span className="muted">{n.detail}</span>
                  </span>
                  <span className="muted">{new Date(n.createdAt).toLocaleTimeString()}</span>
                </div>
              ))
            )}
          </div>
        </div>
      </section>
    </div>
  );
};
