import React, { useState } from 'react';
import { CheckCircle2, KeyRound, Layers, Rocket, Users } from 'lucide-react';
import { api } from '../api';
import type { ApplicationView, Role, TeamView, UserView } from '../types';

interface OnboardingWizardProps {
  token: string;
  user: UserView;
  onTeamCreated: (team: TeamView) => void;
  onAppCreated: (app: ApplicationView) => void;
  onMemberInvited: (member: UserView) => void;
  onFinish: () => void;
}

export const OnboardingWizard: React.FC<OnboardingWizardProps> = ({
  token,
  user,
  onTeamCreated,
  onAppCreated,
  onMemberInvited,
  onFinish,
}) => {
  const [step, setStep] = useState<1 | 2 | 3>(1);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  // Step 1: Team
  const [teamName, setTeamName] = useState('Platform SRE');
  const [teamDesc, setTeamDesc] = useState('Primary reliability and deployment team');
  const [createdTeam, setCreatedTeam] = useState<TeamView | null>(null);

  // Step 2: Application + API Key
  const [appName, setAppName] = useState('ShopFlow');
  const [appEnv, setAppEnv] = useState('staging');
  const [appRepo, setAppRepo] = useState('https://github.com/priyanshibhatt5/liveops');
  const [issuedRawKey, setIssuedRawKey] = useState<string | null>(null);

  // Step 3: Invite Member
  const [inviteName, setInviteName] = useState('');
  const [inviteEmail, setInviteEmail] = useState('');
  const [invitePassword, setInvitePassword] = useState('Password123!');
  const [inviteRole, setInviteRole] = useState<Role>('ENGINEER');
  const [invitedCount, setInvitedCount] = useState(0);

  const handleCreateTeam = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setBusy(true);
    try {
      const team = await api.createTeam(token, {
        name: teamName,
        description: teamDesc,
      });
      setCreatedTeam(team);
      onTeamCreated(team);
      setStep(2);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create team');
    } finally {
      setBusy(false);
    }
  };

  const handleCreateAppAndKey = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setBusy(true);
    try {
      const app = await api.createApplication(token, {
        name: appName,
        environment: appEnv,
        repoUrl: appRepo,
        ownerTeamId: createdTeam?.id ?? null,
      });
      onAppCreated(app);
      const key = await api.createApiKey(token, app.id, `${appName} Ingestion Key`);
      setIssuedRawKey(key.rawKey);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to register application');
    } finally {
      setBusy(false);
    }
  };

  const handleInvite = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setBusy(true);
    try {
      const member = await api.createMember(token, {
        fullName: inviteName,
        email: inviteEmail,
        password: invitePassword,
        role: inviteRole,
      });
      onMemberInvited(member);
      setInvitedCount((c) => c + 1);
      setInviteName('');
      setInviteEmail('');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to invite teammate');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="auth-shell">
      <div className="auth-card" style={{ maxWidth: 580 }}>
        <div className="row-between" style={{ marginBottom: 12 }}>
          <div className="brand-row">
            <span className="brand-dot" />
            <span>Welcome to {user.tenantName}</span>
          </div>
          <button type="button" className="btn btn-secondary btn-sm" onClick={onFinish}>
            Skip to Dashboard
          </button>
        </div>

        <p className="muted" style={{ marginTop: 0 }}>
          Signed in as <strong>{user.fullName}</strong> ({user.role}). Complete onboarding to configure your team, first application, and ingestion key.
        </p>

        <div className="tabs">
          <button
            type="button"
            className={`tab-btn ${step === 1 ? 'active' : ''}`}
            onClick={() => setStep(1)}
          >
            1. Team
          </button>
          <button
            type="button"
            className={`tab-btn ${step === 2 ? 'active' : ''}`}
            onClick={() => setStep(2)}
          >
            2. App &amp; API Key
          </button>
          <button
            type="button"
            className={`tab-btn ${step === 3 ? 'active' : ''}`}
            onClick={() => setStep(3)}
          >
            3. Invite Team
          </button>
        </div>

        {error && <div className="error-banner" style={{ marginBottom: 14 }}>{error}</div>}

        {step === 1 && (
          <form onSubmit={handleCreateTeam}>
            <div className="field">
              <label>First Engineering Team</label>
              <input
                className="input"
                required
                value={teamName}
                onChange={(e) => setTeamName(e.target.value)}
              />
            </div>
            <div className="field">
              <label>Team Purpose</label>
              <input
                className="input"
                value={teamDesc}
                onChange={(e) => setTeamDesc(e.target.value)}
              />
            </div>
            <button className="btn" style={{ width: '100%' }} disabled={busy}>
              <Users size={15} /> {busy ? 'Creating...' : 'Create Team & Next'}
            </button>
          </form>
        )}

        {step === 2 && (
          <div>
            <form onSubmit={handleCreateAppAndKey}>
              <div className="field">
                <label>Application Name</label>
                <input
                  className="input"
                  required
                  value={appName}
                  onChange={(e) => setAppName(e.target.value)}
                />
              </div>
              <div className="field">
                <label>Environment</label>
                <select
                  className="select"
                  value={appEnv}
                  onChange={(e) => setAppEnv(e.target.value)}
                >
                  <option value="staging">staging</option>
                  <option value="production">production</option>
                  <option value="development">development</option>
                </select>
              </div>
              <div className="field">
                <label>Repository URL (optional)</label>
                <input
                  className="input"
                  value={appRepo}
                  onChange={(e) => setAppRepo(e.target.value)}
                />
              </div>
              {!issuedRawKey && (
                <button className="btn btn-blue" style={{ width: '100%' }} disabled={busy}>
                  <Layers size={15} /> {busy ? 'Registering...' : 'Register App & Issue API Key'}
                </button>
              )}
            </form>

            {issuedRawKey && (
              <div className="event-row" style={{ marginTop: 14 }}>
                <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 6 }}>
                  <KeyRound size={15} color="#22c55e" />
                  <strong>Ingestion API Key (shown once — save it now!)</strong>
                </div>
                <div className="mono" style={{ wordBreak: 'break-all', color: '#86efac' }}>
                  {issuedRawKey}
                </div>
                <button
                  type="button"
                  className="btn"
                  style={{ width: '100%', marginTop: 12 }}
                  onClick={() => setStep(3)}
                >
                  Continue to Step 3
                </button>
              </div>
            )}
          </div>
        )}

        {step === 3 && (
          <div>
            <form onSubmit={handleInvite}>
              <div className="field">
                <label>Teammate Full Name</label>
                <input
                  className="input"
                  required
                  value={inviteName}
                  onChange={(e) => setInviteName(e.target.value)}
                />
              </div>
              <div className="field">
                <label>Teammate Email</label>
                <input
                  className="input"
                  type="email"
                  required
                  value={inviteEmail}
                  onChange={(e) => setInviteEmail(e.target.value)}
                />
              </div>
              <div className="field">
                <label>Temporary Password</label>
                <input
                  className="input"
                  type="password"
                  minLength={8}
                  required
                  value={invitePassword}
                  onChange={(e) => setInvitePassword(e.target.value)}
                />
              </div>
              <div className="field">
                <label>Role</label>
                <select
                  className="select"
                  value={inviteRole}
                  onChange={(e) => setInviteRole(e.target.value as Role)}
                >
                  <option value="ENGINEER">ENGINEER</option>
                  <option value="ADMIN">ADMIN</option>
                  <option value="VIEWER">VIEWER</option>
                </select>
              </div>
              <button className="btn btn-secondary" style={{ width: '100%' }} disabled={busy}>
                <CheckCircle2 size={15} /> {busy ? 'Inviting...' : 'Invite Teammate'}
              </button>
            </form>

            {invitedCount > 0 && (
              <div className="muted" style={{ marginTop: 8, color: '#86efac' }}>
                {invitedCount} teammate(s) added to {user.tenantName}.
              </div>
            )}

            <button
              type="button"
              className="btn"
              style={{ width: '100%', marginTop: 14 }}
              onClick={onFinish}
            >
              <Rocket size={15} /> Launch LiveOps Dashboard
            </button>
          </div>
        )}
      </div>
    </div>
  );
};
