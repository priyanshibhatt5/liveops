package com.liveops.modules.shared;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryRateLimiter implements RateLimiter {

    private static final class WindowBucket {
        volatile long epochMinute;
        final AtomicInteger count = new AtomicInteger(0);

        WindowBucket(long epochMinute) {
            this.epochMinute = epochMinute;
        }
    }

    private final Map<String, WindowBucket> buckets = new ConcurrentHashMap<>();

    @Override
    public RateLimitDecision tryConsume(String bucketKey, int limitPerMinute) {
        long currentMinute = Instant.now().getEpochSecond() / 60L;
        long secondsRemaining = 60L - (Instant.now().getEpochSecond() % 60L);

        WindowBucket bucket = buckets.compute(bucketKey, (k, existing) -> {
            if (existing == null || existing.epochMinute != currentMinute) {
                return new WindowBucket(currentMinute);
            }
            return existing;
        });

        int used = bucket.count.incrementAndGet();
        boolean allowed = used <= limitPerMinute;
        int remaining = Math.max(0, limitPerMinute - used);
        return new RateLimitDecision(allowed, remaining, allowed ? 0L : secondsRemaining);
    }
}
