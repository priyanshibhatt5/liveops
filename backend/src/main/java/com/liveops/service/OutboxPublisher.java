package com.liveops.service;

import com.liveops.domain.OutboxEvent;

public interface OutboxPublisher {
    void publish(OutboxEvent event) throws Exception;
}
