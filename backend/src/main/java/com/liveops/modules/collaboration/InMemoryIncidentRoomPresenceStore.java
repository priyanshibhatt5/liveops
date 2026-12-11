package com.liveops.modules.collaboration;

import com.liveops.modules.collaboration.CollaborationDtos.RoomParticipantView;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryIncidentRoomPresenceStore implements IncidentRoomPresenceStore {

    private final ConcurrentHashMap<String, RoomParticipantView> participantsByCompositeKey = new ConcurrentHashMap<>();

    @Override
    public boolean upsertParticipant(RoomParticipantView participant, Duration ttl) {
        String key = compositeKey(participant.tenantId(), participant.incidentId(), participant.sessionId());
        boolean[] newlyJoined = {false};
        participantsByCompositeKey.compute(key, (k, existing) -> {
            if (existing == null) {
                newlyJoined[0] = true;
                return participant;
            }
            return new RoomParticipantView(
                    existing.tenantId(),
                    existing.incidentId(),
                    participant.userId(),
                    participant.fullName(),
                    participant.role(),
                    existing.sessionId(),
                    existing.joinedAt(),
                    participant.lastSeenAt()
            );
        });
        return newlyJoined[0];
    }

    @Override
    public Optional<RoomParticipantView> removeParticipant(UUID tenantId, UUID incidentId, String sessionId) {
        return Optional.ofNullable(participantsByCompositeKey.remove(compositeKey(tenantId, incidentId, sessionId)));
    }

    @Override
    public List<RoomParticipantView> removeAllBySession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return List.of();
        }
        List<RoomParticipantView> removed = new ArrayList<>();
        Iterator<Map.Entry<String, RoomParticipantView>> it = participantsByCompositeKey.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, RoomParticipantView> entry = it.next();
            if (sessionId.equals(entry.getValue().sessionId())) {
                if (participantsByCompositeKey.remove(entry.getKey(), entry.getValue())) {
                    removed.add(entry.getValue());
                }
            }
        }
        return removed;
    }

    @Override
    public List<RoomParticipantView> listParticipants(UUID tenantId, UUID incidentId) {
        return participantsByCompositeKey.values().stream()
                .filter(p -> p.tenantId().equals(tenantId) && p.incidentId().equals(incidentId))
                .sorted(Comparator.comparing(RoomParticipantView::joinedAt))
                .toList();
    }

    @Override
    public List<RoomParticipantView> evictStale(Instant cutoff) {
        List<RoomParticipantView> evicted = new ArrayList<>();
        for (Map.Entry<String, RoomParticipantView> entry : participantsByCompositeKey.entrySet()) {
            RoomParticipantView p = entry.getValue();
            if (p.lastSeenAt().isBefore(cutoff) && participantsByCompositeKey.remove(entry.getKey(), p)) {
                evicted.add(p);
            }
        }
        return evicted;
    }

    private static String compositeKey(UUID tenantId, UUID incidentId, String sessionId) {
        return tenantId + "|" + incidentId + "|" + sessionId;
    }
}
