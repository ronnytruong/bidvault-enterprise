package com.bidvault.aifraud.search.model.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AuctionDocument(
        UUID id,
        UUID sellerId,
        String title,
        String description,
        String category,
        String status,
        BigDecimal currentPrice,
        Instant endTime
) {
}
