package com.liveops.modules.shared;

public interface RateLimiter {

    record RateLimitDecision(boolean allowed, int remaining, long retryAfterSeconds) {}

    RateLimitDecision tryConsume(String bucketKey, int limitPerMinute);
}
