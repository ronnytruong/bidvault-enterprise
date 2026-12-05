package com.bidvault.auction.service;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.auction.model.dto.BidPlacementResponse;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.auction.model.entity.BidEntity;
import com.bidvault.auction.model.entity.BidStatus;
import com.bidvault.auction.model.entity.OutboxEventEntity;
import com.bidvault.auction.model.entity.ProxyBidEntity;
import com.bidvault.auction.model.entity.ProxyBidId;
import com.bidvault.auction.model.entity.SagaStatus;
import com.bidvault.auction.repository.AuctionRepository;
import com.bidvault.auction.repository.BidRepository;
import com.bidvault.auction.repository.OutboxEventRepository;
import com.bidvault.auction.repository.ProxyBidRepository;
import com.bidvault.auction.repository.SagaTransactionRepository;
import com.bidvault.common.web.exception.BidVaultException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BidCommitTxService {

    public record PreparedBidPlan(
            AuctionEntity auctionSnapshot,
            ProxyBiddingCalculator.Outcome outcome
    ) {
    }

    public record CommitResult(
            AuctionEntity updatedAuction,
            BidPlacementResponse response
    ) {
    }

    private final AuctionRepository auctionRepository;
    private final ProxyBidRepository proxyBidRepository;
    private final BidRepository bidRepository;
    private final SagaTransactionRepository sagaRepository;
    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;
    private final AuctionProperties properties;

    @Transactional(readOnly = true)
    public PreparedBidPlan loadAndCalculate(
            UUID auctionId,
            UUID bidderId,
            BigDecimal maxAmount,
            Instant now
    ) {
        AuctionEntity auction = loadActiveAuction(auctionId, now);
        BigDecimal currentLeaderMax = null;
        if (auction.getWinnerId() != null) {
            currentLeaderMax = proxyBidRepository.findById(new ProxyBidId(auctionId, auction.getWinnerId()))
                    .map(ProxyBidEntity::getMaxAmount)
                    .orElse(auction.getCurrentPrice());
        }
        ProxyBiddingCalculator.Outcome outcome =
                ProxyBiddingCalculator.calculate(auction, bidderId, maxAmount, currentLeaderMax);
        return new PreparedBidPlan(auction, outcome);
    }

    @Transactional
    public CommitResult commitAcceptedBid(
            UUID auctionId,
            UUID bidderId,
            BigDecimal incomingMaxAmount,
            ProxyBiddingCalculator.Outcome outcome,
            UUID sagaId,
            String idempotencyKey,
            String ipAddress,
            String deviceFingerprint,
            Instant now
    ) {
        AuctionEntity auction = loadActiveAuction(auctionId, now);

        BigDecimal incomingBidAmount = switch (outcome.financialBranch()) {
            case HOLD_INCOMING -> outcome.newCurrentPrice();
            case HOLD_SELF_RAISE, VERIFY_LOSING_INCOMING -> incomingMaxAmount;
        };

        saveBidRecord(auctionId, bidderId, incomingBidAmount, false, BidStatus.ACCEPTED,
                idempotencyKey, ipAddress, deviceFingerprint);

        if (outcome.writeCounterAutoBid()) {
            saveBidRecord(auctionId, outcome.newWinnerId(), outcome.counterAutoBidAmount(),
                    true, BidStatus.ACCEPTED, idempotencyKey + ":auto", null, null);
        }

        upsertProxyBid(auctionId, outcome.newWinnerId(), outcome.newLeaderMaxAmount());

        auction.setCurrentPrice(outcome.newCurrentPrice());
        auction.setWinnerId(outcome.newWinnerId());

        boolean antiSniped = applyAntiSniping(auction, now);
        AuctionEntity savedAuction = auctionRepository.save(auction);

        Map<String, Object> bidEvent = new LinkedHashMap<>();
        bidEvent.put("auctionId", savedAuction.getId());
        bidEvent.put("sellerId", savedAuction.getSellerId());
        bidEvent.put("bidderId", bidderId);
        bidEvent.put("amount", savedAuction.getCurrentPrice());
        bidEvent.put("winnerId", savedAuction.getWinnerId());
        bidEvent.put("endTime", savedAuction.getEndTime().toString());
        bidEvent.put("antiSniped", antiSniped);
        bidEvent.put("antiSnipeCount", savedAuction.getAntiSnipeCount());
        bidEvent.put("ipAddress", ipAddress);
        bidEvent.put("deviceFingerprint", deviceFingerprint);
        bidEvent.put("timestamp", now.toString());
        emitOutbox("auction.events", savedAuction.getId().toString(), "AUCTION_BID_ACCEPTED", bidEvent);

        if (outcome.previousLeaderToRelease() != null) {
            Map<String, Object> releaseCmd = new LinkedHashMap<>();
            releaseCmd.put("auctionId", savedAuction.getId());
            releaseCmd.put("userId", outcome.previousLeaderToRelease());
            releaseCmd.put("amount", outcome.previousLeaderHeldAmount());
            releaseCmd.put("idempotencyKey", idempotencyKey + ":release");
            emitOutbox("wallet.commands", outcome.previousLeaderToRelease().toString(),
                    "WALLET_RELEASE_PREVIOUS", releaseCmd);
        }

        if (sagaId != null) {
            sagaRepository.findById(sagaId).ifPresent(saga -> {
                saga.setStatus(SagaStatus.COMPLETED);
                sagaRepository.save(saga);
            });
        }

        BidPlacementResponse response = new BidPlacementResponse(
                savedAuction.getId(),
                bidderId,
                BidStatus.ACCEPTED.name(),
                incomingBidAmount,
                savedAuction.getCurrentPrice(),
                savedAuction.getWinnerId(),
                savedAuction.getEndTime(),
                antiSniped,
                savedAuction.getAntiSnipeCount(),
                idempotencyKey
        );
        return new CommitResult(savedAuction, response);
    }

    @Transactional
    public void recordRejectedBid(
            UUID auctionId,
            UUID bidderId,
            BigDecimal attemptedAmount,
            String idempotencyKey,
            String ipAddress,
            String deviceFingerprint
    ) {
        if (bidRepository.findByIdempotencyKey(idempotencyKey).isEmpty()) {
            saveBidRecord(auctionId, bidderId, attemptedAmount, false, BidStatus.REJECTED,
                    idempotencyKey, ipAddress, deviceFingerprint);
        }
    }

    private AuctionEntity loadActiveAuction(UUID auctionId, Instant now) {
        AuctionEntity auction = auctionRepository.findById(auctionId)
                .orElseThrow(() -> new BidVaultException(AuctionErrorCode.AUCTION_NOT_FOUND));
        if (auction.getStatus() != AuctionStatus.ACTIVE) {
            throw new BidVaultException(AuctionErrorCode.INVALID_AUCTION_STATE);
        }
        if (now.isAfter(auction.getEndTime())) {
            throw new BidVaultException(AuctionErrorCode.AUCTION_EXPIRED);
        }
        return auction;
    }

    private boolean applyAntiSniping(AuctionEntity auction, Instant now) {
        Duration remaining = Duration.between(now, auction.getEndTime());
        Duration threshold = Duration.ofSeconds(properties.getAntiSnipeThresholdSeconds());
        if (remaining.compareTo(threshold) < 0 && auction.getAntiSnipeCount() < auction.getMaxAntiSnipeCount()) {
            auction.setEndTime(auction.getEndTime().plusSeconds(properties.getAntiSnipeExtendSeconds()));
            auction.setAntiSnipeCount(auction.getAntiSnipeCount() + 1);
            return true;
        }
        return false;
    }

    private void upsertProxyBid(UUID auctionId, UUID winnerId, BigDecimal maxAmount) {
        ProxyBidId id = new ProxyBidId(auctionId, winnerId);
        ProxyBidEntity entity = proxyBidRepository.findById(id).orElseGet(() -> {
            ProxyBidEntity created = new ProxyBidEntity();
            created.setId(id);
            return created;
        });
        entity.setMaxAmount(maxAmount);
        proxyBidRepository.save(entity);
    }

    private void saveBidRecord(
            UUID auctionId,
            UUID bidderId,
            BigDecimal amount,
            boolean autoBid,
            BidStatus status,
            String idempotencyKey,
            String ipAddress,
            String deviceFingerprint
    ) {
        BidEntity bid = new BidEntity();
        bid.setAuctionId(auctionId);
        bid.setBidderId(bidderId);
        bid.setAmount(amount);
        bid.setAutoBid(autoBid);
        bid.setStatus(status);
        bid.setIpAddress(ipAddress);
        bid.setDeviceFingerprint(deviceFingerprint);
        bid.setIdempotencyKey(idempotencyKey);
        bidRepository.save(bid);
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
