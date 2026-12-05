package com.bidvault.auction.service;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.auction.model.entity.OutboxEventEntity;
import com.bidvault.auction.repository.AuctionRepository;
import com.bidvault.auction.repository.OutboxEventRepository;
import com.bidvault.common.web.exception.BidVaultException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class AuctionCloseScheduler {

    private final AuctionLifecycleService lifecycleService;
    private final RedisAuctionCacheService redisCacheService;
    private final AuctionLockSupport lockSupport;
    private final AuctionRepository auctionRepository;
    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final TransactionOperations transactionOperations;
    private final AuctionProperties properties;

    @Scheduled(fixedDelay = 500)
    public void pollAndCloseDueAuctions() {
        if (!properties.isCloseSchedulerEnabled()) {
            return;
        }
        processDueAuctions(Instant.now());
    }

    public void processDueAuctions(Instant now) {
        lifecycleService.activateDueScheduledAuctions(now);

        List<UUID> dueIds = redisCacheService.pollDueAuctionIds(now, properties.getCloseBatchSize());
        for (UUID auctionId : dueIds) {
            try {
                closeAuctionIfDue(auctionId, now);
            } catch (BidVaultException ex) {
                log.debug("Skipped due auction {} close cycle: {}", auctionId, ex.getErrorDescriptor().code());
            } catch (Exception ex) {
                log.warn("Failed closing due auction {}", auctionId, ex);
            }
        }
    }

    public void closeAuctionIfDue(UUID auctionId, Instant now) {
        AuctionEntity synced = lockSupport.withAuctionLock(auctionId, () ->
                transactionOperations.execute(status -> {
                    AuctionEntity auction = auctionRepository.findById(auctionId).orElse(null);
                    if (auction == null) {
                        return null;
                    }
                    if (auction.getStatus() != AuctionStatus.ACTIVE || auction.getEndTime().isAfter(now)) {
                        return auction;
                    }

                    AuctionLifecycleService.transition(auction, AuctionStatus.ENDED);
                    AuctionEntity saved = auctionRepository.save(auction);

                    if (saved.getWinnerId() != null) {
                        Map<String, Object> settleCmd = new LinkedHashMap<>();
                        settleCmd.put("auctionId", saved.getId());
                        settleCmd.put("winnerId", saved.getWinnerId());
                        settleCmd.put("finalPrice", saved.getCurrentPrice());
                        emitOutbox("wallet.commands", saved.getId().toString(), "AUCTION_SETTLE_INITIATED", settleCmd);
                    }

                    Map<String, Object> endedEvent = new LinkedHashMap<>();
                    endedEvent.put("auctionId", saved.getId());
                    endedEvent.put("winnerId", saved.getWinnerId());
                    endedEvent.put("finalPrice", saved.getCurrentPrice());
                    endedEvent.put("status", saved.getStatus().name());
                    emitOutbox("auction.events", saved.getId().toString(), "AUCTION_ENDED", endedEvent);
                    return saved;
                }));
        if (synced != null) {
            redisCacheService.syncAuctionState(synced);
        }
    }

    private void emitOutbox(String aggregateType, String aggregateId, String eventType, Map<String, Object> payload) {
        OutboxEventEntity outbox = new OutboxEventEntity();
        outbox.setAggregateType(aggregateType);
        outbox.setAggregateId(aggregateId);
        outbox.setEventType(eventType);
        try {
            outbox.setPayload(objectMapper.writeValueAsString(payload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize outbox payload", e);
        }
        outboxRepository.save(outbox);
    }
}
