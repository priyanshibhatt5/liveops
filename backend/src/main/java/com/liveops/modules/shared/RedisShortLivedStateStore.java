package com.liveops.modules.shared;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Component
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "true")
public class RedisShortLivedStateStore implements ShortLivedStateStore {

    private final StringRedisTemplate redisTemplate;

    public RedisShortLivedStateStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean putIfAbsent(String key, String value, Duration ttl) {
        Boolean ok = redisTemplate.opsForValue().setIfAbsent("liveops:state:" + key, value, ttl);
        return Boolean.TRUE.equals(ok);
    }

    @Override
    public boolean contains(String key) {
        return Boolean.TRUE.equals(redisTemplate.hasKey("liveops:state:" + key));
    }
}
