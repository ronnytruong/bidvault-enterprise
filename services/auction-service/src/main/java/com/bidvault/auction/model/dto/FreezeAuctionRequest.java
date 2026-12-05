package com.bidvault.auction.model.dto;

import jakarta.validation.constraints.Size;

public record FreezeAuctionRequest(
        @Size(max = 500) String reason
) {
}
