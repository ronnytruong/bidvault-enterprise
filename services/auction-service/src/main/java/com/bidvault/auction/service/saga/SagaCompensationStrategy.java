package com.bidvault.auction.service.saga;

import com.bidvault.auction.model.entity.SagaTransactionEntity;
import com.bidvault.auction.model.entity.SagaType;

/**
 * Strategy interface for Saga compensation handling per SagaType (ARCHITECTURE_STANDARDS.md §5.1).
 */
public interface SagaCompensationStrategy {

    SagaType supportedType();

    void compensate(SagaTransactionEntity saga, String reason);

    void markCompensated(SagaTransactionEntity saga);
}
