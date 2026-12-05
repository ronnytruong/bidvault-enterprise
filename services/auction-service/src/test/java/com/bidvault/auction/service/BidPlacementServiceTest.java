package com.bidvault.auction.service;

import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.auction.grpc.WalletGrpcClient;
import com.bidvault.auction.model.dto.BidPlacementResponse;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.auction.model.entity.SagaTransactionEntity;
import com.bidvault.auction.service.saga.BidSagaService;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.proto.wallet.v1.HoldFundsResponse;
import com.bidvault.proto.wallet.v1.HoldStatus;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BidPlacementServiceTest {

    @Mock
    private RedisAuctionCacheService redisCacheService;
    @Mock
    private AuctionLockSupport lockSupport;
    @Mock
    private BidCommitTxService bidCommitTxService;
    @Mock
    private WalletGrpcClient walletGrpcClient;
    @Mock
    private BidSagaService bidSagaService;

    private BidPlacementService bidPlacementService;

    private final UUID auctionId = UUID.randomUUID();
    private final UUID bidderId = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-12-05T10:00:00Z");

    @BeforeEach
    void setUp() {
        lenient().when(lockSupport.withAuctionLock(any(), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            var supplier = (java.util.function.Supplier<?>) inv.getArgument(1);
            return supplier.get();
        });
        bidPlacementService = new BidPlacementService(
                redisCacheService, lockSupport, bidCommitTxService, walletGrpcClient, bidSagaService
        );
    }

    @Test
    void fastPathReturnsCachedSuccessWithoutTouchingLockOrWallet() {
        BidPlacementResponse cached = new BidPlacementResponse(
                auctionId, bidderId, "ACCEPTED",
                new BigDecimal("1000.0000"), new BigDecimal("1000.0000"),
                bidderId, now.plusSeconds(600), false, 0, "idem-cached"
        );
        when(redisCacheService.preValidateAndCheckIdempotency(any(), any(), any(), eq("idem-cached"), any()))
                .thenReturn(new RedisAuctionCacheService.FastPathDecision(
                        RedisAuctionCacheService.FastPathStatus.CACHED, "json"));
        when(redisCacheService.parseCachedRecord("json"))
                .thenReturn(new RedisAuctionCacheService.CachedIdempotencyRecord(200, null, cached));

        var res = bidPlacementService.placeBid(
                auctionId, bidderId, new BigDecimal("1500"), "idem-cached", "1.1.1.1", "fp", "cid", now);

        assertThat(res).isEqualTo(cached);
        verifyNoInteractions(lockSupport, bidCommitTxService, walletGrpcClient);
    }

    @Test
    void fastPathRejectsLowBidCaches409AndSkipsLock() {
        when(redisCacheService.preValidateAndCheckIdempotency(any(), any(), any(), eq("idem-low"), any()))
                .thenReturn(new RedisAuctionCacheService.FastPathDecision(
                        RedisAuctionCacheService.FastPathStatus.REJECT_BID_TOO_LOW, "1100"));

        assertThatThrownBy(() -> bidPlacementService.placeBid(
                auctionId, bidderId, new BigDecimal("1050"), "idem-low", "1.1.1.1", "fp", "cid", now))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.BID_TOO_LOW);

        verify(redisCacheService).cacheErrorResponse("idem-low", 409, "AUC_005");
        verifyNoInteractions(lockSupport, walletGrpcClient);
    }

    @Test
    void walletHoldTimeoutTriggersSagaCompensationAndDeletesIdempotencyKey() {
        AuctionEntity auction = new AuctionEntity();
        auction.setId(auctionId);
        auction.setStatus(AuctionStatus.ACTIVE);
        auction.setEndTime(now.plusSeconds(120));

        var outcome = new ProxyBiddingCalculator.Outcome(
                bidderId, null, null, new BigDecimal("1000.0000"), new BigDecimal("2000.0000"),
                ProxyBiddingCalculator.FinancialBranch.HOLD_INCOMING, new BigDecimal("2000.0000"), false, null
        );
        UUID sagaId = UUID.randomUUID();
        SagaTransactionEntity saga = new SagaTransactionEntity();
        saga.setId(sagaId);

        when(redisCacheService.preValidateAndCheckIdempotency(any(), any(), any(), any(), any()))
                .thenReturn(new RedisAuctionCacheService.FastPathDecision(
                        RedisAuctionCacheService.FastPathStatus.PASS, ""));
        when(bidCommitTxService.loadAndCalculate(auctionId, bidderId, new BigDecimal("2000.0000"), now))
                .thenReturn(new BidCommitTxService.PreparedBidPlan(auction, outcome));
        when(bidSagaService.startPlaceBidSaga(auctionId, bidderId, new BigDecimal("2000.0000"), "idem-to"))
                .thenReturn(saga);
        when(walletGrpcClient.holdFunds(any(), any(), any(), eq("idem-to"), eq("cid")))
                .thenThrow(new BidVaultException(AuctionErrorCode.WALLET_UNAVAILABLE));

        assertThatThrownBy(() -> bidPlacementService.placeBid(
                auctionId, bidderId, new BigDecimal("2000"), "idem-to", "1.1.1.1", "fp", "cid", now))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.WALLET_UNAVAILABLE);

        verify(bidSagaService).compensateHold(eq(sagaId), any());
        verify(redisCacheService).deleteIdempotencyKey("idem-to");
        verify(redisCacheService, never()).cacheErrorResponse(eq("idem-to"), anyInt(), any());
    }

    @Test
    void verifyAvailableInsufficientRecordsRejectedBidAndCaches400() {
        AuctionEntity auction = new AuctionEntity();
        auction.setId(auctionId);
        UUID existingLeader = UUID.randomUUID();

        var outcome = new ProxyBiddingCalculator.Outcome(
                existingLeader, null, null, new BigDecimal("1500.0000"), new BigDecimal("2500.0000"),
                ProxyBiddingCalculator.FinancialBranch.VERIFY_LOSING_INCOMING, new BigDecimal("1400.0000"), true, new BigDecimal("1500.0000")
        );

        when(redisCacheService.preValidateAndCheckIdempotency(any(), any(), any(), any(), any()))
                .thenReturn(new RedisAuctionCacheService.FastPathDecision(
                        RedisAuctionCacheService.FastPathStatus.CACHE_MISS, ""));
        when(bidCommitTxService.loadAndCalculate(auctionId, bidderId, new BigDecimal("1400.0000"), now))
                .thenReturn(new BidCommitTxService.PreparedBidPlan(auction, outcome));
        when(walletGrpcClient.verifyAvailableFunds(bidderId, new BigDecimal("1400.0000"), "cid"))
                .thenReturn(VerifyAvailableFundsResponse.newBuilder().setSufficient(false).setReason("INSUFFICIENT_FUNDS").build());

        assertThatThrownBy(() -> bidPlacementService.placeBid(
                auctionId, bidderId, new BigDecimal("1400"), "idem-poor", "1.1.1.1", "fp", "cid", now))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.INSUFFICIENT_FUNDS);

        verify(bidCommitTxService).recordRejectedBid(
                auctionId, bidderId, new BigDecimal("1400.0000"), "idem-poor", "1.1.1.1", "fp");
        verify(redisCacheService).cacheErrorResponse("idem-poor", 400, "AUC_007");
        verifyNoInteractions(bidSagaService);
    }

    @Test
    void happyPathHoldCommitsSyncsRedisAndCaches200() {
        AuctionEntity auction = new AuctionEntity();
        auction.setId(auctionId);
        var outcome = new ProxyBiddingCalculator.Outcome(
                bidderId, null, null, new BigDecimal("1000.0000"), new BigDecimal("2000.0000"),
                ProxyBiddingCalculator.FinancialBranch.HOLD_INCOMING, new BigDecimal("2000.0000"), false, null
        );
        UUID sagaId = UUID.randomUUID();
        SagaTransactionEntity saga = new SagaTransactionEntity();
        saga.setId(sagaId);

        BidPlacementResponse expectedResp = new BidPlacementResponse(
                auctionId, bidderId, "ACCEPTED",
                new BigDecimal("1000.0000"), new BigDecimal("1000.0000"),
                bidderId, now.plusSeconds(600), false, 0, "idem-ok"
        );

        when(redisCacheService.preValidateAndCheckIdempotency(any(), any(), any(), any(), any()))
                .thenReturn(new RedisAuctionCacheService.FastPathDecision(
                        RedisAuctionCacheService.FastPathStatus.PASS, ""));
        when(bidCommitTxService.loadAndCalculate(auctionId, bidderId, new BigDecimal("2000.0000"), now))
                .thenReturn(new BidCommitTxService.PreparedBidPlan(auction, outcome));
        when(bidSagaService.startPlaceBidSaga(auctionId, bidderId, new BigDecimal("2000.0000"), "idem-ok"))
                .thenReturn(saga);
        when(walletGrpcClient.holdFunds(bidderId, auctionId, new BigDecimal("2000.0000"), "idem-ok", "cid"))
                .thenReturn(HoldFundsResponse.newBuilder().setStatus(HoldStatus.HOLD_SUCCESS).build());
        when(bidCommitTxService.commitAcceptedBid(
                auctionId, bidderId, new BigDecimal("2000.0000"), outcome,
                sagaId, "idem-ok", "1.1.1.1", "fp", now))
                .thenReturn(new BidCommitTxService.CommitResult(auction, expectedResp));

        var actual = bidPlacementService.placeBid(
                auctionId, bidderId, new BigDecimal("2000"), "idem-ok", "1.1.1.1", "fp", "cid", now);

        assertThat(actual).isEqualTo(expectedResp);
        verify(redisCacheService).syncAuctionState(auction);
        verify(redisCacheService).cacheSuccessResponse("idem-ok", expectedResp);
    }
}
