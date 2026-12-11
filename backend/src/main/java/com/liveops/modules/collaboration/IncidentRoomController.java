package com.liveops.modules.collaboration;

import com.liveops.domain.Role;
import com.liveops.modules.collaboration.CollaborationDtos.*;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.IncidentService;
import com.liveops.web.dto.IncidentDtos.ChatMessageRequest;
import com.liveops.web.dto.IncidentDtos.InvestigationNoteRequest;
import jakarta.validation.Valid;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.messaging.SessionSubscribeEvent;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@RestController
public class IncidentRoomController {

    private final IncidentRoomService roomService;
    private final IncidentService incidentService;
    private final Map<String, UUID> roomBySubscription = new ConcurrentHashMap<>();

    public IncidentRoomController(IncidentRoomService roomService, IncidentService incidentService) {
        this.roomService = roomService;
        this.incidentService = incidentService;
    }

    // --- REST Collaboration Endpoints ---

    @GetMapping({"/api/incidents/{incidentId}/room", "/api/v1/incidents/{incidentId}/room"})
    public RoomStateView getRoomState(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @RequestParam(required = false) Instant after
    ) {
        return roomService.getRoomState(principal.tenantId(), incidentId, after);
    }

    @PostMapping({"/api/incidents/{incidentId}/room/join", "/api/v1/incidents/{incidentId}/room/join"})
    public List<RoomParticipantView> joinRoomRest(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @RequestBody(required = false) RoomHeartbeatRequest request
    ) {
        return roomService.joinRoom(principal, incidentId, request != null ? request.sessionId() : null);
    }

    @PostMapping({"/api/incidents/{incidentId}/room/heartbeat", "/api/v1/incidents/{incidentId}/room/heartbeat"})
    public List<RoomParticipantView> heartbeatRest(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @RequestBody(required = false) RoomHeartbeatRequest request
    ) {
        return roomService.heartbeatRoom(principal, incidentId, request != null ? request.sessionId() : null);
    }

    @PostMapping({"/api/incidents/{incidentId}/room/leave", "/api/v1/incidents/{incidentId}/room/leave"})
    public List<RoomParticipantView> leaveRoomRest(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @RequestBody(required = false) RoomHeartbeatRequest request
    ) {
        return roomService.leaveRoom(principal, incidentId, request != null ? request.sessionId() : null);
    }

    @PutMapping({"/api/incidents/{incidentId}/room/shared-notes", "/api/v1/incidents/{incidentId}/room/shared-notes"})
    @PreAuthorize("hasAnyRole('ORGANIZATION_OWNER', 'ADMIN', 'ENGINEER')")
    public SharedNotesView updateSharedNotesRest(
            @AuthenticationPrincipal LiveOpsPrincipal principal,
            @PathVariable UUID incidentId,
            @Valid @RequestBody UpdateSharedNotesRequest request
    ) {
        return roomService.updateSharedNotes(principal, incidentId, request);
    }

    // --- STOMP WebSocket Endpoints (/app/incidents/{incidentId}/...) ---

    @MessageMapping("/incidents/{incidentId}/join")
    public void joinStomp(
            @DestinationVariable UUID incidentId,
            Principal userPrincipal,
            @Header("simpSessionId") String sessionId
    ) {
        LiveOpsPrincipal principal = extractPrincipal(userPrincipal);
        roomService.joinRoom(principal, incidentId, sessionId);
    }

    @MessageMapping("/incidents/{incidentId}/leave")
    public void leaveStomp(
            @DestinationVariable UUID incidentId,
            Principal userPrincipal,
            @Header("simpSessionId") String sessionId
    ) {
        LiveOpsPrincipal principal = extractPrincipal(userPrincipal);
        roomService.leaveRoom(principal, incidentId, sessionId);
    }

    @MessageMapping("/incidents/{incidentId}/heartbeat")
    public void heartbeatStomp(
            @DestinationVariable UUID incidentId,
            Principal userPrincipal,
            @Header("simpSessionId") String sessionId
    ) {
        LiveOpsPrincipal principal = extractPrincipal(userPrincipal);
        roomService.heartbeatRoom(principal, incidentId, sessionId);
    }

    @MessageMapping("/incidents/{incidentId}/chat")
    public void chatStomp(
            @DestinationVariable UUID incidentId,
            @Payload ChatMessageRequest payload,
            Principal userPrincipal
    ) {
        LiveOpsPrincipal principal = requireMutatingPrincipal(userPrincipal);
        if (payload == null || payload.message() == null || payload.message().isBlank()) {
            return;
        }
        incidentService.postChatMessage(principal, incidentId, payload.message(), payload.clientMessageId());
    }

    @MessageMapping("/incidents/{incidentId}/note")
    public void noteStomp(
            @DestinationVariable UUID incidentId,
            @Payload InvestigationNoteRequest payload,
            Principal userPrincipal
    ) {
        LiveOpsPrincipal principal = requireMutatingPrincipal(userPrincipal);
        if (payload == null || payload.note() == null || payload.note().isBlank()) {
            return;
        }
        incidentService.addInvestigationNote(principal, incidentId, payload.note(), payload.clientMessageId());
    }

    @MessageMapping("/incidents/{incidentId}/shared-notes")
    public void sharedNotesStomp(
            @DestinationVariable UUID incidentId,
            @Payload UpdateSharedNotesRequest payload,
            Principal userPrincipal
    ) {
        LiveOpsPrincipal principal = requireMutatingPrincipal(userPrincipal);
        if (payload == null || payload.content() == null) {
            return;
        }
        roomService.updateSharedNotes(principal, incidentId, payload);
    }

    // --- WebSocket Session Lifecycle Listeners ---

    @EventListener
    public void onSessionSubscribe(SessionSubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        UUID incidentId = parseRoomIncidentId(accessor.getDestination());
        if (incidentId == null || accessor.getSessionId() == null) {
            return;
        }
        LiveOpsPrincipal principal = extractPrincipalNullable(accessor.getUser());
        if (principal != null && accessor.getSubscriptionId() != null) {
            roomBySubscription.put(accessor.getSessionId() + ":" + accessor.getSubscriptionId(), incidentId);
        }
    }

    @EventListener
    public void onSessionUnsubscribe(SessionUnsubscribeEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        String sessionId = accessor.getSessionId();
        String subId = accessor.getSubscriptionId();
        if (sessionId == null || subId == null) {
            return;
        }
        UUID incidentId = roomBySubscription.remove(sessionId + ":" + subId);
        LiveOpsPrincipal principal = extractPrincipalNullable(accessor.getUser());
        if (incidentId != null && principal != null) {
            roomService.leaveRoom(principal, incidentId, sessionId);
        }
    }

    @EventListener
    public void onSessionDisconnect(SessionDisconnectEvent event) {
        String prefix = event.getSessionId() + ":";
        roomBySubscription.keySet().removeIf(k -> k.startsWith(prefix));
        roomService.handleSessionDisconnected(event.getSessionId());
    }

    private static UUID parseRoomIncidentId(String destination) {
        if (destination == null || !destination.startsWith("/topic/tenants/")) {
            return null;
        }
        String remainder = destination.substring("/topic/tenants/".length());
        String[] parts = remainder.split("/");
        if (parts.length == 3 && "incidents".equals(parts[1])) {
            try {
                return UUID.fromString(parts[2]);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    private static LiveOpsPrincipal requireMutatingPrincipal(Principal userPrincipal) {
        LiveOpsPrincipal principal = extractPrincipal(userPrincipal);
        if (principal.role() == Role.VIEWER) {
            throw new AccessDeniedException("VIEWER role cannot mutate incident room");
        }
        return principal;
    }

    private static LiveOpsPrincipal extractPrincipal(Principal userPrincipal) {
        LiveOpsPrincipal p = extractPrincipalNullable(userPrincipal);
        if (p == null) {
            throw new AccessDeniedException("Unauthenticated STOMP session");
        }
        return p;
    }

    private static LiveOpsPrincipal extractPrincipalNullable(Principal userPrincipal) {
        if (userPrincipal instanceof UsernamePasswordAuthenticationToken token
                && token.getPrincipal() instanceof LiveOpsPrincipal principal) {
            return principal;
        }
        return null;
    }
}
