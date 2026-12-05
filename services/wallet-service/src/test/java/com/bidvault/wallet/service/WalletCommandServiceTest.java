package com.bidvault.wallet.service;

import com.bidvault.proto.wallet.v1.CancelHoldStatus;
import com.bidvault.proto.wallet.v1.HoldStatus;
import com.bidvault.wallet.model.entity.AuctionEscrowHoldEntity;
import com.bidvault.wallet.model.entity.AuctionEscrowHoldId;
import com.bidvault.wallet.model.entity.EntryType;
import com.bidvault.wallet.model.entity.EscrowHoldStatus;
import com.bidvault.wallet.model.entity.OutboxEventEntity;
import com.bidvault.wallet.model.entity.SystemWalletIds;
import com.bidvault.wallet.model.entity.WalletEntity;
import com.bidvault.wallet.model.entity.WalletType;
import com.bidvault.wallet.repository.AuctionEscrowHoldRepository;
import com.bidvault.wallet.repository.LedgerEntryRepository;
import com.bidvault.wallet.repository.OutboxEventRepository;
import com.bidvault.wallet.repository.WalletRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WalletCommandServiceTest {

    @Mock
    private WalletRepository walletRepository;
    @Mock
    private AuctionEscrowHoldRepository holdRepository;
    @Mock
    private LedgerEntryRepository ledgerEntryRepository;
    @Mock
    private OutboxEventRepository outboxEventRepository;

    private WalletCommandService commandService;
    private UUID userId;
    private UUID auctionId;
    private WalletEntity userWallet;
    private WalletEntity escrowWallet;
    private WalletEntity feeWallet;

    @BeforeEach
    void setUp() {
        LedgerPostingTemplate template = new LedgerPostingTemplate(ledgerEntryRepository);
        commandService = new WalletCommandService(
                walletRepository, holdRepository, ledgerEntryRepository, outboxEventRepository, template, new ObjectMapper()
        );
        userId = UUID.randomUUID();
        auctionId = UUID.randomUUID();

        userWallet = new WalletEntity();
        userWallet.setUserId(userId);
        userWallet.setWalletType(WalletType.USER);
        userWallet.setAvailableBalance(new BigDecimal("15000000.0000"));
        userWallet.setFrozenBalance(BigDecimal.ZERO.setScale(4));

        escrowWallet = new WalletEntity();
        escrowWallet.setUserId(SystemWalletIds.PLATFORM_ESCROW);
        escrowWallet.setWalletType(WalletType.PLATFORM_ESCROW);
        escrowWallet.setAvailableBalance(BigDecimal.ZERO.setScale(4));
        escrowWallet.setFrozenBalance(BigDecimal.ZERO.setScale(4));

        feeWallet = new WalletEntity();
        feeWallet.setUserId(SystemWalletIds.PLATFORM_FEE);
        feeWallet.setWalletType(WalletType.PLATFORM_FEE);
        feeWallet.setAvailableBalance(BigDecimal.ZERO.setScale(4));
        feeWallet.setFrozenBalance(BigDecimal.ZERO.setScale(4));

        lenient().when(ledgerEntryRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(holdRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(outboxEventRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void holdFundsAppliesUpfrontFullMaxAndDeltaHold() {
        when(walletRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(userWallet));
        when(holdRepository.findByIdForUpdate(new AuctionEscrowHoldId(auctionId, userId)))
                .thenReturn(Optional.empty());

        // First hold: 10M
        var first = commandService.holdFunds(userId, auctionId, new BigDecimal("10000000"), "idem-hold-1");
        assertThat(first.status()).isEqualTo(HoldStatus.HOLD_SUCCESS);
        assertThat(first.heldAmount()).isEqualByComparingTo("10000000.0000");
        assertThat(first.deltaLocked()).isEqualByComparingTo("10000000.0000");
        assertThat(first.availableBalance()).isEqualByComparingTo("5000000.0000");
        assertThat(first.frozenBalance()).isEqualByComparingTo("10000000.0000");

        // Self-raise proxy max: 10M -> 12M locks only 2M delta
        AuctionEscrowHoldEntity existingHold = new AuctionEscrowHoldEntity();
        existingHold.setId(new AuctionEscrowHoldId(auctionId, userId));
        existingHold.setHeldAmount(new BigDecimal("10000000.0000"));
        existingHold.setStatus(EscrowHoldStatus.ACTIVE);
        when(holdRepository.findByIdForUpdate(new AuctionEscrowHoldId(auctionId, userId)))
                .thenReturn(Optional.of(existingHold));

        var deltaHold = commandService.holdFunds(userId, auctionId, new BigDecimal("12000000"), "idem-hold-2");
        assertThat(deltaHold.status()).isEqualTo(HoldStatus.HOLD_SUCCESS);
        assertThat(deltaHold.heldAmount()).isEqualByComparingTo("12000000.0000");
        assertThat(deltaHold.deltaLocked()).isEqualByComparingTo("2000000.0000");
        assertThat(deltaHold.availableBalance()).isEqualByComparingTo("3000000.0000");
        assertThat(deltaHold.frozenBalance()).isEqualByComparingTo("12000000.0000");
    }

    @Test
    void holdFundsIsIdempotentOnSameKeyAndRejectsLowerTarget() {
        AuctionEscrowHoldEntity existingHold = new AuctionEscrowHoldEntity();
        existingHold.setId(new AuctionEscrowHoldId(auctionId, userId));
        existingHold.setHeldAmount(new BigDecimal("10000000.0000"));
        existingHold.setStatus(EscrowHoldStatus.ACTIVE);

        when(walletRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(userWallet));
        when(holdRepository.findByIdForUpdate(new AuctionEscrowHoldId(auctionId, userId)))
                .thenReturn(Optional.of(existingHold));
        when(ledgerEntryRepository.existsByIdempotencyKeyAndWalletIdAndEntryType("idem-1", userId, EntryType.HOLD))
                .thenReturn(true);

        var replay = commandService.holdFunds(userId, auctionId, new BigDecimal("10000000"), "idem-1");
        assertThat(replay.status()).isEqualTo(HoldStatus.HOLD_SUCCESS);
        assertThat(replay.deltaLocked()).isEqualByComparingTo("0.0000");
        verify(ledgerEntryRepository, never()).saveAll(anyList());

        when(ledgerEntryRepository.existsByIdempotencyKeyAndWalletIdAndEntryType("idem-lower", userId, EntryType.HOLD))
                .thenReturn(false);
        var lower = commandService.holdFunds(userId, auctionId, new BigDecimal("9000000"), "idem-lower");
        assertThat(lower.status()).isEqualTo(HoldStatus.INVALID_REQUEST);
    }

    @Test
    void holdFundsReactivatesPreviouslyReleasedHold() {
        AuctionEscrowHoldEntity releasedHold = new AuctionEscrowHoldEntity();
        releasedHold.setId(new AuctionEscrowHoldId(auctionId, userId));
        releasedHold.setHeldAmount(BigDecimal.ZERO.setScale(4));
        releasedHold.setStatus(EscrowHoldStatus.RELEASED);

        when(walletRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(userWallet));
        when(holdRepository.findByIdForUpdate(new AuctionEscrowHoldId(auctionId, userId)))
                .thenReturn(Optional.of(releasedHold));

        var res = commandService.holdFunds(userId, auctionId, new BigDecimal("6000000"), "idem-rebid");
        assertThat(res.status()).isEqualTo(HoldStatus.HOLD_SUCCESS);
        assertThat(res.deltaLocked()).isEqualByComparingTo("6000000.0000");
        assertThat(releasedHold.getStatus()).isEqualTo(EscrowHoldStatus.ACTIVE);
    }

    @Test
    void verifyAvailableFundsHandlesMissingInsufficientAndSufficient() {
        UUID missingId = UUID.randomUUID();
        when(walletRepository.findById(missingId)).thenReturn(Optional.empty());
        var missing = commandService.verifyAvailableFunds(missingId, new BigDecimal("100"));
        assertThat(missing.sufficient()).isFalse();
        assertThat(missing.reason()).isEqualTo("WALLET_NOT_FOUND");

        when(walletRepository.findById(userId)).thenReturn(Optional.of(userWallet));
        var ok = commandService.verifyAvailableFunds(userId, new BigDecimal("15000000"));
        assertThat(ok.sufficient()).isTrue();

        var poor = commandService.verifyAvailableFunds(userId, new BigDecimal("16000000"));
        assertThat(poor.sufficient()).isFalse();
        assertThat(poor.reason()).isEqualTo("INSUFFICIENT_FUNDS");
    }

    @Test
    void captureAndReleaseRemainderTransfersFinalPriceAndReleasesExcess() {
        userWallet.setAvailableBalance(new BigDecimal("3000000.0000"));
        userWallet.setFrozenBalance(new BigDecimal("12000000.0000"));

        AuctionEscrowHoldEntity activeHold = new AuctionEscrowHoldEntity();
        activeHold.setId(new AuctionEscrowHoldId(auctionId, userId));
        activeHold.setHeldAmount(new BigDecimal("12000000.0000"));
        activeHold.setStatus(EscrowHoldStatus.ACTIVE);

        when(walletRepository.findAllByUserIdInOrderByUserIdAscForUpdate(any()))
                .thenReturn(List.of(escrowWallet, userWallet));
        when(holdRepository.findByIdForUpdate(new AuctionEscrowHoldId(auctionId, userId)))
                .thenReturn(Optional.of(activeHold));

        commandService.captureAndReleaseRemainder(auctionId, userId, new BigDecimal("9500000"), "settle-1");

        assertThat(escrowWallet.getAvailableBalance()).isEqualByComparingTo("9500000.0000");
        assertThat(userWallet.getFrozenBalance()).isEqualByComparingTo("0.0000");
        assertThat(userWallet.getAvailableBalance()).isEqualByComparingTo("5500000.0000");
        assertThat(activeHold.getStatus()).isEqualTo(EscrowHoldStatus.CAPTURED);
        assertThat(activeHold.getHeldAmount()).isEqualByComparingTo("0.0000");

        ArgumentCaptor<OutboxEventEntity> outboxCaptor = ArgumentCaptor.forClass(OutboxEventEntity.class);
        verify(outboxEventRepository, times(2)).save(outboxCaptor.capture());
        assertThat(outboxCaptor.getAllValues())
                .extracting(OutboxEventEntity::getEventType)
                .containsExactly("AUCTION_FUNDS_CAPTURED", "WALLET_BALANCE_UPDATED");
    }

    @Test
    void payoutOrderSplitsNinetyFivePercentToSellerAndFivePercentFee() {
        UUID sellerId = UUID.randomUUID();
        WalletEntity sellerWallet = new WalletEntity();
        sellerWallet.setUserId(sellerId);
        sellerWallet.setWalletType(WalletType.USER);
        sellerWallet.setAvailableBalance(BigDecimal.ZERO.setScale(4));
        sellerWallet.setFrozenBalance(BigDecimal.ZERO.setScale(4));

        escrowWallet.setAvailableBalance(new BigDecimal("10000000.0000"));

        when(walletRepository.findAllByUserIdInOrderByUserIdAscForUpdate(any()))
                .thenReturn(List.of(escrowWallet, feeWallet, sellerWallet));

        commandService.payoutOrder(UUID.randomUUID(), sellerId, new BigDecimal("10000000"), "payout-1");

        assertThat(escrowWallet.getAvailableBalance()).isEqualByComparingTo("0.0000");
        assertThat(sellerWallet.getAvailableBalance()).isEqualByComparingTo("9500000.0000");
        assertThat(feeWallet.getAvailableBalance()).isEqualByComparingTo("500000.0000");
    }

    @Test
    void cancelHoldReleasesActiveHoldAndIsIdempotentOnAlreadyReleased() {
        userWallet.setAvailableBalance(new BigDecimal("5000000.0000"));
        userWallet.setFrozenBalance(new BigDecimal("10000000.0000"));

        AuctionEscrowHoldEntity activeHold = new AuctionEscrowHoldEntity();
        activeHold.setId(new AuctionEscrowHoldId(auctionId, userId));
        activeHold.setHeldAmount(new BigDecimal("10000000.0000"));
        activeHold.setStatus(EscrowHoldStatus.ACTIVE);

        when(walletRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(userWallet));
        when(holdRepository.findByIdForUpdate(new AuctionEscrowHoldId(auctionId, userId)))
                .thenReturn(Optional.of(activeHold));

        var res = commandService.cancelHold(userId, auctionId, "cancel-1", "gRPC timeout");
        assertThat(res.status()).isEqualTo(CancelHoldStatus.CANCELLED);
        assertThat(res.releasedAmount()).isEqualByComparingTo("10000000.0000");
        assertThat(userWallet.getAvailableBalance()).isEqualByComparingTo("15000000.0000");
        assertThat(userWallet.getFrozenBalance()).isEqualByComparingTo("0.0000");
        assertThat(activeHold.getStatus()).isEqualTo(EscrowHoldStatus.RELEASED);

        var already = commandService.cancelHold(userId, auctionId, "cancel-2", "retry");
        assertThat(already.status()).isEqualTo(CancelHoldStatus.ALREADY_RELEASED);
    }
}
