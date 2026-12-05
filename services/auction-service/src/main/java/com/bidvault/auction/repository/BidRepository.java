package com.bidvault.auction.repository;

import com.bidvault.auction.model.entity.BidEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface BidRepository extends JpaRepository<BidEntity, UUID> {

    Page<BidEntity> findByAuctionIdOrderByCreatedAtDesc(UUID auctionId, Pageable pageable);

    Optional<BidEntity> findByIdempotencyKey(String idempotencyKey);
}
