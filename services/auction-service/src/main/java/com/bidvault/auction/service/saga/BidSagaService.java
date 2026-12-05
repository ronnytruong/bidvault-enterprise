package com.bidvault.auction.service.saga;

import com.bidvault.auction.model.entity.SagaStatus;
import com.bidvault.auction.model.entity.SagaTransactionEntity;
import com.bidvault.auction.model.entity.SagaType;
import com.bidvault.auction.repository.SagaTransactionRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BidSagaService {

    private final SagaTransactionRepository sagaRepository;
    private final SagaCompensationDispatcher compensationDispatcher;
    private final ObjectMapper objectMapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public SagaTransactionEntity startPlaceBidSaga(
            UUID auctionId,
            UUID bidderId,
            BigDecimal targetMaxAmount,
            String idempotencyKey
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("auctionId", auctionId);
        payload.put("bidderId", bidderId);
        payload.put("targetMaxAmount", targetMaxAmount);
        payload.put("idempotencyKey", idempotencyKey);

        SagaTransactionEntity saga = new SagaTransactionEntity();
        saga.setType(SagaType.PLACE_BID_SAGA);
        saga.setAggregateId(auctionId);
        saga.setStatus(SagaStatus.STARTED);
        try {
            saga.setPayload(objectMapper.writeValueAsString(payload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize saga payload", e);
        }
        return sagaRepository.save(saga);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void compensateHold(UUID sagaId, String reason) {
        if (sagaId == null) {
            return;
        }
        sagaRepository.findById(sagaId).ifPresent(saga -> compensationDispatcher.compensate(saga, reason));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markFailed(UUID sagaId, String reason) {
        if (sagaId == null) {
            return;
        }
        sagaRepository.findById(sagaId).ifPresent(saga -> {
            saga.setStatus(SagaStatus.FAILED);
            saga.setErrorReason(reason);
            sagaRepository.save(saga);
        });
    }

    @Transactional
    public void handleWalletHoldCompensatedEvent(UUID auctionId) {
        sagaRepository.findTopByAggregateIdAndTypeOrderByCreatedAtDesc(auctionId, SagaType.PLACE_BID_SAGA)
                .ifPresent(compensationDispatcher::markCompensated);
    }
}
