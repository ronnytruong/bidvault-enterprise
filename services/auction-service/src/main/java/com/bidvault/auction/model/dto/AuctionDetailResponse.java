package com.bidvault.auction.model.dto;

import com.bidvault.auction.model.entity.AuctionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AuctionDetailResponse(
        UUID id,
        UUID sellerId,
        String title,
        String description,
        String category,
        List<String> imageUrls,
        BigDecimal startPrice,
        BigDecimal currentPrice,
        BigDecimal stepPrice,
        UUID winnerId,
        AuctionStatus status,
        Instant startTime,
        Instant endTime,
        Long remainingDurationMs,
        int antiSnipeCount,
        int maxAntiSnipeCount,
        Instant createdAt
) {
}
