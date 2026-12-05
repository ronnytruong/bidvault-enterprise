package com.bidvault.aifraud.search.model.dto;

import java.util.List;

public record AuctionSearchResponse(
        List<AuctionDocument> hits,
        long total,
        int page,
        int size
) {
}
