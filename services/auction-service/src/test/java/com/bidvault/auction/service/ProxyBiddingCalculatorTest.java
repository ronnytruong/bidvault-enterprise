package com.bidvault.auction.service;

import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.common.web.exception.BidVaultException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProxyBiddingCalculatorTest {

    private final UUID sellerId = UUID.randomUUID();
    private final UUID userA = UUID.randomUUID();
    private final UUID userB = UUID.randomUUID();

    private AuctionEntity newAuction(BigDecimal startPrice, BigDecimal currentPrice, BigDecimal stepPrice, UUID winnerId) {
        AuctionEntity a = new AuctionEntity();
        a.setId(UUID.randomUUID());
        a.setSellerId(sellerId);
        a.setStartPrice(startPrice.setScale(4));
        a.setCurrentPrice(currentPrice.setScale(4));
        a.setStepPrice(stepPrice.setScale(4));
        a.setWinnerId(winnerId);
        a.setStatus(AuctionStatus.ACTIVE);
        return a;
    }

    @Test
    void firstBidderLocksFullMaxAndSetsCurrentPriceToStartPrice() {
        AuctionEntity auction = newAuction(new BigDecimal("1000"), new BigDecimal("1000"), new BigDecimal("100"), null);

        var outcome = ProxyBiddingCalculator.calculate(auction, userA, new BigDecimal("2500"), null);

        assertThat(outcome.newWinnerId()).isEqualTo(userA);
        assertThat(outcome.newCurrentPrice()).isEqualByComparingTo("1000.0000");
        assertThat(outcome.newLeaderMaxAmount()).isEqualByComparingTo("2500.0000");
        assertThat(outcome.financialBranch()).isEqualTo(ProxyBiddingCalculator.FinancialBranch.HOLD_INCOMING);
        assertThat(outcome.walletActionTargetAmount()).isEqualByComparingTo("2500.0000");
        assertThat(outcome.previousLeaderToRelease()).isNull();
        assertThat(outcome.writeCounterAutoBid()).isFalse();
    }

    @Test
    void currentWinnerSelfRaisesMaxWithoutChangingDisplayPrice() {
        AuctionEntity auction = newAuction(new BigDecimal("1000"), new BigDecimal("1200"), new BigDecimal("100"), userA);

        var outcome = ProxyBiddingCalculator.calculate(auction, userA, new BigDecimal("3000"), new BigDecimal("2000"));

        assertThat(outcome.newWinnerId()).isEqualTo(userA);
        assertThat(outcome.newCurrentPrice()).isEqualByComparingTo("1200.0000");
        assertThat(outcome.newLeaderMaxAmount()).isEqualByComparingTo("3000.0000");
        assertThat(outcome.financialBranch()).isEqualTo(ProxyBiddingCalculator.FinancialBranch.HOLD_SELF_RAISE);
        assertThat(outcome.walletActionTargetAmount()).isEqualByComparingTo("3000.0000");
        assertThat(outcome.previousLeaderToRelease()).isNull();
    }

    @Test
    void currentWinnerCannotLowerOrEqualExistingMax() {
        AuctionEntity auction = newAuction(new BigDecimal("1000"), new BigDecimal("1200"), new BigDecimal("100"), userA);

        assertThatThrownBy(() -> ProxyBiddingCalculator.calculate(
                auction, userA, new BigDecimal("2000"), new BigDecimal("2000")))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.MAX_BID_NOT_HIGHER);
    }

    @Test
    void challengerExceedingLeaderMaxTakesLeadAndReleasesPreviousLeader() {
        AuctionEntity auction = newAuction(new BigDecimal("1000"), new BigDecimal("1200"), new BigDecimal("100"), userA);

        var outcome = ProxyBiddingCalculator.calculate(auction, userB, new BigDecimal("2500"), new BigDecimal("2000"));

        assertThat(outcome.newWinnerId()).isEqualTo(userB);
        assertThat(outcome.newCurrentPrice()).isEqualByComparingTo("2100.0000");
        assertThat(outcome.newLeaderMaxAmount()).isEqualByComparingTo("2500.0000");
        assertThat(outcome.financialBranch()).isEqualTo(ProxyBiddingCalculator.FinancialBranch.HOLD_INCOMING);
        assertThat(outcome.previousLeaderToRelease()).isEqualTo(userA);
        assertThat(outcome.previousLeaderHeldAmount()).isEqualByComparingTo("2000.0000");
    }

    @Test
    void tieOnMaxFavorsExistingFirstLeaderAndVerifiesIncomingBidderOnly() {
        AuctionEntity auction = newAuction(new BigDecimal("1000"), new BigDecimal("1200"), new BigDecimal("100"), userA);

        var outcome = ProxyBiddingCalculator.calculate(auction, userB, new BigDecimal("2000"), new BigDecimal("2000"));

        assertThat(outcome.newWinnerId()).isEqualTo(userA);
        assertThat(outcome.newCurrentPrice()).isEqualByComparingTo("2000.0000");
        assertThat(outcome.financialBranch()).isEqualTo(ProxyBiddingCalculator.FinancialBranch.VERIFY_LOSING_INCOMING);
        assertThat(outcome.walletActionTargetAmount()).isEqualByComparingTo("2000.0000");
        assertThat(outcome.writeCounterAutoBid()).isTrue();
        assertThat(outcome.counterAutoBidAmount()).isEqualByComparingTo("2000.0000");
        assertThat(outcome.previousLeaderToRelease()).isNull();
    }

    @Test
    void losingChallengerPushesPriceToMinOfMaxAOrMaxBPlusStep() {
        AuctionEntity auction = newAuction(new BigDecimal("1000"), new BigDecimal("1200"), new BigDecimal("100"), userA);

        var outcome = ProxyBiddingCalculator.calculate(auction, userB, new BigDecimal("1500"), new BigDecimal("2000"));

        assertThat(outcome.newWinnerId()).isEqualTo(userA);
        assertThat(outcome.newCurrentPrice()).isEqualByComparingTo("1600.0000");
        assertThat(outcome.financialBranch()).isEqualTo(ProxyBiddingCalculator.FinancialBranch.VERIFY_LOSING_INCOMING);
        assertThat(outcome.writeCounterAutoBid()).isTrue();
        assertThat(outcome.counterAutoBidAmount()).isEqualByComparingTo("1600.0000");
    }

    @Test
    void rejectsSellerSelfBidAndTooLowOrExcessScaleAmount() {
        AuctionEntity auction = newAuction(new BigDecimal("1000"), new BigDecimal("1200"), new BigDecimal("100"), userA);

        assertThatThrownBy(() -> ProxyBiddingCalculator.calculate(auction, sellerId, new BigDecimal("1500"), new BigDecimal("2000")))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.SELLER_CANNOT_BID);

        assertThatThrownBy(() -> ProxyBiddingCalculator.calculate(auction, userB, new BigDecimal("1250"), new BigDecimal("2000")))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.BID_TOO_LOW);

        assertThatThrownBy(() -> ProxyBiddingCalculator.normalizePositiveAmount(new BigDecimal("100.12345")))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.INVALID_BID_AMOUNT);
    }
}
