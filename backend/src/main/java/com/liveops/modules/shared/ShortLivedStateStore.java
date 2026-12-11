package com.liveops.modules.shared;

import java.time.Duration;

/**
 * Short-lived key/value coordination & deduplication hint store.
 * Durable incident and alert state always resides in the relational database.
 */
public interface ShortLivedStateStore {

    boolean putIfAbsent(String key, String value, Duration ttl);

    boolean contains(String key);
}
