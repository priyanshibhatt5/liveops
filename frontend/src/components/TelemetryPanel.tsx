import React, { useCallback, useEffect, useState } from 'react';
import { Activity, AlertTriangle, FileText, RefreshCw, Sparkles } from 'lucide-react';
import { api } from '../api';
import type {
  AlertRecordView,
  AnomalyDetectionView,
  MetricSampleView,
  ServiceLogView,
  ServiceView,
} from '../types';
import { MetricChart } from './MetricChart';

interface TelemetryPanelProps {
  token: string;
  services: ServiceView[];
  initialServiceId?: string | null;
}

const WINDOWS: Array<{ label: string; minutes: number }> = [
  { label: '15m', minutes: 15 },
  { label: '1h', minutes: 60 },
  { label: '6h', minutes: 360 },
  { label: '24h', minutes: 1440 },
  { label: '7d', minutes: 10080 },
];

export const TelemetryPanel: React.FC<TelemetryPanelProps> = ({
  token,
  services,
  initialServiceId = null,
}) => {
  const [selectedServiceId, setSelectedServiceId] = useState<string>(
    initialServiceId || services[0]?.id || ''
  );
  const [metricNames, setMetricNames] = useState<string[]>([]);
  const [selectedMetric, setSelectedMetric] = useState<string>('');
  const [windowMinutes, setWindowMinutes] = useState<number>(60);
  const [sampleLimit, setSampleLimit] = useState<number>(120);
  const [logLevelFilter, setLogLevelFilter] = useState<string>('ALL');

  const [metrics, setMetrics] = useState<MetricSampleView[]>([]);
  const [logs, setLogs] = useState<ServiceLogView[]>([]);
  const [alerts, setAlerts] = useState<AlertRecordView[]>([]);
  const [anomalies, setAnomalies] = useState<AnomalyDetectionView[]>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (initialServiceId) {
      setSelectedServiceId(initialServiceId);
    } else if (!selectedServiceId && services.length > 0) {
      setSelectedServiceId(services[0].id);
    }
  }, [initialServiceId, selectedServiceId, services]);

  const loadTelemetry = useCallback(async () => {
    if (!selectedServiceId) return;
    setLoading(true);
    setError(null);
    try {
      const to = new Date();
      const from = new Date(to.getTime() - windowMinutes * 60_000);
      const names = await api.listMetricNames(token, selectedServiceId);
      setMetricNames(names);

      const effectiveMetric =
        selectedMetric && names.includes(selectedMetric) ? selectedMetric : names[0] ?? '';
      if (effectiveMetric !== selectedMetric) {
        setSelectedMetric(effectiveMetric);
      }

      const [mRows, lRows, aRows, anomRows] = await Promise.all([
        api.listMetrics(token, {
          serviceId: selectedServiceId,
          metricName: effectiveMetric || undefined,
          from: from.toISOString(),
          to: to.toISOString(),
          limit: sampleLimit,
        }),
        api.listTelemetryLogs(token, {
          serviceId: selectedServiceId,
          level: logLevelFilter !== 'ALL' ? logLevelFilter : undefined,
          from: from.toISOString(),
          to: to.toISOString(),
          limit: 60,
        }),
        api.listTelemetryAlerts(token, selectedServiceId, 30),
        api.listAnomalies(token, selectedServiceId, 20),
      ]);

      setMetrics(mRows);
      setLogs(lRows);
      setAlerts(aRows);
      setAnomalies(anomRows);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load telemetry');
    } finally {
      setLoading(false);
    }
  }, [token, selectedServiceId, selectedMetric, windowMinutes, sampleLimit, logLevelFilter]);

  useEffect(() => {
    if (selectedServiceId) {
      void loadTelemetry();
    }
  }, [selectedServiceId, loadTelemetry]);

  if (services.length === 0) {
    return (
      <div className="card">
        <div className="muted">
          Register at least one monitored service linked to an application to inspect telemetry charts and logs.
        </div>
      </div>
    );
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <div className="card">
        <div className="card-header">
          <h2 className="card-title">
            <Activity size={17} /> Historical Metric Charts &amp; Filters
          </h2>
          <button
            type="button"
            className="btn btn-secondary btn-sm"
            onClick={() => void loadTelemetry()}
            disabled={loading}
          >
            <RefreshCw size={13} /> {loading ? 'Refreshing...' : 'Refresh'}
          </button>
        </div>

        <div
          style={{
            display: 'flex',
            gap: 10,
            flexWrap: 'wrap',
            alignItems: 'center',
            marginBottom: 14,
          }}
        >
          <select
            className="select"
            style={{ width: 'auto', minWidth: 200 }}
            value={selectedServiceId}
            onChange={(e) => {
              setSelectedServiceId(e.target.value);
              setSelectedMetric('');
            }}
          >
            {services.map((s) => (
              <option key={s.id} value={s.id}>
                {s.name} ({s.currentStatus})
              </option>
            ))}
          </select>

          <select
            className="select"
            style={{ width: 'auto', minWidth: 220 }}
            value={selectedMetric}
            onChange={(e) => setSelectedMetric(e.target.value)}
          >
            {metricNames.length === 0 ? (
              <option value="">All Metrics (none yet)</option>
            ) : (
              metricNames.map((name) => (
                <option key={name} value={name}>
                  {name}
                </option>
              ))
            )}
          </select>

          <div style={{ display: 'flex', gap: 4 }}>
            {WINDOWS.map((w) => (
              <button
                key={w.minutes}
                type="button"
                className={`btn btn-sm ${
                  windowMinutes === w.minutes ? '' : 'btn-secondary'
                }`}
                onClick={() => setWindowMinutes(w.minutes)}
              >
                {w.label}
              </button>
            ))}
          </div>

          <select
            className="select"
            style={{ width: 'auto' }}
            value={sampleLimit}
            onChange={(e) => setSampleLimit(Number(e.target.value))}
          >
            <option value={50}>50 pts</option>
            <option value={120}>120 pts</option>
            <option value={250}>250 pts</option>
            <option value={500}>500 pts</option>
          </select>
        </div>

        {error && <div className="error-banner" style={{ marginBottom: 12 }}>{error}</div>}

        <MetricChart samples={metrics} metricName={selectedMetric} />
      </div>

      <section className="workspace-grid">
        <div className="card">
          <div className="card-header">
            <h2 className="card-title">
              <FileText size={17} /> Structured Service Logs ({logs.length})
            </h2>
            <select
              className="select"
              style={{ width: 'auto', padding: '5px 10px' }}
              value={logLevelFilter}
              onChange={(e) => setLogLevelFilter(e.target.value)}
            >
              <option value="ALL">ALL LEVELS</option>
              <option value="FATAL">FATAL</option>
              <option value="ERROR">ERROR</option>
              <option value="WARN">WARN</option>
              <option value="INFO">INFO</option>
              <option value="DEBUG">DEBUG</option>
            </select>
          </div>

          <div className="list">
            {logs.length === 0 ? (
              <div className="muted">No service logs captured in this time range.</div>
            ) : (
              logs.map((l) => (
                <div key={l.id} className="event-row">
                  <div className="row-between" style={{ marginBottom: 4 }}>
                    <span
                      className={`badge ${
                        l.level === 'ERROR' || l.level === 'FATAL'
                          ? 'sev-CRITICAL'
                          : l.level === 'WARN'
                          ? 'sev-MEDIUM'
                          : 'health-HEALTHY'
                      }`}
                    >
                      {l.level}
                    </span>
                    <span className="muted mono" style={{ fontSize: '0.75rem' }}>
                      {l.traceId ? `trace:${l.traceId} · ` : ''}
                      {new Date(l.loggedAt).toLocaleTimeString()}
                    </span>
                  </div>
                  <div className="mono" style={{ fontSize: '0.82rem' }}>{l.message}</div>
                </div>
              ))
            )}
          </div>
        </div>

        <div className="card">
          <div className="card-header">
            <h2 className="card-title">
              <Sparkles size={17} /> Baseline Anomalies &amp; Alert Deliveries
            </h2>
          </div>

          <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
            <div>
              <strong style={{ display: 'block', marginBottom: 6 }}>
                Baseline Anomaly Detections ({anomalies.length})
              </strong>
              <div className="list">
                {anomalies.length === 0 ? (
                  <div className="muted">
                    No baseline Z-score anomalies detected (requires at least 10 prior samples).
                  </div>
                ) : (
                  anomalies.map((a) => (
                    <div key={a.id} className="event-row">
                      <div className="row-between">
                        <strong>{a.metricName}</strong>
                        <span className="badge sev-HIGH">
                          Z-Score {a.anomalyScore.toFixed(2)}
                        </span>
                      </div>
                      <div className="muted mono" style={{ fontSize: '0.76rem', marginTop: 4 }}>
                        {a.detectorType} · {a.contributingFeaturesJson}
                      </div>
                    </div>
                  ))
                )}
              </div>
            </div>

            <div>
              <strong style={{ display: 'block', marginBottom: 6 }}>
                <AlertTriangle size={14} style={{ verticalAlign: 'middle' }} /> Alertmanager &amp; API Alerts ({alerts.length})
              </strong>
              <div className="list">
                {alerts.length === 0 ? (
                  <div className="muted">No Alertmanager or telemetry alerts recorded for this service.</div>
                ) : (
                  alerts.map((al) => (
                    <div key={al.id} className="event-row">
                      <div className="row-between">
                        <strong>{al.alertName}</strong>
                        <span
                          className={`badge ${
                            al.status === 'FIRING' ? 'sev-CRITICAL' : 'health-HEALTHY'
                          }`}
                        >
                          {al.status}
                        </span>
                      </div>
                      <div className="muted" style={{ fontSize: '0.8rem', marginTop: 4 }}>
                        {al.summary || al.description}
                      </div>
                    </div>
                  ))
                )}
              </div>
            </div>
          </div>
        </div>
      </section>
    </div>
  );
};
