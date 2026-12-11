package com.liveops.modules.collaboration;

import com.liveops.web.dto.IncidentDtos.IncidentEventView;
import com.liveops.web.dto.IncidentDtos.IncidentView;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class CollaborationDtos {

    private CollaborationDtos() {
    }

    public record RoomParticipantView(
            UUID tenantId,
            UUID incidentId,
            UUID userId,
            String fullName,
            String role,
            String sessionId,
            Instant joinedAt,
            Instant lastSeenAt
    ) {}

    public record SharedNotesView(
            UUID incidentId,
            String content,
            UUID updatedById,
            String updatedByName,
            long version,
            Instant updatedAt
    ) {}

    public record UpdateSharedNotesRequest(
            @NotNull @Size(max = 16000) String content,
            Long expectedVersion,
            @Size(max = 120) String clientMessageId
    ) {}

    public record RoomHeartbeatRequest(
            @Size(max = 120) String sessionId
    ) {}

    public record RoomStateView(
            IncidentView incident,
            List<IncidentEventView> events,
            SharedNotesView sharedNotes,
            List<RoomParticipantView> participants,
            Instant serverTime
    ) {}

    public record RoomEventBroadcast(
            String action,
            UUID incidentId,
            IncidentView incident,
            IncidentEventView latestEvent,
            SharedNotesView sharedNotes,
            List<RoomParticipantView> participants,
            RoomParticipantView actor,
            Instant timestamp
    ) {}
}
