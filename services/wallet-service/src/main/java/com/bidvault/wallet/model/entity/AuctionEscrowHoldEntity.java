package com.bidvault.wallet.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "auction_escrow_holds")
@Getter
@Setter
@NoArgsConstructor
public class AuctionEscrowHoldEntity {

    @EmbeddedId
    private AuctionEscrowHoldId id;

    @Column(name = "held_amount", nullable = false, precision = 19, scale = 4)
    private BigDecimal heldAmount = BigDecimal.ZERO.setScale(4);

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private EscrowHoldStatus status = EscrowHoldStatus.ACTIVE;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }
}
