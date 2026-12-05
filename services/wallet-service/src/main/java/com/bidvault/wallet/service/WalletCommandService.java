package com.bidvault.wallet.service;

import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.proto.wallet.v1.CancelHoldStatus;
import com.bidvault.proto.wallet.v1.HoldStatus;
import com.bidvault.wallet.exception.WalletErrorCode;
import com.bidvault.wallet.model.dto.WalletBalanceResponse;
import com.bidvault.wallet.model.entity.AccountBucket;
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
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class WalletCommandService {

    public record HoldResult(
            HoldStatus status,
            BigDecimal heldAmount,
            BigDecimal deltaLocked,
            BigDecimal availableBalance,
            BigDecimal frozenBalance,
            String errorMessage
    ) {
    }

    public record VerifyResult(
            boolean sufficient,
            BigDecimal availableBalance,
            String reason
    ) {
    }

    public record CancelResult(
            CancelHoldStatus status,
            BigDecimal releasedAmount
    ) {
    }

    private static final BigDecimal ZERO_MONEY = BigDecimal.ZERO.setScale(4, RoundingMode.UNNECESSARY);
    private static final BigDecimal PLATFORM_FEE_RATE = new BigDecimal("0.05");

    private final WalletRepository walletRepository;
    private final AuctionEscrowHoldRepository holdRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final LedgerPostingTemplate ledgerPostingTemplate;
    private final ObjectMapper objectMapper;

    public WalletCommandService(
            WalletRepository walletRepository,
            AuctionEscrowHoldRepository holdRepository,
            LedgerEntryRepository ledgerEntryRepository,
            OutboxEventRepository outboxEventRepository,
            LedgerPostingTemplate ledgerPostingTemplate,
            ObjectMapper objectMapper
    ) {
        this.walletRepository = walletRepository;
        this.holdRepository = holdRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.ledgerPostingTemplate = ledgerPostingTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public WalletBalanceResponse deposit(UUID userId, BigDecimal rawAmount, String idempotencyKey) {
        BigDecimal amount = LedgerPostingTemplate.normalizePositiveAmount(rawAmount);
        walletRepository.insertIfAbsent(userId, WalletType.USER.name());

        Map<UUID, WalletEntity> locked = lockWalletsInOrder(SystemWalletIds.EXTERNAL_FUNDING, userId);
        WalletEntity fundingWallet = requireWallet(locked, SystemWalletIds.EXTERNAL_FUNDING);
        WalletEntity userWallet = requireWallet(locked, userId);

        if (ledgerEntryRepository.existsByIdempotencyKeyAndWalletIdAndEntryType(idempotencyKey, userId, EntryType.DEPOSIT)) {
            return toBalanceResponse(userWallet);
        }

        ledgerPostingTemplate.postBalancedTransfer(
                fundingWallet, AccountBucket.AVAILABLE,
                userWallet, AccountBucket.AVAILABLE,
                EntryType.DEPOSIT, amount, userId, idempotencyKey
        );
        emitBalanceUpdated(userWallet);
        return toBalanceResponse(userWallet);
    }

    @Transactional
    public WalletBalanceResponse withdraw(UUID userId, BigDecimal rawAmount, String idempotencyKey) {
        BigDecimal amount = LedgerPostingTemplate.normalizePositiveAmount(rawAmount);
        Map<UUID, WalletEntity> locked = lockWalletsInOrder(userId, SystemWalletIds.EXTERNAL_FUNDING);
        WalletEntity userWallet = requireWallet(locked, userId);
        WalletEntity fundingWallet = requireWallet(locked, SystemWalletIds.EXTERNAL_FUNDING);

        if (ledgerEntryRepository.existsByIdempotencyKeyAndWalletIdAndEntryType(idempotencyKey, userId, EntryType.WITHDRAW)) {
            return toBalanceResponse(userWallet);
        }

        ledgerPostingTemplate.postBalancedTransfer(
                userWallet, AccountBucket.AVAILABLE,
                fundingWallet, AccountBucket.AVAILABLE,
                EntryType.WITHDRAW, amount, userId, idempotencyKey
        );
        emitBalanceUpdated(userWallet);
        return toBalanceResponse(userWallet);
    }

    @Transactional
    public HoldResult holdFunds(UUID userId, UUID auctionId, BigDecimal rawTargetMaxAmount, String idempotencyKey) {
        if (userId == null || auctionId == null || idempotencyKey == null || idempotencyKey.isBlank()) {
            return invalidHold("Missing userId, auctionId, or idempotencyKey");
        }
        final BigDecimal targetMax;
        try {
            targetMax = LedgerPostingTemplate.normalizePositiveAmount(rawTargetMaxAmount);
        } catch (BidVaultException ex) {
            return invalidHold(ex.getMessage());
        }

        WalletEntity userWallet = walletRepository.findByIdForUpdate(userId).orElse(null);
        if (userWallet == null || userWallet.getWalletType() != WalletType.USER) {
            return new HoldResult(HoldStatus.WALLET_NOT_FOUND, ZERO_MONEY, ZERO_MONEY, ZERO_MONEY, ZERO_MONEY, "Wallet not found");
        }

        AuctionEscrowHoldId holdId = new AuctionEscrowHoldId(auctionId, userId);
        Optional<AuctionEscrowHoldEntity> existingOpt = holdRepository.findByIdForUpdate(holdId);

        if (ledgerEntryRepository.existsByIdempotencyKeyAndWalletIdAndEntryType(idempotencyKey, userId, EntryType.HOLD)) {
            BigDecimal currentHeld = existingOpt.map(AuctionEscrowHoldEntity::getHeldAmount).orElse(ZERO_MONEY);
            return new HoldResult(HoldStatus.HOLD_SUCCESS, currentHeld, ZERO_MONEY,
                    userWallet.getAvailableBalance(), userWallet.getFrozenBalance(), "");
        }

        AuctionEscrowHoldEntity hold = existingOpt.orElseGet(() -> {
            AuctionEscrowHoldEntity created = new AuctionEscrowHoldEntity();
            created.setId(holdId);
            created.setHeldAmount(ZERO_MONEY);
            created.setStatus(EscrowHoldStatus.ACTIVE);
            return created;
        });

        if (existingOpt.isPresent() && hold.getStatus() == EscrowHoldStatus.CAPTURED) {
            return invalidHold("Escrow hold has already been captured");
        }

        BigDecimal currentHeld = (existingOpt.isPresent() && hold.getStatus() == EscrowHoldStatus.ACTIVE)
                ? hold.getHeldAmount()
                : ZERO_MONEY;
        BigDecimal delta = targetMax.subtract(currentHeld);

        if (delta.compareTo(BigDecimal.ZERO) < 0) {
            return invalidHold("Target hold amount cannot be lower than current held amount");
        }
        if (delta.compareTo(BigDecimal.ZERO) == 0) {
            return new HoldResult(HoldStatus.HOLD_SUCCESS, targetMax, ZERO_MONEY,
                    userWallet.getAvailableBalance(), userWallet.getFrozenBalance(), "");
        }
        if (userWallet.getAvailableBalance().compareTo(delta) < 0) {
            return new HoldResult(HoldStatus.INSUFFICIENT_FUNDS, currentHeld, ZERO_MONEY,
                    userWallet.getAvailableBalance(), userWallet.getFrozenBalance(), "Insufficient available funds");
        }

        ledgerPostingTemplate.postBalancedTransfer(
                userWallet, AccountBucket.AVAILABLE,
                userWallet, AccountBucket.FROZEN,
                EntryType.HOLD, delta, auctionId, idempotencyKey
        );
        hold.setHeldAmount(targetMax);
        hold.setStatus(EscrowHoldStatus.ACTIVE);
        holdRepository.save(hold);
        emitBalanceUpdated(userWallet);

        return new HoldResult(HoldStatus.HOLD_SUCCESS, targetMax, delta,
                userWallet.getAvailableBalance(), userWallet.getFrozenBalance(), "");
    }

    @Transactional(readOnly = true)
    public VerifyResult verifyAvailableFunds(UUID userId, BigDecimal rawRequiredAmount) {
        BigDecimal required = LedgerPostingTemplate.normalizePositiveAmount(rawRequiredAmount);
        return walletRepository.findById(userId)
                .map(w -> {
                    boolean ok = w.getAvailableBalance().compareTo(required) >= 0;
                    return new VerifyResult(ok, w.getAvailableBalance(), ok ? "OK" : "INSUFFICIENT_FUNDS");
                })
                .orElseGet(() -> new VerifyResult(false, ZERO_MONEY, "WALLET_NOT_FOUND"));
    }

    @Transactional
    public CancelResult cancelHold(UUID userId, UUID auctionId, String idempotencyKey, String reason) {
        return releaseInternal(userId, auctionId, idempotencyKey, "WALLET_HOLD_COMPENSATED", reason);
    }

    @Transactional
    public CancelResult releaseFunds(UUID userId, UUID auctionId, String idempotencyKey) {
        return releaseInternal(userId, auctionId, idempotencyKey, "WALLET_BALANCE_UPDATED", "Outbid release");
    }

    @Transactional
    public void captureAndReleaseRemainder(UUID auctionId, UUID winnerId, BigDecimal rawFinalPrice, String idempotencyKey) {
        BigDecimal finalPrice = LedgerPostingTemplate.normalizePositiveAmount(rawFinalPrice);
        Map<UUID, WalletEntity> locked = lockWalletsInOrder(winnerId, SystemWalletIds.PLATFORM_ESCROW);
        WalletEntity winnerWallet = requireWallet(locked, winnerId);
        WalletEntity escrowWallet = requireWallet(locked, SystemWalletIds.PLATFORM_ESCROW);

        AuctionEscrowHoldEntity hold = holdRepository.findByIdForUpdate(new AuctionEscrowHoldId(auctionId, winnerId))
                .orElseThrow(() -> new BidVaultException(WalletErrorCode.HOLD_NOT_FOUND));

        if (hold.getStatus() == EscrowHoldStatus.CAPTURED
                || ledgerEntryRepository.existsByIdempotencyKeyAndReferenceIdAndEntryType(idempotencyKey, auctionId, EntryType.CAPTURE)) {
            return;
        }
        if (hold.getStatus() != EscrowHoldStatus.ACTIVE) {
            throw new BidVaultException(WalletErrorCode.HOLD_NOT_FOUND);
        }
        if (hold.getHeldAmount().compareTo(finalPrice) < 0) {
            throw new BidVaultException(WalletErrorCode.INVALID_AMOUNT);
        }

        ledgerPostingTemplate.postBalancedTransfer(
                winnerWallet, AccountBucket.FROZEN,
                escrowWallet, AccountBucket.AVAILABLE,
                EntryType.CAPTURE, finalPrice, auctionId, idempotencyKey
        );

        BigDecimal remainder = hold.getHeldAmount().subtract(finalPrice).setScale(4, RoundingMode.UNNECESSARY);
        if (remainder.compareTo(BigDecimal.ZERO) > 0) {
            ledgerPostingTemplate.postBalancedTransfer(
                    winnerWallet, AccountBucket.FROZEN,
                    winnerWallet, AccountBucket.AVAILABLE,
                    EntryType.RELEASE, remainder, auctionId, idempotencyKey
            );
        }

        hold.setHeldAmount(ZERO_MONEY);
        hold.setStatus(EscrowHoldStatus.CAPTURED);
        holdRepository.save(hold);

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("auctionId", auctionId);
        eventPayload.put("winnerId", winnerId);
        eventPayload.put("finalPrice", finalPrice);
        eventPayload.put("releasedRemainder", remainder);
        emitOutbox("wallet.events", auctionId.toString(), "AUCTION_FUNDS_CAPTURED", eventPayload);
        emitBalanceUpdated(winnerWallet);
    }

    @Transactional
    public void payoutOrder(UUID orderId, UUID sellerId, BigDecimal rawGrossAmount, String idempotencyKey) {
        BigDecimal grossAmount = LedgerPostingTemplate.normalizePositiveAmount(rawGrossAmount);
        walletRepository.insertIfAbsent(sellerId, WalletType.USER.name());

        Map<UUID, WalletEntity> locked = lockWalletsInOrder(
                SystemWalletIds.PLATFORM_ESCROW, SystemWalletIds.PLATFORM_FEE, sellerId
        );
        WalletEntity escrowWallet = requireWallet(locked, SystemWalletIds.PLATFORM_ESCROW);
        WalletEntity feeWallet = requireWallet(locked, SystemWalletIds.PLATFORM_FEE);
        WalletEntity sellerWallet = requireWallet(locked, sellerId);

        if (ledgerEntryRepository.existsByIdempotencyKeyAndReferenceIdAndEntryType(idempotencyKey, orderId, EntryType.PAYOUT)) {
            return;
        }
        if (escrowWallet.getAvailableBalance().compareTo(grossAmount) < 0) {
            throw new BidVaultException(WalletErrorCode.INSUFFICIENT_ESCROW);
        }

        BigDecimal fee = grossAmount.multiply(PLATFORM_FEE_RATE).setScale(4, RoundingMode.HALF_UP);
        BigDecimal sellerPayout = grossAmount.subtract(fee).setScale(4, RoundingMode.UNNECESSARY);

        ledgerPostingTemplate.postBalancedTransfer(
                escrowWallet, AccountBucket.AVAILABLE,
                sellerWallet, AccountBucket.AVAILABLE,
                EntryType.PAYOUT, sellerPayout, orderId, idempotencyKey
        );
        if (fee.compareTo(BigDecimal.ZERO) > 0) {
            ledgerPostingTemplate.postBalancedTransfer(
                    escrowWallet, AccountBucket.AVAILABLE,
                    feeWallet, AccountBucket.AVAILABLE,
                    EntryType.FEE, fee, orderId, idempotencyKey
            );
        }
        emitBalanceUpdated(sellerWallet);
    }

    private CancelResult releaseInternal(
            UUID userId,
            UUID auctionId,
            String idempotencyKey,
            String outboxEventType,
            String reason
    ) {
        WalletEntity userWallet = walletRepository.findByIdForUpdate(userId).orElse(null);
        if (userWallet == null) {
            return new CancelResult(CancelHoldStatus.NOT_FOUND, ZERO_MONEY);
        }
        AuctionEscrowHoldEntity hold = holdRepository.findByIdForUpdate(new AuctionEscrowHoldId(auctionId, userId)).orElse(null);
        if (hold == null) {
            return new CancelResult(CancelHoldStatus.NOT_FOUND, ZERO_MONEY);
        }
        if (hold.getStatus() == EscrowHoldStatus.RELEASED) {
            return new CancelResult(CancelHoldStatus.ALREADY_RELEASED, ZERO_MONEY);
        }
        if (hold.getStatus() == EscrowHoldStatus.CAPTURED) {
            throw new BidVaultException(WalletErrorCode.HOLD_ALREADY_CAPTURED);
        }
        if (ledgerEntryRepository.existsByIdempotencyKeyAndWalletIdAndEntryType(idempotencyKey, userId, EntryType.RELEASE)) {
            return new CancelResult(CancelHoldStatus.CANCELLED, ZERO_MONEY);
        }

        BigDecimal releaseAmount = hold.getHeldAmount();
        if (releaseAmount.compareTo(BigDecimal.ZERO) > 0) {
            ledgerPostingTemplate.postBalancedTransfer(
                    userWallet, AccountBucket.FROZEN,
                    userWallet, AccountBucket.AVAILABLE,
                    EntryType.RELEASE, releaseAmount, auctionId, idempotencyKey
            );
        }
        hold.setHeldAmount(ZERO_MONEY);
        hold.setStatus(EscrowHoldStatus.RELEASED);
        holdRepository.save(hold);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("auctionId", auctionId);
        payload.put("userId", userId);
        payload.put("releasedAmount", releaseAmount);
        payload.put("availableBalance", userWallet.getAvailableBalance());
        payload.put("frozenBalance", userWallet.getFrozenBalance());
        if (reason != null && !reason.isBlank()) {
            payload.put("reason", reason);
        }
        emitOutbox("wallet.events", userId.toString(), outboxEventType, payload);
        return new CancelResult(CancelHoldStatus.CANCELLED, releaseAmount);
    }

    private Map<UUID, WalletEntity> lockWalletsInOrder(UUID... ids) {
        List<UUID> sortedIds = Arrays.stream(ids).distinct().sorted().toList();
        return walletRepository.findAllByUserIdInOrderByUserIdAscForUpdate(sortedIds).stream()
                .collect(Collectors.toMap(WalletEntity::getUserId, Function.identity()));
    }

    private static WalletEntity requireWallet(Map<UUID, WalletEntity> locked, UUID id) {
        WalletEntity wallet = locked.get(id);
        if (wallet == null) {
            throw new BidVaultException(WalletErrorCode.WALLET_NOT_FOUND);
        }
        return wallet;
    }

    private static HoldResult invalidHold(String msg) {
        return new HoldResult(HoldStatus.INVALID_REQUEST, ZERO_MONEY, ZERO_MONEY, ZERO_MONEY, ZERO_MONEY, msg);
    }

    private void emitBalanceUpdated(WalletEntity wallet) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", wallet.getUserId());
        payload.put("availableBalance", wallet.getAvailableBalance());
        payload.put("frozenBalance", wallet.getFrozenBalance());
        emitOutbox("wallet.events", wallet.getUserId().toString(), "WALLET_BALANCE_UPDATED", payload);
    }

    private void emitOutbox(String aggregateType, String aggregateId, String eventType, Map<String, Object> payload) {
        OutboxEventEntity event = new OutboxEventEntity();
        event.setAggregateType(aggregateType);
        event.setAggregateId(aggregateId);
        event.setEventType(eventType);
        try {
            event.setPayload(objectMapper.writeValueAsString(payload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize outbox payload", e);
        }
        outboxEventRepository.save(event);
    }

    private static WalletBalanceResponse toBalanceResponse(WalletEntity w) {
        return new WalletBalanceResponse(w.getUserId(), w.getWalletType(), w.getAvailableBalance(), w.getFrozenBalance(), w.getUpdatedAt());
    }
}
