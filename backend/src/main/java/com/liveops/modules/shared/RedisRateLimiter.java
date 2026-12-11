package com.liveops.modules.shared;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

@Component
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "true")
public class RedisRateLimiter implements RateLimiter {

    private final StringRedisTemplate redisTemplate;

    public RedisRateLimiter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public RateLimitDecision tryConsume(String bucketKey, int limitPerMinute) {
        long currentMinute = Instant.now().getEpochSecond() / 60L;
        long secondsRemaining = 60L - (Instant.now().getEpochSecond() % 60L);
        String redisKey = "liveops:ratelimit:" + bucketKey + ":" + currentMinute;

        Long count = redisTemplate.opsForValue().increment(redisKey);
        if (count != null && count == 1L) {
            redisTemplate.expire(redisKey, Duration.ofSeconds(65));
        }
        int used = count != null ? count.intValue() : 1;
        boolean allowed = used <= limitPerMinute;
        int remaining = Math.max(0, limitPerMinute - used);
        return new RateLimitDecision(allowed, remaining, allowed ? 0L : secondsRemaining);
    }
}
