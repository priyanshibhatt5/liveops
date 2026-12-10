package com.liveops.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "false", matchIfMissing = true)
public class LocalStompBroadcaster implements RealtimeBroadcaster {

    private final SimpMessagingTemplate messagingTemplate;

    public LocalStompBroadcaster(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @Override
    public void broadcast(String destination, Object payload) {
        messagingTemplate.convertAndSend(destination, payload);
    }
}
