package com.bidvault.auction.service;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.auction.model.entity.OutboxEventEntity;
import com.bidvault.auction.repository.AuctionRepository;
import com.bidvault.auction.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuctionCloseSchedulerTest {

    @Mock
    private AuctionLifecycleService lifecycleService;
    @Mock
    private RedisAuctionCacheService redisCacheService;
    @Mock
    private AuctionLockSupport lockSupport;
    @Mock
    private AuctionRepository auctionRepository;
    @Mock
    private OutboxEventRepository outboxRepository;

    private AuctionCloseScheduler scheduler;

    @BeforeEach
    void setUp() {
        lenient().when(lockSupport.withAuctionLock(any(), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            var supplier = (java.util.function.Supplier<?>) inv.getArgument(1);
            return supplier.get();
        });
        scheduler = new AuctionCloseScheduler(
                lifecycleService, redisCacheService, lockSupport, auctionRepository,
                outboxRepository, new ObjectMapper(), TransactionOperations.withoutTransaction(), new AuctionProperties()
        );
    }

    @Test
    void closesDueActiveAuctionAndEmitsSettleOutbox() {
        UUID auctionId = UUID.randomUUID();
        UUID winnerId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-05T10:00:00Z");

        AuctionEntity auction = new AuctionEntity();
        auction.setId(auctionId);
        auction.setStatus(AuctionStatus.ACTIVE);
        auction.setWinnerId(winnerId);
        auction.setCurrentPrice(new BigDecimal("5000000.0000"));
        auction.setEndTime(now.minusSeconds(2));

        when(redisCacheService.pollDueAuctionIds(eqNow(now), anyInt())).thenReturn(List.of(auctionId));
        when(auctionRepository.findById(auctionId)).thenReturn(Optional.of(auction));
        when(auctionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        scheduler.processDueAuctions(now);

        assertThat(auction.getStatus()).isEqualTo(AuctionStatus.ENDED);
        verify(lifecycleService).activateDueScheduledAuctions(now);
        verify(redisCacheService).syncAuctionState(auction);

        ArgumentCaptor<OutboxEventEntity> captor = ArgumentCaptor.forClass(OutboxEventEntity.class);
        verify(outboxRepository, times(2)).save(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(OutboxEventEntity::getEventType)
                .containsExactly("AUCTION_SETTLE_INITIATED", "AUCTION_ENDED");
    }

    @Test
    void skipsAuctionExtendedByAntiSnipingInsideLock() {
        UUID auctionId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-05T10:00:00Z");

        AuctionEntity auction = new AuctionEntity();
        auction.setId(auctionId);
        auction.setStatus(AuctionStatus.ACTIVE);
        auction.setEndTime(now.plusSeconds(25));

        when(auctionRepository.findById(auctionId)).thenReturn(Optional.of(auction));

        scheduler.closeAuctionIfDue(auctionId, now);

        assertThat(auction.getStatus()).isEqualTo(AuctionStatus.ACTIVE);
        verify(outboxRepository, never()).save(any());
        verify(redisCacheService).syncAuctionState(auction);
    }

    private static Instant eqNow(Instant now) {
        return org.mockito.ArgumentMatchers.eq(now);
    }
}
