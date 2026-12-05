package com.bidvault.wallet.service;

import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.wallet.exception.WalletErrorCode;
import com.bidvault.wallet.model.entity.AccountBucket;
import com.bidvault.wallet.model.entity.EntryDirection;
import com.bidvault.wallet.model.entity.EntryType;
import com.bidvault.wallet.model.entity.LedgerEntryEntity;
import com.bidvault.wallet.model.entity.WalletEntity;
import com.bidvault.wallet.model.entity.WalletType;
import com.bidvault.wallet.repository.LedgerEntryRepository;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

/**
 * Enforces balanced double-entry accounting (paired DEBIT/CREDIT legs) across AVAILABLE and FROZEN buckets.
 */
@Component
public class LedgerPostingTemplate {

    private final LedgerEntryRepository ledgerEntryRepository;

    public LedgerPostingTemplate(LedgerEntryRepository ledgerEntryRepository) {
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    public static BigDecimal normalizePositiveAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0 || amount.stripTrailingZeros().scale() > 4) {
            throw new BidVaultException(WalletErrorCode.INVALID_AMOUNT);
        }
        return amount.setScale(4, RoundingMode.UNNECESSARY);
    }

    public void postBalancedTransfer(
            WalletEntity debitWallet,
            AccountBucket debitBucket,
            WalletEntity creditWallet,
            AccountBucket creditBucket,
            EntryType entryType,
            BigDecimal rawAmount,
            UUID referenceId,
            String idempotencyKey
    ) {
        BigDecimal amount = normalizePositiveAmount(rawAmount);

        BigDecimal debitBalanceAfter = applyDelta(debitWallet, debitBucket, amount.negate());
        BigDecimal creditBalanceAfter = applyDelta(creditWallet, creditBucket, amount);

        LedgerEntryEntity debitEntry = buildEntry(
                debitWallet.getUserId(), debitBucket, entryType, EntryDirection.DEBIT,
                amount, debitBalanceAfter, referenceId, idempotencyKey
        );
        LedgerEntryEntity creditEntry = buildEntry(
                creditWallet.getUserId(), creditBucket, entryType, EntryDirection.CREDIT,
                amount, creditBalanceAfter, referenceId, idempotencyKey
        );

        ledgerEntryRepository.saveAll(List.of(debitEntry, creditEntry));
    }

    private static BigDecimal applyDelta(WalletEntity wallet, AccountBucket bucket, BigDecimal signedDelta) {
        if (bucket == AccountBucket.AVAILABLE) {
            BigDecimal next = wallet.getAvailableBalance().add(signedDelta).setScale(4, RoundingMode.UNNECESSARY);
            if (wallet.getWalletType() != WalletType.SYSTEM_EXTERNAL_FUNDING && next.compareTo(BigDecimal.ZERO) < 0) {
                throw new BidVaultException(WalletErrorCode.INSUFFICIENT_FUNDS);
            }
            wallet.setAvailableBalance(next);
            return next;
        }
        BigDecimal nextFrozen = wallet.getFrozenBalance().add(signedDelta).setScale(4, RoundingMode.UNNECESSARY);
        if (nextFrozen.compareTo(BigDecimal.ZERO) < 0) {
            throw new BidVaultException(WalletErrorCode.INSUFFICIENT_FUNDS);
        }
        wallet.setFrozenBalance(nextFrozen);
        return nextFrozen;
    }

    private static LedgerEntryEntity buildEntry(
            UUID walletId,
            AccountBucket bucket,
            EntryType entryType,
            EntryDirection direction,
            BigDecimal amount,
            BigDecimal balanceAfter,
            UUID referenceId,
            String idempotencyKey
    ) {
        LedgerEntryEntity entry = new LedgerEntryEntity();
        entry.setWalletId(walletId);
        entry.setAccountBucket(bucket);
        entry.setEntryType(entryType);
        entry.setDirection(direction);
        entry.setAmount(amount);
        entry.setBalanceAfter(balanceAfter);
        entry.setReferenceId(referenceId);
        entry.setIdempotencyKey(idempotencyKey);
        return entry;
    }
}
