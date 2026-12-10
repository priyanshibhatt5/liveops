package com.liveops.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

@Component
@ConditionalOnProperty(name = "liveops.redis-enabled", havingValue = "true")
public class RedisStompBroadcaster implements RealtimeBroadcaster {

    public static final String CHANNEL = "liveops:stomp:broadcast";

    private final StringRedisTemplate redisTemplate;
    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectMapper objectMapper;

    public RedisStompBroadcaster(
            StringRedisTemplate redisTemplate,
            SimpMessagingTemplate messagingTemplate,
            ObjectMapper objectMapper
    ) {
        this.redisTemplate = redisTemplate;
        this.messagingTemplate = messagingTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public void broadcast(String destination, Object payload) {
        try {
            String envelope = objectMapper.writeValueAsString(Map.of(
                    "destination", destination,
                    "payload", payload
            ));
            redisTemplate.convertAndSend(CHANNEL, envelope);
        } catch (Exception ex) {
            messagingTemplate.convertAndSend(destination, payload);
        }
    }

    public void onRedisMessage(String rawMessage) {
        try {
            JsonNode root = objectMapper.readTree(rawMessage);
            String destination = root.path("destination").asString("");
            JsonNode payloadNode = root.path("payload");
            if (!destination.isBlank() && !payloadNode.isMissingNode()) {
                messagingTemplate.convertAndSend(destination, payloadNode.toString());
            }
        } catch (Exception ignored) {
            // ignore malformed pub/sub messages
        }
    }
}
