package com.bidvault.realtime.service;

import com.bidvault.realtime.model.dto.RealtimeEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Slf4j
@Component
@RequiredArgsConstructor
public class RedisBroadcastSubscriber implements MessageListener {

    private final ObjectMapper objectMapper;
    private final SimpMessagingTemplate messagingTemplate;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String raw = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            RealtimeEnvelope envelope = objectMapper.readValue(raw, RealtimeEnvelope.class);
            if (envelope != null && envelope.destination() != null) {
                messagingTemplate.convertAndSend(envelope.destination(), envelope);
            }
        } catch (Exception ex) {
            log.warn("Failed to process Redis Pub/Sub realtime broadcast payload", ex);
        }
    }
}
