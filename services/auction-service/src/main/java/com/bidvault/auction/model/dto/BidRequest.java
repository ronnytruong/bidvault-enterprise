package com.bidvault.auction.model.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record BidRequest(
        @NotNull @DecimalMin("0.0001") BigDecimal maxAmount
) {
}
