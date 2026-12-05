package com.bidvault.auction.model.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record CreateAuctionRequest(
        @NotBlank @Size(max = 255) String title,
        @NotBlank String description,
        @NotBlank @Size(max = 100) String category,
        @NotNull List<@NotBlank String> imageUrls,
        @NotNull @DecimalMin("0.0001") BigDecimal startPrice,
        @NotNull @DecimalMin("0.0001") BigDecimal stepPrice,
        @NotNull Instant startTime,
        @NotNull Instant endTime,
        @PositiveOrZero Integer maxAntiSnipeCount
) {
}
