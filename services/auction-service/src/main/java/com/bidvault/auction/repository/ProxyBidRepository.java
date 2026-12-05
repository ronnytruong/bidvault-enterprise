package com.bidvault.auction.repository;

import com.bidvault.auction.model.entity.ProxyBidEntity;
import com.bidvault.auction.model.entity.ProxyBidId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProxyBidRepository extends JpaRepository<ProxyBidEntity, ProxyBidId> {
}
