package com.bidvault.auction.model.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record BidPlacementResponse(
        UUID auctionId,
        UUID bidderId,
        String status,
        BigDecimal acceptedAmount,
        BigDecimal currentPrice,
        UUID winnerId,
        Instant endTime,
        boolean antiSniped,
        int antiSnipeCount,
        String idempotencyKey
) {
}
