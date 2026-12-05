package com.bidvault.auction.service;

import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.common.web.exception.BidVaultException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

/**
 * Pure deterministic implementation of SPEC.md Flow B Atomic Proxy Bidding rules.
 */
public final class ProxyBiddingCalculator {

    private static final BigDecimal ZERO = BigDecimal.ZERO;

    public enum FinancialBranch {
        HOLD_INCOMING,
        HOLD_SELF_RAISE,
        VERIFY_LOSING_INCOMING
    }

    public record Outcome(
            UUID newWinnerId,
            UUID previousLeaderToRelease,
            BigDecimal previousLeaderHeldAmount,
            BigDecimal newCurrentPrice,
            BigDecimal newLeaderMaxAmount,
            FinancialBranch financialBranch,
            BigDecimal walletActionTargetAmount,
            boolean writeCounterAutoBid,
            BigDecimal counterAutoBidAmount
    ) {
    }

    private ProxyBiddingCalculator() {
    }

    public static BigDecimal normalizePositiveAmount(BigDecimal raw) {
        if (raw == null || raw.compareTo(ZERO) <= 0 || raw.stripTrailingZeros().scale() > 4) {
            throw new BidVaultException(AuctionErrorCode.INVALID_BID_AMOUNT);
        }
        return raw.setScale(4, RoundingMode.UNNECESSARY);
    }

    public static Outcome calculate(
            AuctionEntity auction,
            UUID bidderId,
            BigDecimal rawMaxB,
            BigDecimal currentLeaderMax
    ) {
        BigDecimal maxB = normalizePositiveAmount(rawMaxB);
        if (auction.getSellerId().equals(bidderId)) {
            throw new BidVaultException(AuctionErrorCode.SELLER_CANNOT_BID);
        }

        BigDecimal startPrice = auction.getStartPrice().setScale(4, RoundingMode.UNNECESSARY);
        BigDecimal currentPrice = auction.getCurrentPrice().setScale(4, RoundingMode.UNNECESSARY);
        BigDecimal stepPrice = auction.getStepPrice().setScale(4, RoundingMode.UNNECESSARY);
        UUID currentWinnerId = auction.getWinnerId();

        // Case 1: First valid bid on the auction.
        if (currentWinnerId == null) {
            if (maxB.compareTo(startPrice) < 0) {
                throw new BidVaultException(AuctionErrorCode.BID_TOO_LOW);
            }
            return new Outcome(
                    bidderId, null, null, startPrice, maxB,
                    FinancialBranch.HOLD_INCOMING, maxB, false, null
            );
        }

        BigDecimal maxA = (currentLeaderMax != null ? currentLeaderMax : currentPrice)
                .setScale(4, RoundingMode.UNNECESSARY);

        // Case 2: Current leader raises their own proxy ceiling without moving display price.
        if (bidderId.equals(currentWinnerId)) {
            if (maxB.compareTo(maxA) <= 0) {
                throw new BidVaultException(AuctionErrorCode.MAX_BID_NOT_HIGHER);
            }
            return new Outcome(
                    currentWinnerId, null, null, currentPrice, maxB,
                    FinancialBranch.HOLD_SELF_RAISE, maxB, false, null
            );
        }

        // Cases 3-5: Challenger vs existing leader.
        BigDecimal minNextBid = currentPrice.add(stepPrice).setScale(4, RoundingMode.UNNECESSARY);
        if (maxB.compareTo(minNextBid) < 0) {
            throw new BidVaultException(AuctionErrorCode.BID_TOO_LOW);
        }

        int cmp = maxB.compareTo(maxA);
        if (cmp > 0) {
            BigDecimal newDisplay = maxB.min(maxA.add(stepPrice)).setScale(4, RoundingMode.UNNECESSARY);
            return new Outcome(
                    bidderId, currentWinnerId, maxA, newDisplay, maxB,
                    FinancialBranch.HOLD_INCOMING, maxB, false, null
            );
        }

        // Tie (cmp == 0) favors first-come leader; losing challenger pushes price up to min(maxA, maxB + step).
        BigDecimal newDisplay = (cmp == 0)
                ? maxA
                : maxA.min(maxB.add(stepPrice)).setScale(4, RoundingMode.UNNECESSARY);
        return new Outcome(
                currentWinnerId, null, null, newDisplay, maxA,
                FinancialBranch.VERIFY_LOSING_INCOMING, maxB, true, newDisplay
        );
    }
}
