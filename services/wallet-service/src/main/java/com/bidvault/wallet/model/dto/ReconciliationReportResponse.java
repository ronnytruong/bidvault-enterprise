package com.bidvault.wallet.model.dto;

import java.math.BigDecimal;

public record ReconciliationReportResponse(
        boolean balanced,
        long negativeAvailableCount,
        long invalidFrozenCount,
        long bucketLedgerMismatchCount,
        BigDecimal globalCreditMinusDebit,
        BigDecimal totalFrozenWallets,
        BigDecimal totalActiveHeldAmount
) {
}
