package com.bidvault.auction.service;

import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.auction.grpc.WalletGrpcClient;
import com.bidvault.auction.model.dto.BidPlacementResponse;
import com.bidvault.auction.model.entity.SagaTransactionEntity;
import com.bidvault.auction.service.saga.BidSagaService;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.ErrorDescriptor;
import com.bidvault.proto.wallet.v1.HoldFundsResponse;
import com.bidvault.proto.wallet.v1.HoldStatus;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BidPlacementService {

    private final RedisAuctionCacheService redisCacheService;
    private final AuctionLockSupport lockSupport;
    private final BidCommitTxService bidCommitTxService;
    private final WalletGrpcClient walletGrpcClient;
    private final BidSagaService bidSagaService;

    public BidPlacementResponse placeBid(
            UUID auctionId,
            UUID bidderId,
            BigDecimal rawMaxAmount,
            String idempotencyKey,
            String ipAddress,
            String deviceFingerprint,
            String correlationId,
            Instant now
    ) {
        BigDecimal maxAmount = ProxyBiddingCalculator.normalizePositiveAmount(rawMaxAmount);

        RedisAuctionCacheService.FastPathDecision fastDecision = redisCacheService.preValidateAndCheckIdempotency(
                auctionId, bidderId, maxAmount, idempotencyKey, now);

        BidPlacementResponse early = handleFastPathDecision(idempotencyKey, fastDecision);
        if (early != null) {
            return early;
        }

        try {
            return lockSupport.withAuctionLock(auctionId, () -> placeBidLocked(
                    auctionId, bidderId, maxAmount, idempotencyKey, ipAddress, deviceFingerprint, correlationId, now));
        } catch (BidVaultException ex) {
            if (isTransientStatus(ex.getErrorDescriptor().httpStatus())) {
                redisCacheService.deleteIdempotencyKey(idempotencyKey);
            }
            throw ex;
        } catch (RuntimeException ex) {
            redisCacheService.deleteIdempotencyKey(idempotencyKey);
            throw ex;
        }
    }

    private BidPlacementResponse placeBidLocked(
            UUID auctionId,
            UUID bidderId,
            BigDecimal maxAmount,
            String idempotencyKey,
            String ipAddress,
            String deviceFingerprint,
            String correlationId,
            Instant now
    ) {
        // Re-check idempotency inside lock in case an identical request completed while waiting.
        RedisAuctionCacheService.FastPathDecision lockedCheck = redisCacheService.preValidateAndCheckIdempotency(
                auctionId, bidderId, maxAmount, idempotencyKey, now);
        if (lockedCheck.status() == RedisAuctionCacheService.FastPathStatus.CACHED) {
            return resolveCached(lockedCheck.cachedPayload());
        }

        BidCommitTxService.PreparedBidPlan plan;
        try {
            plan = bidCommitTxService.loadAndCalculate(auctionId, bidderId, maxAmount, now);
        } catch (BidVaultException ex) {
            cacheTerminalDomainError(idempotencyKey, ex.getErrorDescriptor());
            throw ex;
        }

        ProxyBiddingCalculator.Outcome outcome = plan.outcome();
        if (outcome.financialBranch() == ProxyBiddingCalculator.FinancialBranch.VERIFY_LOSING_INCOMING) {
            return executeVerifyBranch(
                    auctionId, bidderId, maxAmount, outcome, idempotencyKey, ipAddress, deviceFingerprint, correlationId, now);
        }
        return executeHoldBranch(
                auctionId, bidderId, maxAmount, outcome, idempotencyKey, ipAddress, deviceFingerprint, correlationId, now);
    }

    private BidPlacementResponse executeVerifyBranch(
            UUID auctionId,
            UUID bidderId,
            BigDecimal maxAmount,
            ProxyBiddingCalculator.Outcome outcome,
            String idempotencyKey,
            String ipAddress,
            String deviceFingerprint,
            String correlationId,
            Instant now
    ) {
        VerifyAvailableFundsResponse verify = walletGrpcClient.verifyAvailableFunds(
                bidderId, outcome.walletActionTargetAmount(), correlationId);
        if (!verify.getSufficient()) {
            bidCommitTxService.recordRejectedBid(
                    auctionId, bidderId, maxAmount, idempotencyKey, ipAddress, deviceFingerprint);
            cacheTerminalDomainError(idempotencyKey, AuctionErrorCode.INSUFFICIENT_FUNDS);
            throw new BidVaultException(AuctionErrorCode.INSUFFICIENT_FUNDS);
        }

        BidCommitTxService.CommitResult committed = bidCommitTxService.commitAcceptedBid(
                auctionId, bidderId, maxAmount, outcome, null, idempotencyKey, ipAddress, deviceFingerprint, now);
        redisCacheService.syncAuctionState(committed.updatedAuction());
        redisCacheService.cacheSuccessResponse(idempotencyKey, committed.response());
        return committed.response();
    }

    private BidPlacementResponse executeHoldBranch(
            UUID auctionId,
            UUID bidderId,
            BigDecimal maxAmount,
            ProxyBiddingCalculator.Outcome outcome,
            String idempotencyKey,
            String ipAddress,
            String deviceFingerprint,
            String correlationId,
            Instant now
    ) {
        SagaTransactionEntity saga = bidSagaService.startPlaceBidSaga(
                auctionId, bidderId, outcome.walletActionTargetAmount(), idempotencyKey);

        HoldFundsResponse holdResponse;
        try {
            holdResponse = walletGrpcClient.holdFunds(
                    bidderId, auctionId, outcome.walletActionTargetAmount(), idempotencyKey, correlationId);
        } catch (RuntimeException ex) {
            bidSagaService.compensateHold(saga.getId(), "Wallet gRPC failure/timeout: " + ex.getMessage());
            throw ex;
        }

        if (holdResponse.getStatus() != HoldStatus.HOLD_SUCCESS) {
            bidSagaService.markFailed(saga.getId(), "Wallet hold rejected: " + holdResponse.getStatus());
            bidCommitTxService.recordRejectedBid(
                    auctionId, bidderId, maxAmount, idempotencyKey, ipAddress, deviceFingerprint);
            cacheTerminalDomainError(idempotencyKey, AuctionErrorCode.INSUFFICIENT_FUNDS);
            throw new BidVaultException(AuctionErrorCode.INSUFFICIENT_FUNDS);
        }

        try {
            BidCommitTxService.CommitResult committed = bidCommitTxService.commitAcceptedBid(
                    auctionId, bidderId, maxAmount, outcome, saga.getId(),
                    idempotencyKey, ipAddress, deviceFingerprint, now);
            redisCacheService.syncAuctionState(committed.updatedAuction());
            redisCacheService.cacheSuccessResponse(idempotencyKey, committed.response());
            return committed.response();
        } catch (RuntimeException ex) {
            bidSagaService.compensateHold(saga.getId(), "DB commit failure after hold: " + ex.getMessage());
            throw ex;
        }
    }

    private BidPlacementResponse handleFastPathDecision(
            String idempotencyKey,
            RedisAuctionCacheService.FastPathDecision decision
    ) {
        return switch (decision.status()) {
            case CACHED -> resolveCached(decision.cachedPayload());
            case REJECT_NOT_ACTIVE -> rejectFast(idempotencyKey, AuctionErrorCode.INVALID_AUCTION_STATE);
            case REJECT_EXPIRED -> rejectFast(idempotencyKey, AuctionErrorCode.AUCTION_EXPIRED);
            case REJECT_BID_TOO_LOW -> rejectFast(idempotencyKey, AuctionErrorCode.BID_TOO_LOW);
            case PASS, CACHE_MISS -> null;
        };
    }

    private BidPlacementResponse rejectFast(String idempotencyKey, AuctionErrorCode code) {
        cacheTerminalDomainError(idempotencyKey, code);
        throw new BidVaultException(code);
    }

    private BidPlacementResponse resolveCached(String json) {
        RedisAuctionCacheService.CachedIdempotencyRecord record = redisCacheService.parseCachedRecord(json);
        if (record == null) {
            return null;
        }
        if (record.httpStatus() == 200 && record.response() != null) {
            return record.response();
        }
        if (record.errorCode() != null) {
            for (AuctionErrorCode code : AuctionErrorCode.values()) {
                if (code.code().equals(record.errorCode())) {
                    throw new BidVaultException(code);
                }
            }
        }
        throw new BidVaultException(AuctionErrorCode.INVALID_AUCTION_STATE);
    }

    private void cacheTerminalDomainError(String idempotencyKey, ErrorDescriptor descriptor) {
        if (!isTransientStatus(descriptor.httpStatus())) {
            redisCacheService.cacheErrorResponse(idempotencyKey, descriptor.httpStatus(), descriptor.code());
        }
    }

    private static boolean isTransientStatus(int httpStatus) {
        return httpStatus == 429 || httpStatus >= 500;
    }
}
