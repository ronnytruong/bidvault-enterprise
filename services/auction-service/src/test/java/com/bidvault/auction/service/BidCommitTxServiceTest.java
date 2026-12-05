package com.bidvault.auction.service;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.auction.model.entity.BidEntity;
import com.bidvault.auction.model.entity.OutboxEventEntity;
import com.bidvault.auction.model.entity.ProxyBidEntity;
import com.bidvault.auction.model.entity.ProxyBidId;
import com.bidvault.auction.model.entity.SagaTransactionEntity;
import com.bidvault.auction.repository.AuctionRepository;
import com.bidvault.auction.repository.BidRepository;
import com.bidvault.auction.repository.OutboxEventRepository;
import com.bidvault.auction.repository.ProxyBidRepository;
import com.bidvault.auction.repository.SagaTransactionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BidCommitTxServiceTest {

    @Mock
    private AuctionRepository auctionRepository;
    @Mock
    private ProxyBidRepository proxyBidRepository;
    @Mock
    private BidRepository bidRepository;
    @Mock
    private SagaTransactionRepository sagaRepository;
    @Mock
    private OutboxEventRepository outboxRepository;

    private BidCommitTxService commitTxService;

    @BeforeEach
    void setUp() {
        commitTxService = new BidCommitTxService(
                auctionRepository, proxyBidRepository, bidRepository,
                sagaRepository, outboxRepository, new ObjectMapper(), new AuctionProperties()
        );
    }

    @Test
    void triggersAntiSnipingExtendBy30sWithinFinal15sAndEmitsOutbox() {
        UUID auctionId = UUID.randomUUID();
        UUID sellerId = UUID.randomUUID();
        UUID prevWinner = UUID.randomUUID();
        UUID newWinner = UUID.randomUUID();
        UUID sagaId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-05T10:00:00Z");
        Instant initialEnd = now.plusSeconds(10);

        AuctionEntity auction = new AuctionEntity();
        auction.setId(auctionId);
        auction.setSellerId(sellerId);
        auction.setStartPrice(new BigDecimal("1000.0000"));
        auction.setCurrentPrice(new BigDecimal("1200.0000"));
        auction.setStepPrice(new BigDecimal("100.0000"));
        auction.setWinnerId(prevWinner);
        auction.setStatus(AuctionStatus.ACTIVE);
        auction.setStartTime(now.minusSeconds(300));
        auction.setEndTime(initialEnd);
        auction.setAntiSnipeCount(2);
        auction.setMaxAntiSnipeCount(10);

        SagaTransactionEntity saga = new SagaTransactionEntity();
        saga.setId(sagaId);

        when(auctionRepository.findById(auctionId)).thenReturn(Optional.of(auction));
        when(auctionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(proxyBidRepository.findById(new ProxyBidId(auctionId, newWinner))).thenReturn(Optional.empty());
        when(sagaRepository.findById(sagaId)).thenReturn(Optional.of(saga));

        var outcome = new ProxyBiddingCalculator.Outcome(
                newWinner, prevWinner, new BigDecimal("1500.0000"),
                new BigDecimal("1600.0000"), new BigDecimal("2000.0000"),
                ProxyBiddingCalculator.FinancialBranch.HOLD_INCOMING,
                new BigDecimal("2000.0000"), false, null
        );

        var result = commitTxService.commitAcceptedBid(
                auctionId, newWinner, new BigDecimal("2000.0000"), outcome,
                sagaId, "idem-1", "127.0.0.1", "fp-1", now
        );

        assertThat(result.response().antiSniped()).isTrue();
        assertThat(result.response().antiSnipeCount()).isEqualTo(3);
        assertThat(result.response().endTime()).isEqualTo(initialEnd.plusSeconds(30));

        ArgumentCaptor<OutboxEventEntity> outboxCaptor = ArgumentCaptor.forClass(OutboxEventEntity.class);
        verify(outboxRepository, times(2)).save(outboxCaptor.capture());
        assertThat(outboxCaptor.getAllValues())
                .extracting(OutboxEventEntity::getEventType)
                .containsExactly("AUCTION_BID_ACCEPTED", "WALLET_RELEASE_PREVIOUS");

        verify(bidRepository).save(any(BidEntity.class));
        verify(proxyBidRepository).save(any(ProxyBidEntity.class));
    }

    @Test
    void doesNotExtendWhenAntiSnipeCountReachedMax() {
        UUID auctionId = UUID.randomUUID();
        UUID bidder = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-05T10:00:00Z");
        Instant initialEnd = now.plusSeconds(5);

        AuctionEntity auction = new AuctionEntity();
        auction.setId(auctionId);
        auction.setSellerId(UUID.randomUUID());
        auction.setStartPrice(new BigDecimal("1000.0000"));
        auction.setCurrentPrice(new BigDecimal("1000.0000"));
        auction.setStepPrice(new BigDecimal("100.0000"));
        auction.setStatus(AuctionStatus.ACTIVE);
        auction.setStartTime(now.minusSeconds(100));
        auction.setEndTime(initialEnd);
        auction.setAntiSnipeCount(10);
        auction.setMaxAntiSnipeCount(10);

        when(auctionRepository.findById(auctionId)).thenReturn(Optional.of(auction));
        when(auctionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(proxyBidRepository.findById(any())).thenReturn(Optional.empty());

        var outcome = new ProxyBiddingCalculator.Outcome(
                bidder, null, null, new BigDecimal("1000.0000"), new BigDecimal("1000.0000"),
                ProxyBiddingCalculator.FinancialBranch.HOLD_INCOMING, new BigDecimal("1000.0000"), false, null
        );

        var result = commitTxService.commitAcceptedBid(
                auctionId, bidder, new BigDecimal("1000.0000"), outcome,
                null, "idem-2", "127.0.0.1", "fp-2", now
        );

        assertThat(result.response().antiSniped()).isFalse();
        assertThat(result.response().endTime()).isEqualTo(initialEnd);
    }
}
