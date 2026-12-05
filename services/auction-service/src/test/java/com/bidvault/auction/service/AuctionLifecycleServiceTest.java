package com.bidvault.auction.service;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.auction.mapper.AuctionMapper;
import com.bidvault.auction.model.dto.CreateAuctionRequest;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.auction.model.entity.OutboxEventEntity;
import com.bidvault.auction.repository.AuctionRepository;
import com.bidvault.auction.repository.BidRepository;
import com.bidvault.auction.repository.OutboxEventRepository;
import com.bidvault.common.web.exception.BidVaultException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.transaction.support.TransactionOperations;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuctionLifecycleServiceTest {

    @Mock
    private AuctionRepository auctionRepository;
    @Mock
    private BidRepository bidRepository;
    @Mock
    private OutboxEventRepository outboxEventRepository;
    @Mock
    private RedisAuctionCacheService redisCacheService;
    @Mock
    private AuctionLockSupport lockSupport;

    private AuctionLifecycleService lifecycleService;

    @BeforeEach
    void setUp() {
        AuctionMapper mapper = Mappers.getMapper(AuctionMapper.class);
        AuctionProperties properties = new AuctionProperties();
        lenient().when(auctionRepository.save(any(AuctionEntity.class))).thenAnswer(inv -> {
            AuctionEntity a = inv.getArgument(0);
            if (a.getId() == null) {
                a.setId(UUID.randomUUID());
            }
            if (a.getCreatedAt() == null) {
                a.setCreatedAt(Instant.now());
            }
            return a;
        });
        lenient().when(lockSupport.withAuctionLock(any(), any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            var supplier = (java.util.function.Supplier<?>) inv.getArgument(1);
            return supplier.get();
        });
        lifecycleService = new AuctionLifecycleService(
                auctionRepository, bidRepository, outboxEventRepository,
                redisCacheService, lockSupport, mapper, new ObjectMapper(), properties,
                TransactionOperations.withoutTransaction()
        );
    }

    @Test
    void createDraftAndSubmitTransitionsToPendingReview() {
        UUID sellerId = UUID.randomUUID();
        Instant start = Instant.now().plusSeconds(60);
        Instant end = start.plusSeconds(3600);
        var req = new CreateAuctionRequest(
                "Rolex Submariner", "Mint", "WATCHES", List.of("img1"),
                new BigDecimal("1000000"), new BigDecimal("50000"), start, end, null
        );

        var draft = lifecycleService.createDraft(sellerId, req);
        assertThat(draft.status()).isEqualTo(AuctionStatus.DRAFT);
        assertThat(draft.maxAntiSnipeCount()).isEqualTo(10);

        AuctionEntity entity = new AuctionEntity();
        entity.setId(draft.id());
        entity.setSellerId(sellerId);
        entity.setStatus(AuctionStatus.DRAFT);
        entity.setStartPrice(new BigDecimal("1000000.0000"));
        entity.setCurrentPrice(new BigDecimal("1000000.0000"));
        entity.setStepPrice(new BigDecimal("50000.0000"));
        entity.setStartTime(start);
        entity.setEndTime(end);
        when(auctionRepository.findById(draft.id())).thenReturn(Optional.of(entity));

        assertThatThrownBy(() -> lifecycleService.submitForReview(draft.id(), UUID.randomUUID()))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.NOT_AUCTION_SELLER);

        var pending = lifecycleService.submitForReview(draft.id(), sellerId);
        assertThat(pending.status()).isEqualTo(AuctionStatus.PENDING_REVIEW);
    }

    @Test
    void approveTransitionsDirectlyToActiveWhenStartTimeReached() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-05T10:00:00Z");
        AuctionEntity entity = new AuctionEntity();
        entity.setId(id);
        entity.setSellerId(UUID.randomUUID());
        entity.setStatus(AuctionStatus.PENDING_REVIEW);
        entity.setStartTime(now.minusSeconds(10));
        entity.setEndTime(now.plusSeconds(600));
        when(auctionRepository.findById(id)).thenReturn(Optional.of(entity));

        var res = lifecycleService.approveAuction(id, now);
        assertThat(res.status()).isEqualTo(AuctionStatus.ACTIVE);
        verify(redisCacheService).syncAuctionState(entity);
    }

    @Test
    void approveSchedulesFutureAuctionAndRejectsInvalidStateTransition() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-05T10:00:00Z");
        AuctionEntity entity = new AuctionEntity();
        entity.setId(id);
        entity.setStatus(AuctionStatus.PENDING_REVIEW);
        entity.setStartTime(now.plusSeconds(300));
        entity.setEndTime(now.plusSeconds(900));
        when(auctionRepository.findById(id)).thenReturn(Optional.of(entity));

        var scheduled = lifecycleService.approveAuction(id, now);
        assertThat(scheduled.status()).isEqualTo(AuctionStatus.SCHEDULED);
        verify(redisCacheService).syncAuctionState(entity);

        assertThatThrownBy(() -> lifecycleService.approveAuction(id, now))
                .isInstanceOf(BidVaultException.class)
                .extracting(ex -> ((BidVaultException) ex).getErrorDescriptor())
                .isEqualTo(AuctionErrorCode.INVALID_AUCTION_STATE);
    }

    @Test
    void freezeSavesRemainingDurationAndUnfreezeRestoresEndTime() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-05T10:00:00Z");
        AuctionEntity entity = new AuctionEntity();
        entity.setId(id);
        entity.setStatus(AuctionStatus.ACTIVE);
        entity.setStartTime(now.minusSeconds(100));
        entity.setEndTime(now.plusSeconds(45));
        when(auctionRepository.findById(id)).thenReturn(Optional.of(entity));

        var frozen = lifecycleService.freezeAuction(id, "Shill suspected", now);
        assertThat(frozen.status()).isEqualTo(AuctionStatus.FROZEN);
        assertThat(frozen.remainingDurationMs()).isEqualTo(45_000L);

        Instant later = now.plusSeconds(120);
        var unfrozen = lifecycleService.unfreezeAuction(id, later);
        assertThat(unfrozen.status()).isEqualTo(AuctionStatus.ACTIVE);
        assertThat(unfrozen.remainingDurationMs()).isNull();
        assertThat(unfrozen.endTime()).isEqualTo(later.plusMillis(45_000L));

        ArgumentCaptor<OutboxEventEntity> outboxCaptor = ArgumentCaptor.forClass(OutboxEventEntity.class);
        verify(outboxEventRepository, org.mockito.Mockito.times(2)).save(outboxCaptor.capture());
        assertThat(outboxCaptor.getAllValues())
                .extracting(OutboxEventEntity::getEventType)
                .containsExactly("AUCTION_FROZEN", "AUCTION_UNFROZEN");
    }
}
