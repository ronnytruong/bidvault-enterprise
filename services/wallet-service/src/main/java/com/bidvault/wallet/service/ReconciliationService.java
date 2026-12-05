package com.bidvault.wallet.service;

import com.bidvault.wallet.model.dto.ReconciliationReportResponse;
import com.bidvault.wallet.repository.AuctionEscrowHoldRepository;
import com.bidvault.wallet.repository.LedgerEntryRepository;
import com.bidvault.wallet.repository.WalletRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * Verifies the 3 financial reconciliation invariants specified in SPEC.md Section 6.3.
 */
@Service
public class ReconciliationService {

    private final WalletRepository walletRepository;
    private final AuctionEscrowHoldRepository holdRepository;
    private final LedgerEntryRepository ledgerEntryRepository;

    public ReconciliationService(
            WalletRepository walletRepository,
            AuctionEscrowHoldRepository holdRepository,
            LedgerEntryRepository ledgerEntryRepository
    ) {
        this.walletRepository = walletRepository;
        this.holdRepository = holdRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    @Transactional(readOnly = true)
    public ReconciliationReportResponse verifyInvariants() {
        long negAvail = walletRepository.countInvalidNegativeAvailableBalances();
        long invalidFrozen = walletRepository.countInvalidFrozenBalances();
        long bucketMismatch = ledgerEntryRepository.countBucketLedgerMismatches();
        BigDecimal globalDiff = ledgerEntryRepository.computeGlobalCreditMinusDebit();
        BigDecimal totalFrozenWallets = walletRepository.sumTotalFrozenBalance();
        BigDecimal totalActiveHeld = holdRepository.sumActiveHeldAmount();

        boolean balanced = negAvail == 0
                && invalidFrozen == 0
                && bucketMismatch == 0
                && globalDiff.compareTo(BigDecimal.ZERO) == 0
                && totalFrozenWallets.compareTo(totalActiveHeld) == 0;

        return new ReconciliationReportResponse(
                balanced, negAvail, invalidFrozen, bucketMismatch,
                globalDiff, totalFrozenWallets, totalActiveHeld
        );
    }
}
