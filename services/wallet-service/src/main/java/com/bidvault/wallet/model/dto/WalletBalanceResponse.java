package com.bidvault.wallet.model.dto;

import com.bidvault.wallet.model.entity.WalletType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record WalletBalanceResponse(
        UUID userId,
        WalletType walletType,
        BigDecimal availableBalance,
        BigDecimal frozenBalance,
        Instant updatedAt
) {
}
