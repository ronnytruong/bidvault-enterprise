package com.bidvault.auction.service;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.common.web.exception.BidVaultException;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Shared Redisson per-auction fail-fast lock helper enforcing waitTime=400ms and leaseTime=5s.
 */
@Component
@RequiredArgsConstructor
public class AuctionLockSupport {

    private final RedissonClient redissonClient;
    private final AuctionProperties properties;

    public <T> T withAuctionLock(UUID auctionId, Supplier<T> action) {
        RLock lock = redissonClient.getLock("lock:auction:" + auctionId);
        boolean acquired;
        try {
            acquired = lock.tryLock(properties.getLockWaitMs(), properties.getLockLeaseMs(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BidVaultException(AuctionErrorCode.AUCTION_LOCK_CONTENTION);
        }
        if (!acquired) {
            throw new BidVaultException(AuctionErrorCode.AUCTION_LOCK_CONTENTION);
        }
        try {
            return action.get();
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }
}
