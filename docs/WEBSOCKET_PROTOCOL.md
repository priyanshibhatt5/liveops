# LiveOps — Real-Time Incident Room & WebSocket/STOMP Protocol

## 1. Transport, Handshake & Heartbeats
* **Endpoints:**
  * Native WebSocket: `ws(s)://<host>/ws`
  * SockJS fallback: `http(s)://<host>/ws-sockjs`
* **Protocol:** STOMP v1.2 over WebSocket (`@EnableWebSocketMessageBroker`).
* **Heartbeats:** Server configures `[10000, 10000]` ms (`10s` client<->server PING/PONG) plus explicit `20s` application-level room heartbeats (`/app/incidents/{incidentId}/heartbeat`) with a `45s` presence TTL and scheduled `15s` stale session eviction.
* **Cross-Instance Scaling:** When `liveops.redis-enabled=true`, `RedisStompBroadcaster` (`liveops:stomp:broadcast` pub/sub) and `RedisIncidentRoomPresenceStore` (`liveops:room:presence:{tenantId}:{incidentId}:{sessionId}`) coordinate room broadcasts and presence across backend nodes; locally (`liveops.redis-enabled=false`) `LocalStompBroadcaster` and `InMemoryIncidentRoomPresenceStore` run in-process.

---

## 2. Authentication & Authorization (`StompJwtChannelInterceptor`)
1. **STOMP `CONNECT`:** Must include native header `Authorization: Bearer <JWT>`. Parsed into `LiveOpsPrincipal(userId, tenantId, email, fullName, role)`. Connections without a valid token fail with `AccessDeniedException`.
2. **STOMP `SUBSCRIBE`:**
   * All subscriptions must start with `/topic/tenants/{principal.tenantId()}/`.
   * Subscriptions to `/topic/global` or any other `tenantId` are rejected.
   * Subscriptions matching `/topic/tenants/{tenantId}/incidents/{incidentId}` (and subpaths) verify `IncidentRepository.findByIdAndTenantId(incidentId, principal.tenantId())`. Subscribing to an unknown or cross-tenant incident room terminates the subscription/session.
3. **STOMP `SEND`:**
   * Destinations under `/app/incidents/{incidentId}/*` verify incident ownership for `principal.tenantId()`.
   * Write actions (`/chat`, `/note`, `/shared-notes`) reject `Role.VIEWER`.

---

## 3. Destinations

### Server Broadcast Topics (`/topic/...`)
| Destination | Payload DTO | Consumers |
|---|---|---|
| `/topic/tenants/{tenantId}/incidents` | `RealtimeIncidentMessage(action, incident, latestEvent)` | Global incident queue & live KPI cards |
| `/topic/tenants/{tenantId}/incidents/{incidentId}` | `RoomEventBroadcast(action, incidentId, incident, latestEvent, sharedNotes, participants, actor, timestamp)` | Dedicated Incident Room subscribers |
| `/topic/tenants/{tenantId}/incidents/{incidentId}/chat` | `IncidentEventView` | Dedicated chat-only stream |
| `/topic/tenants/{tenantId}/services` | `ServiceView` | Live service health updates |

### Client-to-Server Commands (`/app/...`)
| Destination | Payload | Behavior |
|---|---|---|
| `/app/incidents/{incidentId}/join` | `{}` | Registers WebSocket `simpSessionId` in room (`TTL=45s`), persists `PARTICIPANT_JOINED`, broadcasts `RoomEventBroadcast` |
| `/app/incidents/{incidentId}/leave` | `{}` | Removes session from room, persists `PARTICIPANT_LEFT`, broadcasts remaining `participants[]` |
| `/app/incidents/{incidentId}/heartbeat` | `{}` | Refreshes `lastSeenAt` and extends `45s` TTL |
| `/app/incidents/{incidentId}/chat` | `{ "message": "...", "clientMessageId": "<uuid>" }` | Persists `CHAT_MESSAGE` once per `(tenantId, incidentId, clientMessageId)` and broadcasts |
| `/app/incidents/{incidentId}/note` | `{ "note": "...", "clientMessageId": "<uuid>" }` | Persists `NOTE_ADDED` + Audit Log idempotently and broadcasts |
| `/app/incidents/{incidentId}/shared-notes` | `{ "content": "...", "expectedVersion": 0, "clientMessageId": "<uuid>" }` | Updates collaborative `incident_shared_notes` with `@Version` optimistic lock (`409` on stale REST) and broadcasts `SHARED_NOTES_UPDATED` |

---

## 4. Event `action` Envelope Values
* Lifecycle: `INCIDENT_CREATED`, `INCIDENT_UPDATED`, `INCIDENT_RESOLVED`, `INCIDENT_REOPENED`
* Collaboration: `INCIDENT_CHAT`, `SHARED_NOTES_UPDATED`
* Room Presence: `PARTICIPANT_JOINED`, `PARTICIPANT_LEFT` (also emitted automatically on WebSocket `SessionDisconnectEvent`, `SessionUnsubscribeEvent`, and `15s` stale-heartbeat cleanup)

---

## 5. Idempotency & Reconnection Protocol
1. **Duplicate Event Protection:** `incident_events` enforces `UNIQUE (tenant_id, incident_id, client_message_id)`. Both REST (`POST /api/incidents/{id}/chat`, `/notes`, `PUT /api/v1/incidents/{id}/room/shared-notes`) and STOMP (`/app/incidents/{id}/chat`, `/note`, `/shared-notes`) reuse `ShortLivedStateStore` + `REQUIRES_NEW` conflict lookup so concurrent or retried deliveries resolve to one persistent `IncidentEvent`.
2. **Disconnect & Reconnect Catch-Up:** The React WebSocket client (`frontend/src/ws.ts`) reconnects automatically (`reconnectDelay: 2500ms`), re-subscribes to `/topic/tenants/{tenantId}/incidents/{activeIncidentId}`, re-joins `/app/incidents/{activeIncidentId}/join`, and fires `onReconnect()` to invoke `GET /api/v1/incidents/{incidentId}/room?after=<lastSeenEventCreatedAt>` **once per reconnect** (no polling loop), merging missed timeline events, updated status/assignment, shared notes, and room participants while deduplicating by `event.id`.
