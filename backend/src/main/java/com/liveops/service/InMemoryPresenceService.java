package com.liveops.service;

import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.OperationsDtos.OnlineResponderView;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryPresenceService implements PresenceService {

    private static final long TTL_SECONDS = 45;
    private final Map<UUID, Map<UUID, OnlineResponderView>> tenantResponders = new ConcurrentHashMap<>();

    @Override
    public void heartbeat(LiveOpsPrincipal principal) {
        tenantResponders
                .computeIfAbsent(principal.tenantId(), ignored -> new ConcurrentHashMap<>())
                .put(principal.userId(), new OnlineResponderView(
                        principal.userId(),
                        principal.fullName(),
                        principal.role().name(),
                        Instant.now()
                ));
    }

    @Override
    public List<OnlineResponderView> listOnline(UUID tenantId) {
        Map<UUID, OnlineResponderView> map = tenantResponders.get(tenantId);
        if (map == null) return List.of();
        Instant cutoff = Instant.now().minusSeconds(TTL_SECONDS);
        map.entrySet().removeIf(e -> e.getValue().lastSeenAt().isBefore(cutoff));
        return List.copyOf(map.values());
    }
}
