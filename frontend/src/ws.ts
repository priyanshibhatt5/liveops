import { Client } from '@stomp/stompjs';
import type { RealtimeIncidentMessage, ServiceView } from './types';

export interface LiveOpsSocketHandlers {
  onConnectionChange: (connected: boolean) => void;
  onIncidentMessage: (msg: RealtimeIncidentMessage) => void;
  onServiceUpdate: (service: ServiceView) => void;
}

export function createLiveOpsStompClient(
  token: string,
  tenantId: string,
  handlers: LiveOpsSocketHandlers
): Client {
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  const brokerURL = `${protocol}//${window.location.host}/ws`;

  const client = new Client({
    brokerURL,
    connectHeaders: {
      Authorization: `Bearer ${token}`,
    },
    reconnectDelay: 3000,
    onConnect: () => {
      handlers.onConnectionChange(true);

      client.subscribe(`/topic/tenants/${tenantId}/incidents`, (frame) => {
        try {
          const payload = JSON.parse(frame.body) as RealtimeIncidentMessage;
          handlers.onIncidentMessage(payload);
        } catch {
          // ignore malformed frames
        }
      });

      client.subscribe(`/topic/tenants/${tenantId}/services`, (frame) => {
        try {
          const payload = JSON.parse(frame.body) as ServiceView;
          handlers.onServiceUpdate(payload);
        } catch {
          // ignore malformed frames
        }
      });
    },
    onWebSocketClose: () => {
      handlers.onConnectionChange(false);
    },
    onStompError: () => {
      handlers.onConnectionChange(false);
    },
  });

  client.activate();
  return client;
}
