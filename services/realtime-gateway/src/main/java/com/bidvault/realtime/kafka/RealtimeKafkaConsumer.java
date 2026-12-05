package com.bidvault.realtime.kafka;

import com.bidvault.common.web.kafka.KafkaTopics;
import com.bidvault.common.web.kafka.OutboxMessageExtractor;
import com.bidvault.realtime.model.dto.RealtimeEnvelope;
import com.bidvault.realtime.service.RealtimeDestinationMapper;
import com.bidvault.realtime.service.RedisBroadcastPublisher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RealtimeKafkaConsumer {

    private final RealtimeDestinationMapper destinationMapper;
    private final RedisBroadcastPublisher publisher;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = {KafkaTopics.AUCTION_EVENTS, KafkaTopics.WALLET_EVENTS, KafkaTopics.FRAUD_ALERTS},
            groupId = "realtime-gateway-fanout"
    )
    public void onDomainEvent(ConsumerRecord<String, String> record) {
        JsonNode payload = OutboxMessageExtractor.parsePayload(objectMapper, record.value());
        String eventType = OutboxMessageExtractor.extractEventType(record, payload);
        for (RealtimeEnvelope envelope : destinationMapper.map(record.topic(), eventType, payload)) {
            publisher.publish(envelope);
        }
    }
}
