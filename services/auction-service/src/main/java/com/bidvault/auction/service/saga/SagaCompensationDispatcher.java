package com.bidvault.auction.service.saga;

import com.bidvault.auction.model.entity.SagaTransactionEntity;
import com.bidvault.auction.model.entity.SagaType;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Component
public class SagaCompensationDispatcher {

    private final Map<SagaType, SagaCompensationStrategy> strategies = new EnumMap<>(SagaType.class);

    public SagaCompensationDispatcher(List<SagaCompensationStrategy> strategyList) {
        for (SagaCompensationStrategy strategy : strategyList) {
            strategies.put(strategy.supportedType(), strategy);
        }
    }

    public void compensate(SagaTransactionEntity saga, String reason) {
        SagaCompensationStrategy strategy = strategies.get(saga.getType());
        if (strategy == null) {
            throw new IllegalStateException("No SagaCompensationStrategy registered for type " + saga.getType());
        }
        strategy.compensate(saga, reason);
    }

    public void markCompensated(SagaTransactionEntity saga) {
        SagaCompensationStrategy strategy = strategies.get(saga.getType());
        if (strategy == null) {
            throw new IllegalStateException("No SagaCompensationStrategy registered for type " + saga.getType());
        }
        strategy.markCompensated(saga);
    }
}
