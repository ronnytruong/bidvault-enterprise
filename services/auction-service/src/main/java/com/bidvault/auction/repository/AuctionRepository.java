package com.bidvault.auction.repository;

import com.bidvault.auction.model.entity.AuctionEntity;
import com.bidvault.auction.model.entity.AuctionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AuctionRepository extends JpaRepository<AuctionEntity, UUID> {

    Page<AuctionEntity> findByStatusIn(Collection<AuctionStatus> statuses, Pageable pageable);

    Page<AuctionEntity> findByStatus(AuctionStatus status, Pageable pageable);

    List<AuctionEntity> findByStatusAndStartTimeLessThanEqual(AuctionStatus status, Instant now);
}
