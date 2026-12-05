package com.bidvault.auction.service.saga;

import com.bidvault.auction.model.entity.OutboxEventEntity;
import com.bidvault.auction.model.entity.SagaStatus;
import com.bidvault.auction.model.entity.SagaTransactionEntity;
import com.bidvault.auction.model.entity.SagaType;
import com.bidvault.auction.repository.OutboxEventRepository;
import com.bidvault.auction.repository.SagaTransactionRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PlaceBidSagaCompensationStrategy implements SagaCompensationStrategy {

    private final SagaTransactionRepository sagaRepository;
    private final OutboxEventRepository outboxRepository;
    private final ObjectMapper objectMapper;

    @Override
    public SagaType supportedType() {
        return SagaType.PLACE_BID_SAGA;
    }

    @Override
    public void compensate(SagaTransactionEntity saga, String reason) {
        saga.setStatus(SagaStatus.COMPENSATING);
        saga.setErrorReason(reason);
        sagaRepository.save(saga);

        String targetKey = saga.getAggregateId().toString();
        try {
            JsonNode root = objectMapper.readTree(saga.getPayload());
            if (root.hasNonNull("bidderId")) {
                targetKey = root.get("bidderId").asText();
            }
        } catch (Exception ignored) {
            // Fall back to auction aggregateId if payload cannot be parsed
        }

        OutboxEventEntity outbox = new OutboxEventEntity();
        outbox.setAggregateType("wallet.commands");
        outbox.setAggregateId(targetKey);
        outbox.setEventType("WALLET_HOLD_COMPENSATE");
        outbox.setPayload(saga.getPayload());
        outboxRepository.save(outbox);
    }

    @Override
    public void markCompensated(SagaTransactionEntity saga) {
        saga.setStatus(SagaStatus.COMPENSATED);
        sagaRepository.save(saga);
    }
}
