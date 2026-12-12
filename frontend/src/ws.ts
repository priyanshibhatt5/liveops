import { Client, type StompSubscription } from '@stomp/stompjs';
import type {
  RealtimeIncidentMessage,
  RoomEventBroadcast,
  ServiceView,
} from './types';

export interface LiveOpsSocketHandlers {
  onConnectionChange: (connected: boolean) => void;
  onReconnect?: () => void;
  onIncidentMessage: (msg: RealtimeIncidentMessage) => void;
  onServiceUpdate: (service: ServiceView) => void;
  onRoomEvent?: (evt: RoomEventBroadcast) => void;
}

export interface LiveOpsSocketHandle {
  subscribeRoom: (incidentId: string | null) => void;
  publish: (destination: string, body: unknown) => boolean;
  deactivate: () => Promise<void>;
}

export function createLiveOpsStompClient(
  token: string,
  tenantId: string,
  handlers: LiveOpsSocketHandlers
): LiveOpsSocketHandle {
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  const brokerURL = `${protocol}//${window.location.host}/ws`;

  let hasConnectedOnce = false;
  let activeIncidentId: string | null = null;
  let roomSub: StompSubscription | null = null;

  const client = new Client({
    brokerURL,
    connectHeaders: {
      Authorization: `Bearer ${token}`,
    },
    reconnectDelay: 2500,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    onConnect: () => {
      const isReconnect = hasConnectedOnce;
      hasConnectedOnce = true;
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

      applyRoomSubscription(activeIncidentId);
      if (isReconnect && handlers.onReconnect) {
        handlers.onReconnect();
      }
    },
    onWebSocketClose: () => {
      handlers.onConnectionChange(false);
    },
    onStompError: () => {
      handlers.onConnectionChange(false);
    },
  });

  function applyRoomSubscription(nextIncidentId: string | null) {
    if (roomSub) {
      if (client.connected) {
        try {
          roomSub.unsubscribe();
        } catch {
          // ignore if socket closed mid-teardown
        }
      }
      roomSub = null;
    }
    if (!nextIncidentId || !client.connected) {
      return;
    }
    roomSub = client.subscribe(
      `/topic/tenants/${tenantId}/incidents/${nextIncidentId}`,
      (frame) => {
        try {
          const payload = JSON.parse(frame.body) as RoomEventBroadcast;
          handlers.onRoomEvent?.(payload);
        } catch {
          // ignore malformed frames
        }
      }
    );
    try {
      client.publish({
        destination: `/app/incidents/${nextIncidentId}/join`,
        body: '{}',
      });
    } catch {
      // ignore if socket closed before publish
    }
  }

  client.activate();

  return {
    subscribeRoom: (incidentId: string | null) => {
      if (activeIncidentId === incidentId && roomSub) {
        return;
      }
      activeIncidentId = incidentId;
      applyRoomSubscription(incidentId);
    },
    publish: (destination: string, body: unknown): boolean => {
      if (!client.connected) {
        return false;
      }
      try {
        client.publish({
          destination,
          body: JSON.stringify(body),
        });
        return true;
      } catch {
        return false;
      }
    },
    deactivate: async () => {
      if (roomSub) {
        if (client.connected) {
          try {
            roomSub.unsubscribe();
          } catch {
            // ignore closing socket
          }
        }
        roomSub = null;
      }
      await client.deactivate();
    },
  };
}
