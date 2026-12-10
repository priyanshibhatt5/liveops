package com.liveops.service;

import com.liveops.security.LiveOpsPrincipal;
import com.liveops.web.dto.OperationsDtos.OnlineResponderView;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "true")
public class RedisPresenceService implements PresenceService {

    private static final Duration TTL = Duration.ofSeconds(45);
    private final StringRedisTemplate redisTemplate;

    public RedisPresenceService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void heartbeat(LiveOpsPrincipal principal) {
        String key = "liveops:presence:" + principal.tenantId() + ":" + principal.userId();
        String value = principal.fullName() + "|" + principal.role().name() + "|" + Instant.now();
        redisTemplate.opsForValue().set(key, value, TTL);
    }

    @Override
    public List<OnlineResponderView> listOnline(UUID tenantId) {
        String pattern = "liveops:presence:" + tenantId + ":*";
        Set<String> keys = redisTemplate.keys(pattern);
        if (keys == null || keys.isEmpty()) return List.of();

        List<OnlineResponderView> result = new ArrayList<>();
        for (String key : keys) {
            String value = redisTemplate.opsForValue().get(key);
            if (value == null) continue;
            String[] parts = value.split("\\|", 3);
            if (parts.length < 3) continue;
            String userIdStr = key.substring(key.lastIndexOf(':') + 1);
            result.add(new OnlineResponderView(
                    UUID.fromString(userIdStr),
                    parts[0],
                    parts[1],
                    Instant.parse(parts[2])
            ));
        }
        return result;
    }
}
