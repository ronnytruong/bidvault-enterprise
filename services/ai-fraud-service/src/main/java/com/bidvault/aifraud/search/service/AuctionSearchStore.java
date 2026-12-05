package com.bidvault.aifraud.search.service;

import com.bidvault.aifraud.search.model.dto.AuctionDocument;
import com.bidvault.aifraud.search.model.dto.AuctionSearchResponse;

import java.math.BigDecimal;

/**
 * Strategy abstraction for indexing and searching auction documents (Elasticsearch 8 vs In-Memory).
 */
public interface AuctionSearchStore {

    void upsert(AuctionDocument document);

    AuctionSearchResponse search(
            String query,
            String category,
            String status,
            BigDecimal minPrice,
            BigDecimal maxPrice,
            int page,
            int size
    );
}
