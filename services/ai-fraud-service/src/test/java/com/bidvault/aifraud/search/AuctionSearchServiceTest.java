package com.bidvault.aifraud.search;

import com.bidvault.aifraud.search.service.AuctionSearchIndexerConsumer;
import com.bidvault.aifraud.search.service.InMemorySearchStore;
import com.bidvault.common.web.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AuctionSearchServiceTest {

    private InMemorySearchStore searchStore;
    private AuctionSearchIndexerConsumer indexerConsumer;

    @BeforeEach
    void setUp() {
        searchStore = new InMemorySearchStore();
        indexerConsumer = new AuctionSearchIndexerConsumer(searchStore, new ObjectMapper());
    }

    @Test
    void cdcEventUpsertsDocumentAndSearchFiltersByQueryCategoryStatusAndPriceRange() {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID seller = UUID.randomUUID();

        indexerConsumer.onAuctionCdc(new ConsumerRecord<>(
                KafkaTopics.AUCTION_CDC, 0, 0L, a1.toString(),
                """
                {
                  "id": "%s",
                  "seller_id": "%s",
                  "title": "Vintage Omega Speedmaster Watch",
                  "description": "Mechanical chronograph",
                  "category": "WATCHES",
                  "status": "ACTIVE",
                  "current_price": "15000000.0000",
                  "end_time": "2026-12-20T12:00:00Z"
                }
                """.formatted(a1, seller)
        ));

        indexerConsumer.onAuctionCdc(new ConsumerRecord<>(
                KafkaTopics.AUCTION_CDC, 0, 1L, a2.toString(),
                """
                {
                  "id": "%s",
                  "seller_id": "%s",
                  "title": "Leica M6 Film Camera",
                  "description": "Rangefinder",
                  "category": "CAMERAS",
                  "status": "ACTIVE",
                  "current_price": "45000000.0000",
                  "end_time": "2026-12-20T12:00:00Z"
                }
                """.formatted(a2, seller)
        ));

        var omegaResult = searchStore.search(
                "omega", "WATCHES", "ACTIVE", new BigDecimal("10000000"), new BigDecimal("20000000"), 0, 20);
        assertThat(omegaResult.total()).isEqualTo(1);
        assertThat(omegaResult.hits().getFirst().id()).isEqualTo(a1);
        assertThat(omegaResult.hits().getFirst().currentPrice()).isEqualByComparingTo("15000000.0000");

        var allActive = searchStore.search(null, null, "ACTIVE", null, null, 0, 20);
        assertThat(allActive.total()).isEqualTo(2);
    }
}
