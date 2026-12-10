import React, { useEffect, useState } from 'react';
import { Pause, Play, RotateCcw, SkipBack, SkipForward } from 'lucide-react';
import type { IncidentEventView } from '../types';

interface IncidentReplayProps {
  events: IncidentEventView[];
  onVisibleCountChange: (count: number | null) => void;
}

export const IncidentReplay: React.FC<IncidentReplayProps> = ({
  events,
  onVisibleCountChange,
}) => {
  const [replayActive, setReplayActive] = useState(false);
  const [playing, setPlaying] = useState(false);
  const [step, setStep] = useState(events.length);

  useEffect(() => {
    setReplayActive(false);
    setPlaying(false);
    setStep(events.length);
    onVisibleCountChange(null);
  }, [events.length, onVisibleCountChange]);

  useEffect(() => {
    if (!replayActive) {
      onVisibleCountChange(null);
      return;
    }
    onVisibleCountChange(step);
  }, [replayActive, step, onVisibleCountChange]);

  useEffect(() => {
    if (!playing || !replayActive) return;
    if (step >= events.length) {
      setPlaying(false);
      return;
    }
    const timer = window.setTimeout(() => {
      setStep((s) => Math.min(events.length, s + 1));
    }, 850);
    return () => window.clearTimeout(timer);
  }, [playing, replayActive, step, events.length]);

  if (events.length <= 1) return null;

  const startReplay = () => {
    setReplayActive(true);
    setStep(1);
    setPlaying(true);
  };

  const exitReplay = () => {
    setPlaying(false);
    setReplayActive(false);
    setStep(events.length);
    onVisibleCountChange(null);
  };

  return (
    <div
      style={{
        background: '#0b0f17',
        border: '1px solid #263147',
        borderRadius: 8,
        padding: '8px 10px',
        marginBottom: 10,
      }}
    >
      <div className="row-between" style={{ gap: 8 }}>
        <span className="muted" style={{ fontWeight: 600 }}>
          Incident Replay {replayActive ? `(${step} / ${events.length} events)` : ''}
        </span>
        <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
          {!replayActive ? (
            <button type="button" className="btn btn-secondary btn-sm" onClick={startReplay}>
              <Play size={12} /> Replay Timeline
            </button>
          ) : (
            <>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                onClick={() => {
                  setPlaying(false);
                  setStep((s) => Math.max(1, s - 1));
                }}
              >
                <SkipBack size={12} />
              </button>
              <button
                type="button"
                className="btn btn-sm"
                onClick={() => setPlaying((p) => !p)}
              >
                {playing ? <Pause size={12} /> : <Play size={12} />}
              </button>
              <button
                type="button"
                className="btn btn-secondary btn-sm"
                onClick={() => {
                  setPlaying(false);
                  setStep((s) => Math.min(events.length, s + 1));
                }}
              >
                <SkipForward size={12} />
              </button>
              <button type="button" className="btn btn-secondary btn-sm" onClick={exitReplay}>
                <RotateCcw size={12} /> Live
              </button>
            </>
          )}
        </div>
      </div>

      {replayActive && (
        <input
          type="range"
          min={1}
          max={events.length}
          value={step}
          onChange={(e) => {
            setPlaying(false);
            setStep(Number(e.target.value));
          }}
          style={{ width: '100%', marginTop: 8 }}
        />
      )}
    </div>
  );
};
