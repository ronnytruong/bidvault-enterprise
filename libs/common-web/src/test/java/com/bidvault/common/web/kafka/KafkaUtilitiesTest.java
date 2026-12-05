package com.bidvault.common.web.kafka;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.util.backoff.BackOffExecution;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaUtilitiesTest {

    @Test
    void specBackOffProducesExact1s5s15sIntervalsAndStopsAfter3Retries() {
        BackOffExecution exec = KafkaErrorHandlerFactory.createSpecBackOff().start();
        assertThat(exec.nextBackOff()).isEqualTo(1_000L);
        assertThat(exec.nextBackOff()).isEqualTo(5_000L);
        assertThat(exec.nextBackOff()).isEqualTo(15_000L);
        assertThat(exec.nextBackOff()).isEqualTo(BackOffExecution.STOP);
    }

    @Test
    void outboxMessageExtractorReadsDebeziumHeaderAndJsonEnvelope() {
        ObjectMapper mapper = new ObjectMapper();
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                KafkaTopics.WALLET_COMMANDS, 0, 0L, "k1", "{\"auctionId\":\"a1\"}");
        record.headers().add("eventType", "AUCTION_SETTLE_INITIATED".getBytes(StandardCharsets.UTF_8));

        JsonNode payload = OutboxMessageExtractor.parsePayload(mapper, record.value());
        assertThat(OutboxMessageExtractor.extractEventType(record, payload)).isEqualTo("AUCTION_SETTLE_INITIATED");
        assertThat(payload.get("auctionId").asText()).isEqualTo("a1");

        JsonNode wrapped = OutboxMessageExtractor.parsePayload(
                mapper, "{\"schema\":{},\"payload\":{\"eventType\":\"FREEZE_AUCTION\",\"auctionId\":\"a2\"}}");
        assertThat(OutboxMessageExtractor.extractEventType(null, wrapped)).isEqualTo("FREEZE_AUCTION");
        assertThat(wrapped.get("auctionId").asText()).isEqualTo("a2");
    }
}
