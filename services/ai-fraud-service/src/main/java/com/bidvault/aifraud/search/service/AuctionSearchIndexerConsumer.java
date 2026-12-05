package com.bidvault.aifraud.search.service;

import com.bidvault.aifraud.search.model.dto.AuctionDocument;
import com.bidvault.common.web.kafka.KafkaTopics;
import com.bidvault.common.web.kafka.OutboxMessageExtractor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AuctionSearchIndexerConsumer {

    private final AuctionSearchStore searchStore;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = KafkaTopics.AUCTION_CDC, groupId = "ai-fraud-search-indexer")
    public void onAuctionCdc(ConsumerRecord<String, String> record) {
        if (record.value() == null || record.value().isBlank()) {
            return;
        }
        JsonNode row = OutboxMessageExtractor.parsePayload(objectMapper, record.value());
        UUID id = OutboxMessageExtractor.requireUuid(row, "id");
        UUID sellerId = row.hasNonNull("seller_id") ? UUID.fromString(row.get("seller_id").asText()) : null;
        String title = row.path("title").asText("");
        String description = row.path("description").asText("");
        String category = row.path("category").asText("");
        String status = row.path("status").asText("");
        BigDecimal currentPrice = row.hasNonNull("current_price")
                ? new BigDecimal(row.get("current_price").asText())
                : null;
        Instant endTime = parseTimestamp(row.get("end_time"));

        searchStore.upsert(new AuctionDocument(
                id, sellerId, title, description, category, status, currentPrice, endTime));
    }

    private static Instant parseTimestamp(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            // Debezium microsecond epoch timestamp for TIMESTAMPTZ
            long micros = node.asLong();
            return Instant.ofEpochSecond(micros / 1_000_000L, (micros % 1_000_000L) * 1_000L);
        }
        String text = node.asText("").trim();
        return text.isEmpty() ? null : Instant.parse(text);
    }
}
