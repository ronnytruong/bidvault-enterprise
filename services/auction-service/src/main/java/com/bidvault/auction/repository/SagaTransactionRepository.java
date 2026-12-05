package com.bidvault.auction.repository;

import com.bidvault.auction.model.entity.SagaTransactionEntity;
import com.bidvault.auction.model.entity.SagaType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface SagaTransactionRepository extends JpaRepository<SagaTransactionEntity, UUID> {

    Optional<SagaTransactionEntity> findTopByAggregateIdAndTypeOrderByCreatedAtDesc(UUID aggregateId, SagaType type);
}
