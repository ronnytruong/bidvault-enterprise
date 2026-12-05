package com.bidvault.wallet.model.dto;

import com.bidvault.wallet.model.entity.AccountBucket;
import com.bidvault.wallet.model.entity.EntryDirection;
import com.bidvault.wallet.model.entity.EntryType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record LedgerEntryResponse(
        UUID id,
        AccountBucket accountBucket,
        EntryType entryType,
        EntryDirection direction,
        BigDecimal amount,
        BigDecimal balanceAfter,
        UUID referenceId,
        String idempotencyKey,
        Instant createdAt
) {
}
