package com.bidvault.wallet.repository;

import com.bidvault.wallet.model.entity.EntryType;
import com.bidvault.wallet.model.entity.LedgerEntryEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.util.UUID;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntryEntity, UUID> {

    boolean existsByIdempotencyKeyAndWalletIdAndEntryType(String idempotencyKey, UUID walletId, EntryType entryType);

    boolean existsByIdempotencyKeyAndReferenceIdAndEntryType(String idempotencyKey, UUID referenceId, EntryType entryType);

    Page<LedgerEntryEntity> findByWalletIdOrderByCreatedAtDesc(UUID walletId, Pageable pageable);

    @Query(value = """
            SELECT COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE -amount END), 0)
            FROM ledger_entries
            """, nativeQuery = true)
    BigDecimal computeGlobalCreditMinusDebit();

    @Query(value = """
            SELECT COUNT(*) FROM (
                SELECT w.user_id
                FROM wallets w
                LEFT JOIN ledger_entries le ON le.wallet_id = w.user_id
                GROUP BY w.user_id, w.available_balance, w.frozen_balance
                HAVING w.available_balance <> COALESCE(SUM(
                    CASE
                        WHEN le.account_bucket = 'AVAILABLE' AND le.direction = 'CREDIT' THEN le.amount
                        WHEN le.account_bucket = 'AVAILABLE' AND le.direction = 'DEBIT' THEN -le.amount
                        ELSE 0
                    END), 0)
                    OR w.frozen_balance <> COALESCE(SUM(
                    CASE
                        WHEN le.account_bucket = 'FROZEN' AND le.direction = 'CREDIT' THEN le.amount
                        WHEN le.account_bucket = 'FROZEN' AND le.direction = 'DEBIT' THEN -le.amount
                        ELSE 0
                    END), 0)
            ) mismatches
            """, nativeQuery = true)
    long countBucketLedgerMismatches();
}
