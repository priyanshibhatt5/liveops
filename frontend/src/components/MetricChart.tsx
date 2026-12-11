import React, { useMemo, useState } from 'react';
import type { MetricSampleView } from '../types';

interface MetricChartProps {
  samples: MetricSampleView[];
  metricName: string;
}

export const MetricChart: React.FC<MetricChartProps> = ({ samples, metricName }) => {
  const [hoverIndex, setHoverIndex] = useState<number | null>(null);

  const ordered = useMemo(
    () =>
      [...samples].sort(
        (a, b) => new Date(a.recordedAt).getTime() - new Date(b.recordedAt).getTime()
      ),
    [samples]
  );

  const stats = useMemo(() => {
    if (ordered.length === 0) return null;
    const vals = ordered.map((s) => s.value);
    const min = Math.min(...vals);
    const max = Math.max(...vals);
    const avg = vals.reduce((acc, v) => acc + v, 0) / vals.length;
    const latest = vals[vals.length - 1];
    return { min, max, avg, latest, unit: ordered[ordered.length - 1].unit };
  }, [ordered]);

  if (ordered.length === 0 || !stats) {
    return (
      <div
        className="muted"
        style={{
          padding: 28,
          textAlign: 'center',
          borderRadius: 12,
          background: 'var(--panel-inner)',
          border: '1px solid var(--border)',
        }}
      >
        No metric samples found in the selected time range. Push ShopFlow or application telemetry to visualize real series.
      </div>
    );
  }

  const width = 640;
  const height = 220;
  const padL = 46;
  const padR = 16;
  const padT = 16;
  const padB = 28;
  const plotW = width - padL - padR;
  const plotH = height - padT - padB;

  const yMin = stats.min === stats.max ? Math.max(0, stats.min - 1) : stats.min * 0.92;
  const yMax = stats.min === stats.max ? stats.max + 1 : stats.max * 1.08;
  const ySpan = Math.max(1e-6, yMax - yMin);

  const points = ordered.map((s, idx) => {
    const x =
      ordered.length === 1
        ? padL + plotW / 2
        : padL + (idx / (ordered.length - 1)) * plotW;
    const y = padT + plotH - ((s.value - yMin) / ySpan) * plotH;
    return { x, y, sample: s };
  });

  const polylinePoints = points.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' ');
  const areaPath =
    `M ${points[0].x.toFixed(1)},${(padT + plotH).toFixed(1)} ` +
    points.map((p) => `L ${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' ') +
    ` L ${points[points.length - 1].x.toFixed(1)},${(padT + plotH).toFixed(1)} Z`;

  const avgY = padT + plotH - ((stats.avg - yMin) / ySpan) * plotH;
  const activePoint = hoverIndex !== null ? points[hoverIndex] ?? null : points[points.length - 1];

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
      <div style={{ display: 'flex', gap: 14, flexWrap: 'wrap', fontSize: '0.82rem' }}>
        <span className="pill">
          Latest: <strong>{stats.latest.toFixed(2)} {stats.unit}</strong>
        </span>
        <span className="pill">Avg: {stats.avg.toFixed(2)} {stats.unit}</span>
        <span className="pill">Min: {stats.min.toFixed(2)}</span>
        <span className="pill">Max: {stats.max.toFixed(2)}</span>
        <span className="pill">Samples: {ordered.length}</span>
      </div>

      <div
        style={{
          background: 'var(--panel-inner)',
          border: '1px solid var(--border)',
          borderRadius: 14,
          padding: 10,
        }}
      >
        <svg viewBox={`0 0 ${width} ${height}`} style={{ width: '100%', height: 220, display: 'block' }}>
          <defs>
            <linearGradient id="metric-area-grad" x1="0" y1="0" x2="0" y2="1">
              <stop offset="0%" stopColor="#ec2770" stopOpacity="0.32" />
              <stop offset="100%" stopColor="#1b73f3" stopOpacity="0.02" />
            </linearGradient>
          </defs>

          {[0, 0.5, 1].map((frac) => {
            const gy = padT + plotH * frac;
            const labelVal = yMax - ySpan * frac;
            return (
              <g key={frac}>
                <line
                  x1={padL}
                  y1={gy}
                  x2={width - padR}
                  y2={gy}
                  stroke="rgba(255,255,255,0.07)"
                  strokeDasharray="3 3"
                />
                <text x={padL - 6} y={gy + 4} textAnchor="end" fill="#8c8e99" fontSize="10">
                  {labelVal.toFixed(1)}
                </text>
              </g>
            );
          })}

          <line
            x1={padL}
            y1={avgY}
            x2={width - padR}
            y2={avgY}
            stroke="#1b73f3"
            strokeWidth="1.2"
            strokeDasharray="5 4"
          />

          <path d={areaPath} fill="url(#metric-area-grad)" />
          <polyline fill="none" stroke="#ec2770" strokeWidth="2.2" points={polylinePoints} />

          {points.map((p, idx) => (
            <circle
              key={p.sample.id}
              cx={p.x}
              cy={p.y}
              r={hoverIndex === idx ? 5 : 3}
              fill={hoverIndex === idx ? '#ffffff' : '#ec2770'}
              stroke="#ec2770"
              strokeWidth="1.5"
              style={{ cursor: 'pointer' }}
              onMouseEnter={() => setHoverIndex(idx)}
              onMouseLeave={() => setHoverIndex(null)}
            />
          ))}

          <text x={padL} y={height - 6} fill="#8c8e99" fontSize="10">
            {new Date(ordered[0].recordedAt).toLocaleTimeString()}
          </text>
          <text x={width - padR} y={height - 6} textAnchor="end" fill="#8c8e99" fontSize="10">
            {new Date(ordered[ordered.length - 1].recordedAt).toLocaleTimeString()}
          </text>
        </svg>

        {activePoint && (
          <div className="muted mono" style={{ fontSize: '0.76rem', marginTop: 4 }}>
            {metricName || activePoint.sample.metricName}:{' '}
            <strong style={{ color: '#f4f4f6' }}>
              {activePoint.sample.value.toFixed(2)} {activePoint.sample.unit}
            </strong>{' '}
            at {new Date(activePoint.sample.recordedAt).toLocaleString()} · labels:{' '}
            {activePoint.sample.labelsJson}
          </div>
        )}
      </div>
    </div>
  );
};
