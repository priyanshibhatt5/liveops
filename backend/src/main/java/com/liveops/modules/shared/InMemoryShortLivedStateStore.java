package com.liveops.modules.shared;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryShortLivedStateStore implements ShortLivedStateStore {

    private final ConcurrentHashMap<String, Instant> entries = new ConcurrentHashMap<>();

    @Override
    public boolean putIfAbsent(String key, String value, Duration ttl) {
        Instant now = Instant.now();
        evictIfNeeded(now);
        Instant expiresAt = now.plus(ttl);
        Boolean[] inserted = {false};
        entries.compute(key, (k, existingExp) -> {
            if (existingExp == null || existingExp.isBefore(now)) {
                inserted[0] = true;
                return expiresAt;
            }
            return existingExp;
        });
        return inserted[0];
    }

    @Override
    public boolean contains(String key) {
        Instant now = Instant.now();
        Instant exp = entries.get(key);
        if (exp == null) {
            return false;
        }
        if (exp.isBefore(now)) {
            entries.remove(key, exp);
            return false;
        }
        return true;
    }

    private void evictIfNeeded(Instant now) {
        if (entries.size() > 2000) {
            for (Map.Entry<String, Instant> entry : entries.entrySet()) {
                if (entry.getValue().isBefore(now)) {
                    entries.remove(entry.getKey(), entry.getValue());
                }
            }
        }
    }
}
