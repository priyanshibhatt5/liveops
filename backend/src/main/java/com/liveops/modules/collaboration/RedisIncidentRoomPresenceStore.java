package com.liveops.modules.collaboration;

import com.liveops.modules.collaboration.CollaborationDtos.RoomParticipantView;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Component
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "true")
public class RedisIncidentRoomPresenceStore implements IncidentRoomPresenceStore {

    private static final String KEY_PREFIX = "liveops:room:presence:";
    private static final String SESSION_INDEX_PREFIX = "liveops:room:session:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisIncidentRoomPresenceStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean upsertParticipant(RoomParticipantView participant, Duration ttl) {
        String key = KEY_PREFIX + participant.tenantId() + ":" + participant.incidentId() + ":" + participant.sessionId();
        boolean existed = Boolean.TRUE.equals(redisTemplate.hasKey(key));
        RoomParticipantView toStore = participant;
        if (existed) {
            String existingRaw = redisTemplate.opsForValue().get(key);
            if (existingRaw != null) {
                try {
                    RoomParticipantView prev = objectMapper.readValue(existingRaw, RoomParticipantView.class);
                    toStore = new RoomParticipantView(
                            prev.tenantId(), prev.incidentId(), participant.userId(), participant.fullName(),
                            participant.role(), prev.sessionId(), prev.joinedAt(), participant.lastSeenAt());
                } catch (Exception ignored) {
                }
            }
        }
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(toStore), ttl);
            String sessKey = SESSION_INDEX_PREFIX + participant.sessionId();
            redisTemplate.opsForSet().add(sessKey, key);
            redisTemplate.expire(sessKey, ttl);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to persist room presence in Redis", ex);
        }
        return !existed;
    }

    @Override
    public Optional<RoomParticipantView> removeParticipant(UUID tenantId, UUID incidentId, String sessionId) {
        String key = KEY_PREFIX + tenantId + ":" + incidentId + ":" + sessionId;
        String raw = redisTemplate.opsForValue().getAndDelete(key);
        redisTemplate.opsForSet().remove(SESSION_INDEX_PREFIX + sessionId, key);
        return parse(raw);
    }

    @Override
    public List<RoomParticipantView> removeAllBySession(String sessionId) {
        String sessKey = SESSION_INDEX_PREFIX + sessionId;
        Set<String> memberKeys = redisTemplate.opsForSet().members(sessKey);
        if (memberKeys == null || memberKeys.isEmpty()) {
            return List.of();
        }
        List<RoomParticipantView> removed = new ArrayList<>();
        for (String key : memberKeys) {
            parse(redisTemplate.opsForValue().getAndDelete(key)).ifPresent(removed::add);
        }
        redisTemplate.delete(sessKey);
        return removed;
    }

    @Override
    public List<RoomParticipantView> listParticipants(UUID tenantId, UUID incidentId) {
        Set<String> keys = redisTemplate.keys(KEY_PREFIX + tenantId + ":" + incidentId + ":*");
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        List<RoomParticipantView> out = new ArrayList<>();
        for (String key : keys) {
            parse(redisTemplate.opsForValue().get(key)).ifPresent(out::add);
        }
        out.sort(Comparator.comparing(RoomParticipantView::joinedAt));
        return out;
    }

    @Override
    public List<RoomParticipantView> evictStale(Instant cutoff) {
        // Redis keys expire automatically by TTL; check any remaining stale entries gracefully
        Set<String> keys = redisTemplate.keys(KEY_PREFIX + "*");
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        List<RoomParticipantView> evicted = new ArrayList<>();
        for (String key : keys) {
            Optional<RoomParticipantView> maybe = parse(redisTemplate.opsForValue().get(key));
            if (maybe.isPresent() && maybe.get().lastSeenAt().isBefore(cutoff)) {
                redisTemplate.delete(key);
                evicted.add(maybe.get());
            }
        }
        return evicted;
    }

    private Optional<RoomParticipantView> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(objectMapper.readValue(raw, RoomParticipantView.class));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }
}
