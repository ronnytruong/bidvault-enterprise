package com.bidvault.auction.model.dto;

import com.bidvault.auction.model.entity.BidStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record BidHistoryItemResponse(
        UUID id,
        UUID auctionId,
        UUID bidderId,
        BigDecimal amount,
        boolean autoBid,
        BidStatus status,
        Instant createdAt
) {
}
