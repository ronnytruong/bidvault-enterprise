package com.bidvault.realtime.service;

import com.bidvault.realtime.model.dto.RealtimeEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RedisBroadcastPublisher {

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Value("${bidvault.realtime.pubsub-channel:bidvault:realtime:broadcast}")
    private String channel = "bidvault:realtime:broadcast";

    public void publish(RealtimeEnvelope envelope) {
        try {
            String json = objectMapper.writeValueAsString(envelope);
            redisTemplate.convertAndSend(channel, json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize realtime envelope", e);
        }
    }
}
