package com.bidvault.wallet.service;

import com.bidvault.wallet.model.dto.LedgerEntryResponse;
import com.bidvault.wallet.model.dto.WalletBalanceResponse;
import com.bidvault.wallet.model.entity.WalletType;
import com.bidvault.wallet.repository.LedgerEntryRepository;
import com.bidvault.wallet.repository.WalletRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Service
public class WalletQueryService {

    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(4, RoundingMode.UNNECESSARY);

    private final WalletRepository walletRepository;
    private final LedgerEntryRepository ledgerEntryRepository;

    public WalletQueryService(WalletRepository walletRepository, LedgerEntryRepository ledgerEntryRepository) {
        this.walletRepository = walletRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
    }

    @Transactional(readOnly = true)
    public WalletBalanceResponse getBalance(UUID userId) {
        return walletRepository.findById(userId)
                .map(w -> new WalletBalanceResponse(w.getUserId(), w.getWalletType(), w.getAvailableBalance(), w.getFrozenBalance(), w.getUpdatedAt()))
                .orElseGet(() -> new WalletBalanceResponse(userId, WalletType.USER, ZERO_MONEY, ZERO_MONEY, null));
    }

    @Transactional(readOnly = true)
    public Page<LedgerEntryResponse> getLedgerHistory(UUID userId, Pageable pageable) {
        return ledgerEntryRepository.findByWalletIdOrderByCreatedAtDesc(userId, pageable)
                .map(e -> new LedgerEntryResponse(
                        e.getId(), e.getAccountBucket(), e.getEntryType(), e.getDirection(),
                        e.getAmount(), e.getBalanceAfter(), e.getReferenceId(), e.getIdempotencyKey(), e.getCreatedAt()
                ));
    }
}
