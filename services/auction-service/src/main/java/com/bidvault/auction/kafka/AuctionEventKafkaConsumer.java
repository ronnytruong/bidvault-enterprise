package com.bidvault.auction.kafka;

import com.bidvault.auction.service.AuctionLifecycleService;
import com.bidvault.auction.service.saga.BidSagaService;
import com.bidvault.common.web.kafka.KafkaTopics;
import com.bidvault.common.web.kafka.OutboxMessageExtractor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class AuctionEventKafkaConsumer {

    private final AuctionLifecycleService lifecycleService;
    private final BidSagaService bidSagaService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = KafkaTopics.WALLET_EVENTS, groupId = "auction-service-wallet-events")
    public void onWalletEvent(ConsumerRecord<String, String> record) {
        JsonNode payload = OutboxMessageExtractor.parsePayload(objectMapper, record.value());
        String eventType = OutboxMessageExtractor.extractEventType(record, payload);

        switch (eventType) {
            case "AUCTION_FUNDS_CAPTURED" -> {
                UUID auctionId = OutboxMessageExtractor.requireUuid(payload, "auctionId");
                lifecycleService.markSettled(auctionId);
            }
            case "WALLET_HOLD_COMPENSATED" -> {
                UUID auctionId = OutboxMessageExtractor.requireUuid(payload, "auctionId");
                bidSagaService.handleWalletHoldCompensatedEvent(auctionId);
            }
            case "WALLET_BALANCE_UPDATED" -> {
                // Handled by realtime-gateway; auction-service does not act on raw balance updates.
            }
            default -> log.warn("Ignoring unhandled wallet eventType='{}'", eventType);
        }
    }

    @KafkaListener(topics = KafkaTopics.FRAUD_COMMANDS, groupId = "auction-service-fraud-commands")
    public void onFraudCommand(ConsumerRecord<String, String> record) {
        JsonNode payload = OutboxMessageExtractor.parsePayload(objectMapper, record.value());
        String eventType = OutboxMessageExtractor.extractEventType(record, payload);

        if ("FREEZE_AUCTION".equals(eventType)) {
            UUID auctionId = OutboxMessageExtractor.requireUuid(payload, "auctionId");
            String reason = payload.path("reason").asText("Automated fraud freeze");
            lifecycleService.freezeIfActive(auctionId, reason, Instant.now());
        } else {
            log.warn("Ignoring unhandled fraud command eventType='{}'", eventType);
        }
    }
}
