import React, { useMemo } from 'react';
import type { BlastRadiusView, ServiceDependencyView, ServiceView } from '../types';

interface DependencyGraphProps {
  services: ServiceView[];
  dependencies: ServiceDependencyView[];
  blastRadius: BlastRadiusView | null;
  onSelectService: (serviceId: string) => void;
}

const STATUS_COLOR: Record<string, string> = {
  HEALTHY: '#22c55e',
  DEGRADED: '#eab308',
  DOWN: '#ef4444',
  UNKNOWN: '#64748b',
};

export const DependencyGraph: React.FC<DependencyGraphProps> = ({
  services,
  dependencies,
  blastRadius,
  onSelectService,
}) => {
  const width = 580;
  const height = 270;

  const positions = useMemo(() => {
    const map = new Map<string, { x: number; y: number }>();
    const n = services.length;
    if (n === 0) return map;
    const cx = width / 2;
    const cy = height / 2;
    const rx = Math.min(210, 80 + n * 28);
    const ry = Math.min(95, 45 + n * 15);
    services.forEach((svc, idx) => {
      if (n === 1) {
        map.set(svc.id, { x: cx, y: cy });
      } else {
        const angle = (2 * Math.PI * idx) / n - Math.PI / 2;
        map.set(svc.id, {
          x: cx + rx * Math.cos(angle),
          y: cy + ry * Math.sin(angle),
        });
      }
    });
    return map;
  }, [services]);

  const impactedSet = useMemo(
    () => new Set(blastRadius?.impactedServices.map((s) => s.serviceId) ?? []),
    [blastRadius]
  );

  if (services.length === 0) {
    return <div className="muted">Register at least one service to render the topology graph.</div>;
  }

  return (
    <div style={{ background: '#0b0f17', border: '1px solid #263147', borderRadius: 10, padding: 8 }}>
      <svg viewBox={`0 0 ${width} ${height}`} style={{ width: '100%', height: 250, display: 'block' }}>
        <defs>
          <marker
            id="dep-arrow"
            markerWidth="8"
            markerHeight="8"
            refX="18"
            refY="3"
            orient="auto"
            markerUnits="strokeWidth"
          >
            <path d="M0,0 L0,6 L7,3 z" fill="#64748b" />
          </marker>
          <marker
            id="dep-arrow-impact"
            markerWidth="8"
            markerHeight="8"
            refX="18"
            refY="3"
            orient="auto"
            markerUnits="strokeWidth"
          >
            <path d="M0,0 L0,6 L7,3 z" fill="#f97316" />
          </marker>
        </defs>

        {dependencies.map((dep) => {
          const from = positions.get(dep.sourceServiceId);
          const to = positions.get(dep.dependsOnServiceId);
          if (!from || !to) return null;
          const isImpacted =
            blastRadius?.rootServiceId === dep.dependsOnServiceId ||
            (impactedSet.has(dep.sourceServiceId) &&
              (impactedSet.has(dep.dependsOnServiceId) ||
                blastRadius?.rootServiceId === dep.dependsOnServiceId));
          return (
            <line
              key={dep.id}
              x1={from.x}
              y1={from.y}
              x2={to.x}
              y2={to.y}
              stroke={isImpacted ? '#f97316' : '#475569'}
              strokeWidth={isImpacted ? 2.4 : 1.5}
              markerEnd={isImpacted ? 'url(#dep-arrow-impact)' : 'url(#dep-arrow)'}
            />
          );
        })}

        {services.map((svc) => {
          const pos = positions.get(svc.id);
          if (!pos) return null;
          const isRoot = blastRadius?.rootServiceId === svc.id;
          const isImpacted = impactedSet.has(svc.id);
          const stroke = isRoot
            ? '#ef4444'
            : isImpacted
            ? '#f97316'
            : STATUS_COLOR[svc.currentStatus] ?? '#64748b';
          return (
            <g
              key={svc.id}
              transform={`translate(${pos.x}, ${pos.y})`}
              style={{ cursor: 'pointer' }}
              onClick={() => onSelectService(svc.id)}
            >
              <circle
                r={isRoot || isImpacted ? 22 : 18}
                fill="#121826"
                stroke={stroke}
                strokeWidth={isRoot ? 3.5 : 2.5}
              />
              <circle r={5} fill={STATUS_COLOR[svc.currentStatus] ?? '#64748b'} />
              <text
                y={34}
                textAnchor="middle"
                fill="#e6edf7"
                fontSize="11"
                fontWeight="600"
              >
                {svc.name.length > 18 ? svc.name.slice(0, 17) + '…' : svc.name}
              </text>
            </g>
          );
        })}
      </svg>
      <div className="muted" style={{ textAlign: 'center', paddingTop: 4 }}>
        Click any service node to highlight downstream blast radius (arrow: service → depends on).
      </div>
    </div>
  );
};
