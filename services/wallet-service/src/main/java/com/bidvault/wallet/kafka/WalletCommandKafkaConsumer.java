package com.bidvault.wallet.kafka;

import com.bidvault.common.web.kafka.KafkaTopics;
import com.bidvault.common.web.kafka.OutboxMessageExtractor;
import com.bidvault.wallet.service.WalletCommandService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class WalletCommandKafkaConsumer {

    private final WalletCommandService walletCommandService;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = KafkaTopics.WALLET_COMMANDS, groupId = "wallet-service-commands")
    public void onWalletCommand(ConsumerRecord<String, String> record) {
        JsonNode payload = OutboxMessageExtractor.parsePayload(objectMapper, record.value());
        String eventType = OutboxMessageExtractor.extractEventType(record, payload);

        switch (eventType) {
            case "WALLET_RELEASE_PREVIOUS" -> {
                UUID auctionId = OutboxMessageExtractor.requireUuid(payload, "auctionId");
                UUID userId = OutboxMessageExtractor.requireUuid(payload, "userId");
                String idempotencyKey = payload.path("idempotencyKey").asText(
                        "rel:" + auctionId + ":" + userId);
                walletCommandService.releaseFunds(userId, auctionId, idempotencyKey);
            }
            case "WALLET_HOLD_COMPENSATE" -> {
                UUID auctionId = OutboxMessageExtractor.requireUuid(payload, "auctionId");
                UUID userId = payload.hasNonNull("bidderId")
                        ? OutboxMessageExtractor.requireUuid(payload, "bidderId")
                        : OutboxMessageExtractor.requireUuid(payload, "userId");
                String idempotencyKey = OutboxMessageExtractor.requireText(payload, "idempotencyKey");
                String reason = payload.path("reason").asText("Saga hold compensation");
                walletCommandService.cancelHold(userId, auctionId, idempotencyKey, reason);
            }
            case "AUCTION_SETTLE_INITIATED" -> {
                UUID auctionId = OutboxMessageExtractor.requireUuid(payload, "auctionId");
                UUID winnerId = OutboxMessageExtractor.requireUuid(payload, "winnerId");
                BigDecimal finalPrice = new BigDecimal(OutboxMessageExtractor.requireText(payload, "finalPrice"));
                String idempotencyKey = payload.path("idempotencyKey").asText("settle:" + auctionId);
                walletCommandService.captureAndReleaseRemainder(auctionId, winnerId, finalPrice, idempotencyKey);
            }
            default -> log.warn("Ignoring unhandled wallet command eventType='{}'", eventType);
        }
    }
}
