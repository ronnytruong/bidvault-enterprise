package com.bidvault.realtime;

import com.bidvault.common.web.kafka.KafkaTopics;
import com.bidvault.realtime.kafka.RealtimeKafkaConsumer;
import com.bidvault.realtime.model.dto.RealtimeEnvelope;
import com.bidvault.realtime.service.RealtimeDestinationMapper;
import com.bidvault.realtime.service.RedisBroadcastPublisher;
import com.bidvault.realtime.service.RedisBroadcastSubscriber;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RealtimeGatewayTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private SimpMessagingTemplate messagingTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private RealtimeDestinationMapper destinationMapper;
    private RedisBroadcastPublisher publisher;
    private RedisBroadcastSubscriber subscriber;
    private RealtimeKafkaConsumer kafkaConsumer;

    @BeforeEach
    void setUp() {
        destinationMapper = new RealtimeDestinationMapper();
        publisher = new RedisBroadcastPublisher(redisTemplate, objectMapper);
        subscriber = new RedisBroadcastSubscriber(objectMapper, messagingTemplate);
        kafkaConsumer = new RealtimeKafkaConsumer(destinationMapper, publisher, objectMapper);
    }

    @Test
    void destinationMapperRoutesAuctionWalletAndFraudTopics() throws Exception {
        JsonNode bidNode = objectMapper.readTree("{\"auctionId\":\"a1\",\"amount\":15000}");
        List<RealtimeEnvelope> bidEnvs = destinationMapper.map(
                KafkaTopics.AUCTION_EVENTS, "AUCTION_BID_ACCEPTED", bidNode);
        assertThat(bidEnvs).hasSize(1);
        assertThat(bidEnvs.getFirst().destination()).isEqualTo("/topic/auctions/a1");

        JsonNode capturedNode = objectMapper.readTree("{\"auctionId\":\"a1\",\"winnerId\":\"u1\"}");
        List<RealtimeEnvelope> capEnvs = destinationMapper.map(
                KafkaTopics.WALLET_EVENTS, "AUCTION_FUNDS_CAPTURED", capturedNode);
        assertThat(capEnvs).extracting(RealtimeEnvelope::destination)
                .containsExactlyInAnyOrder("/topic/wallets/u1", "/topic/auctions/a1");

        JsonNode fraudNode = objectMapper.readTree("{\"alertId\":\"f1\",\"riskScore\":92}");
        List<RealtimeEnvelope> alertEnvs = destinationMapper.map(
                KafkaTopics.FRAUD_ALERTS, "FRAUD_ALERT_CREATED", fraudNode);
        assertThat(alertEnvs).extracting(RealtimeEnvelope::destination)
                .containsExactly("/topic/admin/alerts");
    }

    @Test
    void kafkaConsumerPublishesToRedisAndSubscriberForwardsToStomp() throws Exception {
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                KafkaTopics.AUCTION_EVENTS, 0, 0L, "a9", "{\"auctionId\":\"a9\",\"currentPrice\":5000}");
        record.headers().add("eventType", "AUCTION_BID_ACCEPTED".getBytes(StandardCharsets.UTF_8));

        kafkaConsumer.onDomainEvent(record);
        verify(redisTemplate).convertAndSend(any(), any(String.class));

        RealtimeEnvelope env = new RealtimeEnvelope("/topic/auctions/a9", "AUCTION_BID_ACCEPTED",
                objectMapper.readTree("{\"auctionId\":\"a9\",\"currentPrice\":5000}"));
        byte[] bytes = objectMapper.writeValueAsBytes(env);
        subscriber.onMessage(new DefaultMessage("bidvault:realtime:broadcast".getBytes(), bytes), null);
        verify(messagingTemplate).convertAndSend(eq("/topic/auctions/a9"), any(RealtimeEnvelope.class));
    }
}
