package com.bidvault.auction.service.saga;

import com.bidvault.auction.model.entity.SagaStatus;
import com.bidvault.auction.model.entity.SagaTransactionEntity;
import com.bidvault.auction.model.entity.SagaType;
import com.bidvault.auction.repository.SagaTransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SettlementSagaCompensationStrategy implements SagaCompensationStrategy {

    private final SagaTransactionRepository sagaRepository;

    @Override
    public SagaType supportedType() {
        return SagaType.SETTLEMENT_SAGA;
    }

    @Override
    public void compensate(SagaTransactionEntity saga, String reason) {
        saga.setStatus(SagaStatus.FAILED);
        saga.setErrorReason(reason);
        sagaRepository.save(saga);
    }

    @Override
    public void markCompensated(SagaTransactionEntity saga) {
        saga.setStatus(SagaStatus.COMPENSATED);
        sagaRepository.save(saga);
    }
}
