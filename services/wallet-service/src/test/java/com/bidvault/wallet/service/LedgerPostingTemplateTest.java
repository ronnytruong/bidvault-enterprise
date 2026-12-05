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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LedgerPostingTemplateTest {

    @Mock
    private LedgerEntryRepository ledgerEntryRepository;

    private LedgerPostingTemplate template;

    @BeforeEach
    void setUp() {
        template = new LedgerPostingTemplate(ledgerEntryRepository);
    }

    @Test
    void rejectsZeroNegativeOrExcessScaleAmounts() {
        assertThatThrownBy(() -> LedgerPostingTemplate.normalizePositiveAmount(BigDecimal.ZERO))
                .isInstanceOf(BidVaultException.class)
                .satisfies(ex -> assertThat(((BidVaultException) ex).getErrorDescriptor()).isEqualTo(WalletErrorCode.INVALID_AMOUNT));

        assertThatThrownBy(() -> LedgerPostingTemplate.normalizePositiveAmount(new BigDecimal("10.12345")))
                .isInstanceOf(BidVaultException.class)
                .satisfies(ex -> assertThat(((BidVaultException) ex).getErrorDescriptor()).isEqualTo(WalletErrorCode.INVALID_AMOUNT));
    }

    @Test
    void postsDepositAllowingNegativeSystemFundingBalance() {
        WalletEntity funding = new WalletEntity();
        funding.setUserId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        funding.setWalletType(WalletType.SYSTEM_EXTERNAL_FUNDING);
        funding.setAvailableBalance(BigDecimal.ZERO.setScale(4));
        funding.setFrozenBalance(BigDecimal.ZERO.setScale(4));

        WalletEntity user = new WalletEntity();
        user.setUserId(UUID.randomUUID());
        user.setWalletType(WalletType.USER);
        user.setAvailableBalance(BigDecimal.ZERO.setScale(4));
        user.setFrozenBalance(BigDecimal.ZERO.setScale(4));

        when(ledgerEntryRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        UUID ref = UUID.randomUUID();
        template.postBalancedTransfer(
                funding, AccountBucket.AVAILABLE,
                user, AccountBucket.AVAILABLE,
                EntryType.DEPOSIT, new BigDecimal("1000.00"), ref, "dep-1"
        );

        assertThat(funding.getAvailableBalance()).isEqualByComparingTo("-1000.0000");
        assertThat(user.getAvailableBalance()).isEqualByComparingTo("1000.0000");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<LedgerEntryEntity>> captor = ArgumentCaptor.forClass(List.class);
        verify(ledgerEntryRepository).saveAll(captor.capture());
        List<LedgerEntryEntity> entries = captor.getValue();
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).getDirection()).isEqualTo(EntryDirection.DEBIT);
        assertThat(entries.get(1).getDirection()).isEqualTo(EntryDirection.CREDIT);
        assertThat(entries.get(0).getAmount()).isEqualByComparingTo("1000.0000");
        assertThat(entries.get(1).getAmount()).isEqualByComparingTo("1000.0000");
    }

    @Test
    void postsHoldAcrossAvailableAndFrozenBucketsAndRejectsInsufficientFunds() {
        WalletEntity user = new WalletEntity();
        user.setUserId(UUID.randomUUID());
        user.setWalletType(WalletType.USER);
        user.setAvailableBalance(new BigDecimal("500.0000"));
        user.setFrozenBalance(BigDecimal.ZERO.setScale(4));

        when(ledgerEntryRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        template.postBalancedTransfer(
                user, AccountBucket.AVAILABLE,
                user, AccountBucket.FROZEN,
                EntryType.HOLD, new BigDecimal("300.0000"), UUID.randomUUID(), "hold-1"
        );

        assertThat(user.getAvailableBalance()).isEqualByComparingTo("200.0000");
        assertThat(user.getFrozenBalance()).isEqualByComparingTo("300.0000");

        assertThatThrownBy(() -> template.postBalancedTransfer(
                user, AccountBucket.AVAILABLE,
                user, AccountBucket.FROZEN,
                EntryType.HOLD, new BigDecimal("250.0000"), UUID.randomUUID(), "hold-2"
        ))
                .isInstanceOf(BidVaultException.class)
                .satisfies(ex -> assertThat(((BidVaultException) ex).getErrorDescriptor()).isEqualTo(WalletErrorCode.INSUFFICIENT_FUNDS));
    }
}
