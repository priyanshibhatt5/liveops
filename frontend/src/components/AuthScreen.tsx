import React, { useState } from 'react';
import { api } from '../api';
import type { AuthResponse } from '../types';

interface AuthScreenProps {
  initialError?: string | null;
  onAuthenticated: (resp: AuthResponse, isNewRegistration: boolean) => void;
}

export const AuthScreen: React.FC<AuthScreenProps> = ({
  initialError,
  onAuthenticated,
}) => {
  const [authMode, setAuthMode] = useState<'login' | 'register'>('register');
  const [orgName, setOrgName] = useState('Acme Engineering');
  const [fullName, setFullName] = useState('Alex Rivera');
  const [email, setEmail] = useState('alex@acme.io');
  const [password, setPassword] = useState('Password123!');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(initialError ?? null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setLoading(true);
    try {
      const resp =
        authMode === 'register'
          ? await api.register({
              organizationName: orgName,
              fullName,
              email,
              password,
            })
          : await api.login({ email, password });

      onAuthenticated(resp, authMode === 'register');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Authentication failed');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="auth-shell">
      <div className="auth-card">
        <div className="brand-row">
          <span className="brand-dot" />
          <span>LiveOps</span>
          <span className="muted" style={{ fontWeight: 500 }}>
            Closed-Loop Reliability
          </span>
        </div>

        <div className="tabs">
          <button
            type="button"
            className={`tab-btn ${authMode === 'register' ? 'active' : ''}`}
            onClick={() => {
              setAuthMode('register');
              setError(null);
            }}
          >
            Create Organization
          </button>
          <button
            type="button"
            className={`tab-btn ${authMode === 'login' ? 'active' : ''}`}
            onClick={() => {
              setAuthMode('login');
              setError(null);
            }}
          >
            Sign In
          </button>
        </div>

        {error && (
          <div className="error-banner" style={{ marginBottom: 14 }} role="alert">
            {error}
          </div>
        )}

        <form onSubmit={handleSubmit}>
          {authMode === 'register' && (
            <>
              <div className="field">
                <label htmlFor="orgName">Organization Name</label>
                <input
                  id="orgName"
                  className="input"
                  required
                  value={orgName}
                  onChange={(e) => setOrgName(e.target.value)}
                />
              </div>
              <div className="field">
                <label htmlFor="fullName">Your Full Name</label>
                <input
                  id="fullName"
                  className="input"
                  required
                  value={fullName}
                  onChange={(e) => setFullName(e.target.value)}
                />
              </div>
            </>
          )}

          <div className="field">
            <label htmlFor="workEmail">Work Email</label>
            <input
              id="workEmail"
              className="input"
              type="email"
              required
              value={email}
              onChange={(e) => setEmail(e.target.value)}
            />
          </div>

          <div className="field">
            <label htmlFor="password">Password (min 8 chars)</label>
            <input
              id="password"
              className="input"
              type="password"
              minLength={8}
              required
              value={password}
              onChange={(e) => setPassword(e.target.value)}
            />
          </div>

          <button className="btn" style={{ width: '100%' }} disabled={loading}>
            {loading
              ? 'Authenticating...'
              : authMode === 'register'
              ? 'Create Organization & Continue'
              : 'Sign In to LiveOps'}
          </button>
        </form>
      </div>
    </div>
  );
};
