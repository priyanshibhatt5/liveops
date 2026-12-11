package com.liveops.modules.collaboration;

import com.liveops.modules.collaboration.CollaborationDtos.RoomParticipantView;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IncidentRoomPresenceStore {

    /** Returns true if this session newly joined the room. */
    boolean upsertParticipant(RoomParticipantView participant, Duration ttl);

    Optional<RoomParticipantView> removeParticipant(UUID tenantId, UUID incidentId, String sessionId);

    List<RoomParticipantView> removeAllBySession(String sessionId);

    List<RoomParticipantView> listParticipants(UUID tenantId, UUID incidentId);

    List<RoomParticipantView> evictStale(Instant cutoff);
}
