package com.liveops;

import com.liveops.domain.IncidentEventType;
import com.liveops.domain.IncidentSeverity;
import com.liveops.domain.IncidentStatus;
import com.liveops.domain.Role;
import com.liveops.modules.collaboration.CollaborationDtos.*;
import com.liveops.modules.collaboration.IncidentRoomService;
import com.liveops.repository.IncidentEventRepository;
import com.liveops.web.dto.AuthDtos.*;
import com.liveops.web.dto.IncidentDtos.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.MessageConverter;
import org.springframework.messaging.simp.stomp.*;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "liveops.health-check-enabled=false",
        "liveops.outbox-relay-enabled=false",
        "liveops.sla-scheduler-enabled=false",
        "liveops.telemetry.cleanup-enabled=false",
        "liveops.rate-limit.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:liveops_room_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class IncidentRoomIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired private IncidentEventRepository eventRepository;
    @Autowired private IncidentRoomService roomService;
    @Autowired private ObjectMapper objectMapper;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port).build();
    }

    private WebSocketStompClient createStompClient() {
        WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
        stomp.setMessageConverter(new MessageConverter() {
            @Override
            public Object fromMessage(Message<?> message, Class<?> targetClass) {
                Object p = message.getPayload();
                if (p instanceof byte[] b) return b;
                return p.toString().getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public Message<?> toMessage(Object payload, MessageHeaders headers) {
                byte[] bytes = payload instanceof byte[] b
                        ? b
                        : payload.toString().getBytes(StandardCharsets.UTF_8);
                return org.springframework.messaging.support.MessageBuilder.createMessage(bytes, headers);
            }
        });
        return stomp;
    }

    private StompSession connectStomp(WebSocketStompClient client, String jwt) throws Exception {
        StompHeaders headers = new StompHeaders();
        if (jwt != null) {
            headers.add(HttpHeaders.AUTHORIZATION, "Bearer " + jwt);
        }
        return client.connectAsync(
                        "ws://localhost:" + port + "/ws",
                        new WebSocketHttpHeaders(),
                        headers,
                        new StompSessionHandlerAdapter() {}
                )
                .get(5, TimeUnit.SECONDS);
    }

    @Test
    void multiSessionRoomChatPresenceJoinLeaveReconnectAndDedup() throws Exception {
        RestClient http = client();

        // 1. Register Tenant A (Owner + Engineer + Viewer) and Tenant B
        AuthResponse ownerA = register(http, "owner-" + UUID.randomUUID() + "@acme.io", "Acme Room Org");
        UserView engineerUser = http.post().uri("/api/auth/members")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateMemberRequest("Eve Engineer", "eve-" + UUID.randomUUID() + "@acme.io", "Password123!", Role.ENGINEER))
                .retrieve()
                .body(UserView.class);
        assertNotNull(engineerUser);
        AuthResponse engineerA = login(http, engineerUser.email());

        AuthResponse ownerB = register(http, "owner-b-" + UUID.randomUUID() + "@beta.io", "Beta Org");

        IncidentView inc = http.post().uri("/api/v1/incidents")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CreateIncidentRequest(null, "Checkout DB Saturation Room", "Real-time collab test", IncidentSeverity.CRITICAL, null))
                .retrieve()
                .body(IncidentView.class);
        assertNotNull(inc);

        UUID tenantAId = ownerA.user().tenantId();
        String roomTopic = "/topic/tenants/" + tenantAId + "/incidents/" + inc.id();

        WebSocketStompClient stompClient1 = createStompClient();
        WebSocketStompClient stompClient2 = createStompClient();
        WebSocketStompClient stompClientUnauthorized = createStompClient();
        WebSocketStompClient stompClientCrossTenant = createStompClient();

        // 2. Unauthenticated WebSocket CONNECT fails
        assertThrows(Exception.class, () -> connectStomp(stompClientUnauthorized, null));

        StompSession session1 = connectStomp(stompClient1, ownerA.token());
        StompSession session2 = connectStomp(stompClient2, engineerA.token());
        StompSession sessionTenantB = connectStomp(stompClientCrossTenant, ownerB.token());

        BlockingQueue<RoomEventBroadcast> eventsForSession1 = new LinkedBlockingQueue<>();
        BlockingQueue<RoomEventBroadcast> eventsForSession2 = new LinkedBlockingQueue<>();
        BlockingQueue<RoomEventBroadcast> eventsForTenantB = new LinkedBlockingQueue<>();

        // 3. Cross-tenant SUBSCRIBE never receives room events (blocked by StompJwtChannelInterceptor)
        sessionTenantB.subscribe(roomTopic, jsonFrameHandler(eventsForTenantB));

        // 4. Both Tenant A sessions subscribe to the incident-specific room and join
        session1.subscribe(roomTopic, jsonFrameHandler(eventsForSession1));
        Thread.sleep(100);
        sendJson(session1, "/app/incidents/" + inc.id() + "/join", Map.of());
        awaitCondition(() -> eventsForSession1.stream().anyMatch(e -> "PARTICIPANT_JOINED".equals(e.action())), 4000);

        session2.subscribe(roomTopic, jsonFrameHandler(eventsForSession2));
        Thread.sleep(100);
        sendJson(session2, "/app/incidents/" + inc.id() + "/join", Map.of());
        awaitCondition(() -> eventsForSession1.stream()
                .anyMatch(e -> "PARTICIPANT_JOINED".equals(e.action())
                        && e.participants() != null
                        && e.participants().size() >= 2), 4000);

        // 5. Session 1 sends live STOMP chat with clientMessageId -> Session 2 receives it in real time
        String dupMsgId = "stomp-chat-" + UUID.randomUUID();
        Map<String, String> chatPayload = Map.of(
                "message", "Pool exhausted at 99%, rolling back retry limit",
                "clientMessageId", dupMsgId
        );
        sendJson(session1, "/app/incidents/" + inc.id() + "/chat", chatPayload);

        awaitCondition(() -> eventsForSession2.stream()
                .anyMatch(e -> "INCIDENT_CHAT".equals(e.action())
                        && e.latestEvent() != null
                        && e.latestEvent().message().contains("Pool exhausted at 99%")), 4000);

        // 6. Duplicate event protection over BOTH STOMP & concurrent REST using same clientMessageId
        sendJson(session1, "/app/incidents/" + inc.id() + "/chat", chatPayload);
        Thread.sleep(200);
        long matchingCount = eventRepository.findByIncidentIdAndTenantIdOrderByCreatedAtAsc(inc.id(), tenantAId).stream()
                .filter(e -> dupMsgId.equals(e.getClientMessageId()))
                .count();
        assertEquals(1, matchingCount, "Duplicate clientMessageId via STOMP must persist once");

        String concurrentCid = "rest-conc-" + UUID.randomUUID();
        ExecutorService exec = Executors.newFixedThreadPool(4);
        List<Callable<IncidentEventView>> calls = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            calls.add(() -> http.post().uri("/api/incidents/" + inc.id() + "/chat")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerA.token())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ChatMessageRequest("Concurrent duplicate retry msg", concurrentCid))
                    .retrieve()
                    .body(IncidentEventView.class));
        }
        List<Future<IncidentEventView>> futures = exec.invokeAll(calls);
        exec.shutdown();
        Set<UUID> returnedIds = new HashSet<>();
        for (Future<IncidentEventView> f : futures) {
            returnedIds.add(f.get(5, TimeUnit.SECONDS).id());
        }
        assertEquals(1, returnedIds.size(), "Concurrent REST retries with same clientMessageId must resolve to 1 event");

        // 7. Shared Investigation Notes + Optimistic Concurrency Conflict (409) + Broadcast
        SharedNotesView notesV0 = http.put().uri("/api/v1/incidents/" + inc.id() + "/room/shared-notes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new UpdateSharedNotesRequest("Confirmed upstream timeout storm in v2", -1L, "sn-1"))
                .retrieve()
                .body(SharedNotesView.class);
        assertNotNull(notesV0);
        assertEquals(0L, notesV0.version());
        awaitCondition(() -> eventsForSession2.stream()
                .anyMatch(e -> "SHARED_NOTES_UPDATED".equals(e.action())
                        && e.sharedNotes() != null
                        && e.sharedNotes().content().contains("v2")), 4000);

        SharedNotesView notesV1 = http.put().uri("/api/v1/incidents/" + inc.id() + "/room/shared-notes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new UpdateSharedNotesRequest("Confirmed upstream timeout storm in v2 + rollback", 0L, "sn-2"))
                .retrieve()
                .body(SharedNotesView.class);
        assertNotNull(notesV1);
        assertEquals(1L, notesV1.version());

        HttpClientErrorException conflictEx = assertThrows(HttpClientErrorException.class, () ->
                http.put().uri("/api/v1/incidents/" + inc.id() + "/room/shared-notes")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new UpdateSharedNotesRequest("Stale overwrite", 0L, "sn-stale"))
                        .retrieve()
                        .toBodilessEntity());
        assertEquals(HttpStatus.CONFLICT, conflictEx.getStatusCode());

        // 8. Live Status + Assignment Updates + Session 2 Disconnect -> PARTICIPANT_LEFT
        http.post().uri("/api/v1/incidents/" + inc.id() + "/assign")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new AssignIncidentRequest(engineerA.user().id()))
                .retrieve()
                .body(IncidentView.class);

        Instant cutoffBeforeDisconnect = Instant.now();
        session2.disconnect();
        awaitCondition(() -> eventsForSession1.stream()
                .anyMatch(e -> "PARTICIPANT_LEFT".equals(e.action())), 4000);

        // 9. While Session 2 is disconnected, Session 1 transitions incident status & posts follow-up note
        http.post().uri("/api/v1/incidents/" + inc.id() + "/acknowledge")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerA.token())
                .retrieve()
                .body(IncidentView.class);

        http.post().uri("/api/incidents/" + inc.id() + "/notes")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new InvestigationNoteRequest("Applied mitigation flag while Session 2 offline", "note-offline-1"))
                .retrieve()
                .body(IncidentEventView.class);

        // 10. Session 2 reconnects & pulls missed events via ?after=... delta catch-up
        StompSession reconnectedSession2 = connectStomp(stompClient2, engineerA.token());
        reconnectedSession2.subscribe(roomTopic, jsonFrameHandler(eventsForSession2));
        RoomStateView catchUpState = http.get()
                .uri("/api/v1/incidents/" + inc.id() + "/room?after=" + cutoffBeforeDisconnect.minusMillis(1))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerA.token())
                .retrieve()
                .body(RoomStateView.class);
        assertNotNull(catchUpState);
        assertEquals(IncidentStatus.ACKNOWLEDGED, catchUpState.incident().status());
        assertTrue(catchUpState.events().stream().anyMatch(e -> e.message().contains("Applied mitigation flag")));

        // Verify Tenant B received ZERO frames across the entire test (and server closed its rejected session)
        assertTrue(eventsForTenantB.isEmpty(), "Cross-tenant session must receive 0 room frames");

        // 11. Stale heartbeat presence cleanup
        RoomParticipantView staleParticipant = http.post()
                .uri("/api/v1/incidents/" + inc.id() + "/room/join")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerA.token())
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RoomHeartbeatRequest("stale-rest-session"))
                .retrieve()
                .body(RoomParticipantView[].class)[0];
        assertNotNull(staleParticipant);
        int evicted = roomService.evictStaleParticipantsBefore(Instant.now().plusSeconds(5));
        assertTrue(evicted >= 1, "Stale participant cleanup should remove expired sessions");

        if (reconnectedSession2.isConnected()) reconnectedSession2.disconnect();
        if (session1.isConnected()) session1.disconnect();
        if (sessionTenantB.isConnected()) sessionTenantB.disconnect();
    }

    private void sendJson(StompSession session, String destination, Object body) throws Exception {
        StompHeaders headers = new StompHeaders();
        headers.setDestination(destination);
        headers.setContentType(MediaType.APPLICATION_JSON);
        session.send(headers, objectMapper.writeValueAsBytes(body));
    }

    private StompFrameHandler jsonFrameHandler(BlockingQueue<RoomEventBroadcast> queue) {
        return new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                if (payload instanceof byte[] bytes) {
                    try {
                        queue.add(objectMapper.readValue(new String(bytes, StandardCharsets.UTF_8), RoomEventBroadcast.class));
                    } catch (Exception ignored) {
                    }
                }
            }
        };
    }

    private AuthResponse register(RestClient http, String email, String orgName) {
        return http.post().uri("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RegisterRequest(orgName, "Alice Owner", email, "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
    }

    private AuthResponse login(RestClient http, String email) {
        return http.post().uri("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new LoginRequest(email, "Password123!"))
                .retrieve()
                .body(AuthResponse.class);
    }

    private void awaitCondition(Callable<Boolean> condition, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (Boolean.TRUE.equals(condition.call())) {
                return;
            }
            Thread.sleep(60);
        }
        fail("Timed out waiting for WebSocket condition after " + timeoutMs + "ms");
    }
}
