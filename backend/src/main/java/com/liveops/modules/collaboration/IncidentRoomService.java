package com.liveops.modules.collaboration;

import com.liveops.domain.Incident;
import com.liveops.domain.IncidentEvent;
import com.liveops.domain.IncidentEventType;
import com.liveops.modules.audit.AuditService;
import com.liveops.modules.collaboration.CollaborationDtos.*;
import com.liveops.modules.shared.ShortLivedStateStore;
import com.liveops.repository.IncidentEventRepository;
import com.liveops.repository.IncidentRepository;
import com.liveops.security.LiveOpsPrincipal;
import com.liveops.service.ConflictException;
import com.liveops.service.IncidentService;
import com.liveops.service.NotFoundException;
import com.liveops.service.RealtimeBroadcaster;
import com.liveops.web.dto.IncidentDtos.IncidentEventView;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class IncidentRoomService {

    public static final Duration PRESENCE_TTL = Duration.ofSeconds(45);

    private final IncidentRepository incidentRepository;
    private final IncidentEventRepository eventRepository;
    private final IncidentSharedNoteRepository sharedNoteRepository;
    private final IncidentRoomPresenceStore presenceStore;
    private final ShortLivedStateStore shortLivedStateStore;
    private final IncidentService incidentService;
    private final RealtimeBroadcaster broadcaster;
    private final AuditService auditService;
    private final TransactionTemplate requiresNewTx;

    public IncidentRoomService(
            IncidentRepository incidentRepository,
            IncidentEventRepository eventRepository,
            IncidentSharedNoteRepository sharedNoteRepository,
            IncidentRoomPresenceStore presenceStore,
            ShortLivedStateStore shortLivedStateStore,
            IncidentService incidentService,
            RealtimeBroadcaster broadcaster,
            AuditService auditService,
            PlatformTransactionManager transactionManager
    ) {
        this.incidentRepository = incidentRepository;
        this.eventRepository = eventRepository;
        this.sharedNoteRepository = sharedNoteRepository;
        this.presenceStore = presenceStore;
        this.shortLivedStateStore = shortLivedStateStore;
        this.incidentService = incidentService;
        this.broadcaster = broadcaster;
        this.auditService = auditService;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(readOnly = true)
    public RoomStateView getRoomState(UUID tenantId, UUID incidentId, Instant after) {
        IncidentView incident = incidentService.getIncident(tenantId, incidentId);
        List<IncidentEventView> events = incidentService.listEvents(tenantId, incidentId, after);
        SharedNotesView sharedNotes = getOrEmptySharedNotes(tenantId, incidentId);
        List<RoomParticipantView> participants = presenceStore.listParticipants(tenantId, incidentId);
        return new RoomStateView(incident, events, sharedNotes, participants, Instant.now());
    }

    @Transactional
    public List<RoomParticipantView> joinRoom(LiveOpsPrincipal principal, UUID incidentId, String rawSessionId) {
        Incident incident = incidentRepository.findByIdAndTenantId(incidentId, principal.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        String sessionId = resolveSessionId(principal, rawSessionId);
        Instant now = Instant.now();
        RoomParticipantView participant = new RoomParticipantView(
                principal.tenantId(),
                incident.getId(),
                principal.userId(),
                principal.fullName(),
                principal.role().name(),
                sessionId,
                now,
                now
        );

        boolean newlyJoined = presenceStore.upsertParticipant(participant, PRESENCE_TTL);
        List<RoomParticipantView> participants = presenceStore.listParticipants(principal.tenantId(), incident.getId());
        if (newlyJoined) {
            IncidentEvent event = eventRepository.save(new IncidentEvent(
                    UUID.randomUUID(),
                    principal.tenantId(),
                    incident.getId(),
                    principal.userId(),
                    principal.fullName(),
                    IncidentEventType.PARTICIPANT_JOINED,
                    principal.fullName() + " joined incident room",
                    now
            ));
            broadcastRoom(
                    principal.tenantId(),
                    incident.getId(),
                    "PARTICIPANT_JOINED",
                    incidentService.getIncident(principal.tenantId(), incident.getId()),
                    toEventView(event),
                    null,
                    participants,
                    participant
            );
        }
        return participants;
    }

    @Transactional
    public List<RoomParticipantView> heartbeatRoom(LiveOpsPrincipal principal, UUID incidentId, String rawSessionId) {
        incidentRepository.findByIdAndTenantId(incidentId, principal.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        String sessionId = resolveSessionId(principal, rawSessionId);
        Instant now = Instant.now();
        RoomParticipantView participant = new RoomParticipantView(
                principal.tenantId(),
                incidentId,
                principal.userId(),
                principal.fullName(),
                principal.role().name(),
                sessionId,
                now,
                now
        );
        boolean newlyJoined = presenceStore.upsertParticipant(participant, PRESENCE_TTL);
        List<RoomParticipantView> participants = presenceStore.listParticipants(principal.tenantId(), incidentId);
        if (newlyJoined) {
            broadcastRoom(
                    principal.tenantId(),
                    incidentId,
                    "PARTICIPANT_JOINED",
                    incidentService.getIncident(principal.tenantId(), incidentId),
                    null,
                    null,
                    participants,
                    participant
            );
        }
        return participants;
    }

    @Transactional
    public List<RoomParticipantView> leaveRoom(LiveOpsPrincipal principal, UUID incidentId, String rawSessionId) {
        incidentRepository.findByIdAndTenantId(incidentId, principal.tenantId())
                .orElseThrow(() -> new NotFoundException("Incident not found"));
        String sessionId = resolveSessionId(principal, rawSessionId);
        var removed = presenceStore.removeParticipant(principal.tenantId(), incidentId, sessionId);
        List<RoomParticipantView> participants = presenceStore.listParticipants(principal.tenantId(), incidentId);
        removed.ifPresent(actor -> emitLeftEvent(actor, participants, "left incident room"));
        return participants;
    }

    @Transactional
    public void handleSessionDisconnected(String sessionId) {
        List<RoomParticipantView> removedRooms = presenceStore.removeAllBySession(sessionId);
        for (RoomParticipantView removed : removedRooms) {
            List<RoomParticipantView> remaining = presenceStore.listParticipants(removed.tenantId(), removed.incidentId());
            emitLeftEvent(removed, remaining, "disconnected from incident room");
        }
    }

    @Scheduled(fixedDelay = 15000)
    @Transactional
    public void evictStaleParticipants() {
        evictStaleParticipantsBefore(Instant.now().minus(PRESENCE_TTL));
    }

    @Transactional
    public int evictStaleParticipantsBefore(Instant cutoff) {
        List<RoomParticipantView> evicted = presenceStore.evictStale(cutoff);
        for (RoomParticipantView p : evicted) {
            List<RoomParticipantView> remaining = presenceStore.listParticipants(p.tenantId(), p.incidentId());
            emitLeftEvent(p, remaining, "session timed out (stale heartbeat)");
        }
        return evicted.size();
    }

    @Transactional
    public SharedNotesView updateSharedNotes(
            LiveOpsPrincipal principal,
            UUID incidentId,
            UpdateSharedNotesRequest request
    ) {
        UUID tenantId = principal.tenantId();
        incidentRepository.findByIdAndTenantId(incidentId, tenantId)
                .orElseThrow(() -> new NotFoundException("Incident not found"));

        String clientMessageId = (request.clientMessageId() != null && !request.clientMessageId().isBlank())
                ? request.clientMessageId().trim()
                : null;
        if (clientMessageId != null) {
            if (eventRepository.findByTenantIdAndIncidentIdAndClientMessageId(tenantId, incidentId, clientMessageId).isPresent()) {
                return getOrEmptySharedNotes(tenantId, incidentId);
            }
            shortLivedStateStore.putIfAbsent("shared_note:" + tenantId + ":" + incidentId + ":" + clientMessageId, "1", Duration.ofMinutes(10));
        }

        Instant now = Instant.now();
        IncidentSharedNote note = sharedNoteRepository.findByTenantIdAndIncidentId(tenantId, incidentId)
                .orElse(null);

        if (note != null && request.expectedVersion() != null && note.getVersion() != request.expectedVersion()) {
            throw new ConflictException("Shared notes modified concurrently (expected v" + request.expectedVersion()
                    + ", current v" + note.getVersion() + ")");
        }

        if (note == null) {
            if (request.expectedVersion() != null && request.expectedVersion() != -1L) {
                throw new ConflictException("Shared notes version mismatch (expected v" + request.expectedVersion() + ")");
            }
            note = new IncidentSharedNote(
                    UUID.randomUUID(),
                    tenantId,
                    incidentId,
                    request.content(),
                    principal.userId(),
                    principal.fullName(),
                    now
            );
        } else {
            note.update(request.content(), principal.userId(), principal.fullName(), now);
        }

        IncidentSharedNote saved;
        try {
            saved = sharedNoteRepository.saveAndFlush(note);
        } catch (ObjectOptimisticLockingFailureException ex) {
            throw new ConflictException("Shared notes updated concurrently by another responder");
        }

        IncidentEvent savedEvt = saveSharedNoteEvent(tenantId, incidentId, principal, clientMessageId, now);
        SharedNotesView notesView = toNotesView(saved);
        List<RoomParticipantView> participants = presenceStore.listParticipants(tenantId, incidentId);

        auditService.record(
                tenantId,
                principal.userId(),
                principal.email(),
                "INCIDENT_SHARED_NOTES_UPDATED",
                "INCIDENT",
                incidentId.toString(),
                "Shared notes version=" + saved.getVersion()
        );

        broadcastRoom(
                tenantId,
                incidentId,
                "SHARED_NOTES_UPDATED",
                incidentService.getIncident(tenantId, incidentId),
                savedEvt != null ? toEventView(savedEvt) : null,
                notesView,
                participants,
                null
        );
        return notesView;
    }

    private IncidentEvent saveSharedNoteEvent(
            UUID tenantId,
            UUID incidentId,
            LiveOpsPrincipal principal,
            String clientMessageId,
            Instant now
    ) {
        if (clientMessageId == null) {
            return eventRepository.save(new IncidentEvent(
                    UUID.randomUUID(), tenantId, incidentId, principal.userId(), principal.fullName(),
                    IncidentEventType.SHARED_NOTES_UPDATED, principal.fullName() + " updated shared investigation notes", now));
        }
        try {
            return requiresNewTx.execute(status -> eventRepository.saveAndFlush(new IncidentEvent(
                    UUID.randomUUID(), tenantId, incidentId, principal.userId(), principal.fullName(),
                    IncidentEventType.SHARED_NOTES_UPDATED, principal.fullName() + " updated shared investigation notes",
                    clientMessageId, null, now)));
        } catch (DataIntegrityViolationException ex) {
            return null;
        }
    }

    private void emitLeftEvent(RoomParticipantView actor, List<RoomParticipantView> remaining, String reasonText) {
        if (incidentRepository.findByIdAndTenantId(actor.incidentId(), actor.tenantId()).isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        IncidentEvent event = eventRepository.save(new IncidentEvent(
                UUID.randomUUID(),
                actor.tenantId(),
                actor.incidentId(),
                actor.userId(),
                actor.fullName(),
                IncidentEventType.PARTICIPANT_LEFT,
                actor.fullName() + " " + reasonText,
                now
        ));
        broadcastRoom(
                actor.tenantId(),
                actor.incidentId(),
                "PARTICIPANT_LEFT",
                incidentService.getIncident(actor.tenantId(), actor.incidentId()),
                toEventView(event),
                null,
                remaining,
                actor
        );
    }

    private SharedNotesView getOrEmptySharedNotes(UUID tenantId, UUID incidentId) {
        return sharedNoteRepository.findByTenantIdAndIncidentId(tenantId, incidentId)
                .map(this::toNotesView)
                .orElseGet(() -> new SharedNotesView(incidentId, "", null, null, -1L, null));
    }

    private void broadcastRoom(
            UUID tenantId,
            UUID incidentId,
            String action,
            IncidentView incident,
            IncidentEventView latestEvent,
            SharedNotesView sharedNotes,
            List<RoomParticipantView> participants,
            RoomParticipantView actor
    ) {
        broadcaster.broadcast(
                "/topic/tenants/" + tenantId + "/incidents/" + incidentId,
                new RoomEventBroadcast(
                        action,
                        incidentId,
                        incident,
                        latestEvent,
                        sharedNotes,
                        participants,
                        actor,
                        Instant.now()
                )
        );
    }

    private SharedNotesView toNotesView(IncidentSharedNote entity) {
        return new SharedNotesView(
                entity.getIncidentId(),
                entity.getContent(),
                entity.getUpdatedById(),
                entity.getUpdatedByName(),
                entity.getVersion(),
                entity.getUpdatedAt()
        );
    }

    private IncidentEventView toEventView(IncidentEvent event) {
        return new IncidentEventView(
                event.getId(),
                event.getIncidentId(),
                event.getActorId(),
                event.getActorName(),
                event.getEventType(),
                event.getMessage(),
                event.getCreatedAt()
        );
    }

    private static String resolveSessionId(LiveOpsPrincipal principal, String rawSessionId) {
        if (rawSessionId != null && !rawSessionId.isBlank()) {
            return rawSessionId.trim();
        }
        return "rest-" + principal.userId();
    }
}
