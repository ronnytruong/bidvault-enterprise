package com.bidvault.auction.kafka;

import com.bidvault.auction.service.AuctionLifecycleService;
import com.bidvault.auction.service.saga.BidSagaService;
import com.bidvault.common.web.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuctionEventKafkaConsumerTest {

    @Mock
    private AuctionLifecycleService lifecycleService;
    @Mock
    private BidSagaService bidSagaService;

    private AuctionEventKafkaConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new AuctionEventKafkaConsumer(lifecycleService, bidSagaService, new ObjectMapper());
    }

    @Test
    void marksSettledOnAuctionFundsCapturedAndCompensatesOnHoldCompensated() {
        UUID auctionId = UUID.randomUUID();

        ConsumerRecord<String, String> captured = new ConsumerRecord<>(
                KafkaTopics.WALLET_EVENTS, 0, 0L, auctionId.toString(),
                "{\"auctionId\":\"%s\"}".formatted(auctionId));
        captured.headers().add("eventType", "AUCTION_FUNDS_CAPTURED".getBytes(StandardCharsets.UTF_8));
        consumer.onWalletEvent(captured);
        verify(lifecycleService).markSettled(auctionId);

        ConsumerRecord<String, String> compensated = new ConsumerRecord<>(
                KafkaTopics.WALLET_EVENTS, 0, 1L, auctionId.toString(),
                "{\"auctionId\":\"%s\"}".formatted(auctionId));
        compensated.headers().add("eventType", "WALLET_HOLD_COMPENSATED".getBytes(StandardCharsets.UTF_8));
        consumer.onWalletEvent(compensated);
        verify(bidSagaService).handleWalletHoldCompensatedEvent(auctionId);
    }

    @Test
    void triggersIdempotentFreezeOnFraudCommand() {
        UUID auctionId = UUID.randomUUID();
        ConsumerRecord<String, String> freeze = new ConsumerRecord<>(
                KafkaTopics.FRAUD_COMMANDS, 0, 0L, auctionId.toString(),
                "{\"eventType\":\"FREEZE_AUCTION\",\"auctionId\":\"%s\",\"reason\":\"Risk score 91\"}"
                        .formatted(auctionId));

        consumer.onFraudCommand(freeze);
        verify(lifecycleService).freezeIfActive(eq(auctionId), eq("Risk score 91"), any());
    }
}
