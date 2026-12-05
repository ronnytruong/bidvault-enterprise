package com.bidvault.wallet.repository;

import com.bidvault.wallet.model.entity.AuctionEscrowHoldEntity;
import com.bidvault.wallet.model.entity.AuctionEscrowHoldId;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Optional;

public interface AuctionEscrowHoldRepository extends JpaRepository<AuctionEscrowHoldEntity, AuctionEscrowHoldId> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM AuctionEscrowHoldEntity h WHERE h.id = :id")
    Optional<AuctionEscrowHoldEntity> findByIdForUpdate(@Param("id") AuctionEscrowHoldId id);

    @Query("""
            SELECT COALESCE(SUM(h.heldAmount), 0) FROM AuctionEscrowHoldEntity h
            WHERE h.status = com.bidvault.wallet.model.entity.EscrowHoldStatus.ACTIVE
            """)
    BigDecimal sumActiveHeldAmount();
}
