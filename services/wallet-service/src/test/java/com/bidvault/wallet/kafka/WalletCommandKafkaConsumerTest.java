package com.bidvault.wallet.kafka;

import com.bidvault.common.web.kafka.KafkaTopics;
import com.bidvault.wallet.service.WalletCommandService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class WalletCommandKafkaConsumerTest {

    @Mock
    private WalletCommandService walletCommandService;

    private WalletCommandKafkaConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new WalletCommandKafkaConsumer(walletCommandService, new ObjectMapper());
    }

    @Test
    void handlesReleasePreviousCommand() {
        UUID userId = UUID.randomUUID();
        UUID auctionId = UUID.randomUUID();
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                KafkaTopics.WALLET_COMMANDS, 0, 0L, userId.toString(),
                "{\"auctionId\":\"%s\",\"userId\":\"%s\",\"amount\":1500000,\"idempotencyKey\":\"bid-1:release\"}"
                        .formatted(auctionId, userId)
        );
        record.headers().add("eventType", "WALLET_RELEASE_PREVIOUS".getBytes(StandardCharsets.UTF_8));

        consumer.onWalletCommand(record);

        verify(walletCommandService).releaseFunds(userId, auctionId, "bid-1:release");
    }

    @Test
    void handlesCompensateAndSettleCommands() {
        UUID userId = UUID.randomUUID();
        UUID winnerId = UUID.randomUUID();
        UUID auctionId = UUID.randomUUID();

        ConsumerRecord<String, String> comp = new ConsumerRecord<>(
                KafkaTopics.WALLET_COMMANDS, 0, 1L, userId.toString(),
                "{\"auctionId\":\"%s\",\"bidderId\":\"%s\",\"idempotencyKey\":\"bid-2\"}"
                        .formatted(auctionId, userId)
        );
        comp.headers().add("eventType", "WALLET_HOLD_COMPENSATE".getBytes(StandardCharsets.UTF_8));
        consumer.onWalletCommand(comp);
        verify(walletCommandService).cancelHold(userId, auctionId, "bid-2", "Saga hold compensation");

        ConsumerRecord<String, String> settle = new ConsumerRecord<>(
                KafkaTopics.WALLET_COMMANDS, 0, 2L, auctionId.toString(),
                "{\"auctionId\":\"%s\",\"winnerId\":\"%s\",\"finalPrice\":9500000}"
                        .formatted(auctionId, winnerId)
        );
        settle.headers().add("eventType", "AUCTION_SETTLE_INITIATED".getBytes(StandardCharsets.UTF_8));
        consumer.onWalletCommand(settle);
        verify(walletCommandService).captureAndReleaseRemainder(
                auctionId, winnerId, new BigDecimal("9500000"), "settle:" + auctionId);
    }

    @Test
    void ignoresUnknownEventTypeCleanly() {
        ConsumerRecord<String, String> unknown = new ConsumerRecord<>(
                KafkaTopics.WALLET_COMMANDS, 0, 3L, "k", "{\"eventType\":\"NOOP\"}");
        consumer.onWalletCommand(unknown);
        verifyNoInteractions(walletCommandService);
    }
}
