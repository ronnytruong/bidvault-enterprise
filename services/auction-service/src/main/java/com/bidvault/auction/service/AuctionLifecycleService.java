package com.bidvault.auction.service;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.auction.mapper.AuctionMapper;
import com.bidvault.auction.model.dto.AuctionDetailResponse;
import com.bidvault.auction.model.dto.BidHistoryItemResponse;
import com.bidvault.auction.model.dto.CreateAuctionRequest;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.auction.model.entity.OutboxEventEntity;
import com.bidvault.auction.repository.AuctionRepository;
import com.bidvault.auction.repository.BidRepository;
import com.bidvault.auction.repository.OutboxEventRepository;
import com.bidvault.common.web.exception.BidVaultException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuctionLifecycleService {

    private static final List<AuctionStatus> PUBLIC_STATUSES = List.of(
            AuctionStatus.SCHEDULED, AuctionStatus.ACTIVE, AuctionStatus.FROZEN,
            AuctionStatus.ENDED, AuctionStatus.SETTLED
    );

    private static final Map<AuctionStatus, Set<AuctionStatus>> ALLOWED_TRANSITIONS = createTransitionGraph();

    private final AuctionRepository auctionRepository;
    private final BidRepository bidRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final RedisAuctionCacheService redisCacheService;
    private final AuctionLockSupport lockSupport;
    private final AuctionMapper auctionMapper;
    private final ObjectMapper objectMapper;
    private final AuctionProperties properties;
    private final TransactionOperations transactionOperations;

    private static Map<AuctionStatus, Set<AuctionStatus>> createTransitionGraph() {
        Map<AuctionStatus, Set<AuctionStatus>> graph = new EnumMap<>(AuctionStatus.class);
        graph.put(AuctionStatus.DRAFT, EnumSet.of(AuctionStatus.PENDING_REVIEW));
        graph.put(AuctionStatus.PENDING_REVIEW, EnumSet.of(AuctionStatus.SCHEDULED, AuctionStatus.ACTIVE));
        graph.put(AuctionStatus.SCHEDULED, EnumSet.of(AuctionStatus.ACTIVE, AuctionStatus.FROZEN));
        graph.put(AuctionStatus.ACTIVE, EnumSet.of(AuctionStatus.FROZEN, AuctionStatus.ENDED));
        graph.put(AuctionStatus.FROZEN, EnumSet.of(AuctionStatus.ACTIVE, AuctionStatus.ENDED));
        graph.put(AuctionStatus.ENDED, EnumSet.of(AuctionStatus.SETTLED));
        graph.put(AuctionStatus.SETTLED, EnumSet.noneOf(AuctionStatus.class));
        return graph;
    }

    @Transactional
    public AuctionDetailResponse createDraft(UUID sellerId, CreateAuctionRequest request) {
        BigDecimal startPrice = ProxyBiddingCalculator.normalizePositiveAmount(request.startPrice());
        BigDecimal stepPrice = ProxyBiddingCalculator.normalizePositiveAmount(request.stepPrice());
        if (!request.endTime().isAfter(request.startTime())) {
            throw new BidVaultException(AuctionErrorCode.INVALID_SCHEDULE);
        }

        AuctionEntity entity = new AuctionEntity();
        entity.setSellerId(sellerId);
        entity.setTitle(request.title().trim());
        entity.setDescription(request.description().trim());
        entity.setCategory(request.category().trim());
        entity.setImageUrls(List.copyOf(request.imageUrls()));
        entity.setStartPrice(startPrice);
        entity.setCurrentPrice(startPrice);
        entity.setStepPrice(stepPrice);
        entity.setStatus(AuctionStatus.DRAFT);
        entity.setStartTime(request.startTime());
        entity.setEndTime(request.endTime());
        entity.setMaxAntiSnipeCount(
                request.maxAntiSnipeCount() != null ? request.maxAntiSnipeCount() : properties.getDefaultMaxAntiSnipeCount()
        );
        return auctionMapper.toDetailResponse(auctionRepository.save(entity));
    }

    @Transactional
    public AuctionDetailResponse submitForReview(UUID auctionId, UUID actorId) {
        AuctionEntity auction = requireAuction(auctionId);
        if (!auction.getSellerId().equals(actorId)) {
            throw new BidVaultException(AuctionErrorCode.NOT_AUCTION_SELLER);
        }
        transition(auction, AuctionStatus.PENDING_REVIEW);
        return auctionMapper.toDetailResponse(auctionRepository.save(auction));
    }

    public AuctionDetailResponse approveAuction(UUID auctionId, Instant now) {
        AuctionEntity saved = transactionOperations.execute(status -> {
            AuctionEntity auction = requireAuction(auctionId);
            if (!auction.getEndTime().isAfter(now)) {
                throw new BidVaultException(AuctionErrorCode.INVALID_SCHEDULE);
            }
            AuctionStatus nextStatus = !auction.getStartTime().isAfter(now)
                    ? AuctionStatus.ACTIVE
                    : AuctionStatus.SCHEDULED;
            transition(auction, nextStatus);
            AuctionEntity persisted = auctionRepository.save(auction);
            emitOutbox("auction.events", persisted.getId().toString(), "AUCTION_APPROVED", Map.of(
                    "auctionId", persisted.getId(),
                    "status", persisted.getStatus().name()
            ));
            return persisted;
        });
        redisCacheService.syncAuctionState(saved);
        return auctionMapper.toDetailResponse(saved);
    }

    public AuctionDetailResponse freezeAuction(UUID auctionId, String reason, Instant now) {
        return freezeInternal(auctionId, reason, now, false);
    }

    public AuctionDetailResponse freezeIfActive(UUID auctionId, String reason, Instant now) {
        return freezeInternal(auctionId, reason, now, true);
    }

    private AuctionDetailResponse freezeInternal(UUID auctionId, String reason, Instant now, boolean ignoreIfNotActive) {
        return lockSupport.withAuctionLock(auctionId, () -> {
            AuctionEntity saved = transactionOperations.execute(status -> {
                AuctionEntity auction = requireAuction(auctionId);
                if (ignoreIfNotActive && auction.getStatus() != AuctionStatus.ACTIVE) {
                    return null;
                }
                transition(auction, AuctionStatus.FROZEN);
                long remainingMs = Math.max(0L, Duration.between(now, auction.getEndTime()).toMillis());
                auction.setRemainingDurationMs(remainingMs);
                AuctionEntity persisted = auctionRepository.save(auction);

                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("auctionId", persisted.getId());
                payload.put("remainingDurationMs", remainingMs);
                if (reason != null && !reason.isBlank()) {
                    payload.put("reason", reason);
                }
                emitOutbox("auction.events", persisted.getId().toString(), "AUCTION_FROZEN", payload);
                return persisted;
            });
            if (saved == null) {
                return null;
            }
            redisCacheService.syncAuctionState(saved);
            return auctionMapper.toDetailResponse(saved);
        });
    }

    public AuctionDetailResponse unfreezeAuction(UUID auctionId, Instant now) {
        return lockSupport.withAuctionLock(auctionId, () -> {
            AuctionEntity saved = transactionOperations.execute(status -> {
                AuctionEntity auction = requireAuction(auctionId);
                transition(auction, AuctionStatus.ACTIVE);
                long remainingMs = auction.getRemainingDurationMs() != null ? auction.getRemainingDurationMs() : 0L;
                auction.setEndTime(now.plusMillis(remainingMs));
                auction.setRemainingDurationMs(null);
                AuctionEntity persisted = auctionRepository.save(auction);

                emitOutbox("auction.events", persisted.getId().toString(), "AUCTION_UNFROZEN", Map.of(
                        "auctionId", persisted.getId(),
                        "endTime", persisted.getEndTime().toString()
                ));
                return persisted;
            });
            redisCacheService.syncAuctionState(saved);
            return auctionMapper.toDetailResponse(saved);
        });
    }

    public void activateDueScheduledAuctions(Instant now) {
        List<AuctionEntity> due = auctionRepository.findByStatusAndStartTimeLessThanEqual(AuctionStatus.SCHEDULED, now);
        for (AuctionEntity candidate : due) {
            AuctionEntity saved = lockSupport.withAuctionLock(candidate.getId(), () ->
                    transactionOperations.execute(status -> {
                        AuctionEntity auction = auctionRepository.findById(candidate.getId()).orElse(null);
                        if (auction == null || auction.getStatus() != AuctionStatus.SCHEDULED) {
                            return null;
                        }
                        if (!auction.getEndTime().isAfter(now)) {
                            auction.setStatus(AuctionStatus.ENDED);
                        } else {
                            transition(auction, AuctionStatus.ACTIVE);
                        }
                        return auctionRepository.save(auction);
                    }));
            if (saved != null) {
                redisCacheService.syncAuctionState(saved);
            }
        }
    }

    public void markSettled(UUID auctionId) {
        lockSupport.withAuctionLock(auctionId, () ->
                transactionOperations.execute(status -> {
                    AuctionEntity auction = requireAuction(auctionId);
                    if (auction.getStatus() == AuctionStatus.SETTLED) {
                        return null;
                    }
                    transition(auction, AuctionStatus.SETTLED);
                    AuctionEntity persisted = auctionRepository.save(auction);
                    redisCacheService.syncAuctionState(persisted);
                    return null;
                }));
    }

    @Transactional(readOnly = true)
    public AuctionDetailResponse getAuction(UUID auctionId) {
        return auctionMapper.toDetailResponse(requireAuction(auctionId));
    }

    @Transactional(readOnly = true)
    public Page<AuctionDetailResponse> listPublicAuctions(Pageable pageable) {
        return auctionRepository.findByStatusIn(PUBLIC_STATUSES, pageable)
                .map(auctionMapper::toDetailResponse);
    }

    @Transactional(readOnly = true)
    public Page<BidHistoryItemResponse> listBids(UUID auctionId, Pageable pageable) {
        if (!auctionRepository.existsById(auctionId)) {
            throw new BidVaultException(AuctionErrorCode.AUCTION_NOT_FOUND);
        }
        return bidRepository.findByAuctionIdOrderByCreatedAtDesc(auctionId, pageable)
                .map(auctionMapper::toBidHistoryItem);
    }

    public static void transition(AuctionEntity auction, AuctionStatus target) {
        Set<AuctionStatus> allowed = ALLOWED_TRANSITIONS.getOrDefault(auction.getStatus(), Set.of());
        if (!allowed.contains(target)) {
            throw new BidVaultException(AuctionErrorCode.INVALID_AUCTION_STATE);
        }
        auction.setStatus(target);
    }

    private AuctionEntity requireAuction(UUID auctionId) {
        return auctionRepository.findById(auctionId)
                .orElseThrow(() -> new BidVaultException(AuctionErrorCode.AUCTION_NOT_FOUND));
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
}
