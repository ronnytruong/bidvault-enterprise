package com.bidvault.auction.service;

import com.bidvault.auction.config.AuctionProperties;
import com.bidvault.auction.model.dto.BidPlacementResponse;
import com.bidvault.auction.model.entity.AuctionEntity;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RedisAuctionCacheService {

    public static final String SCHEDULE_END_KEY = "auction:schedule:end";
    private static final long META_TTL_SECONDS = 86_400L;

    public enum FastPathStatus {
        CACHED,
        PASS,
        CACHE_MISS,
        REJECT_NOT_ACTIVE,
        REJECT_EXPIRED,
        REJECT_BID_TOO_LOW
    }

    public record FastPathDecision(FastPathStatus status, String cachedPayload) {
    }

    public record CachedIdempotencyRecord(int httpStatus, String errorCode, BidPlacementResponse response) {
    }

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<List> fastPathBidGuardScript;
    private final DefaultRedisScript<String> syncAuctionMetaScript;
    private final ObjectMapper objectMapper;
    private final AuctionProperties properties;

    public FastPathDecision preValidateAndCheckIdempotency(
            UUID auctionId,
            UUID bidderId,
            BigDecimal maxAmount,
            String idempotencyKey,
            Instant now
    ) {
        List<?> result = redisTemplate.execute(
                fastPathBidGuardScript,
                List.of(idemKey(idempotencyKey), metaKey(auctionId)),
                bidderId.toString(),
                maxAmount.toPlainString(),
                Long.toString(now.toEpochMilli())
        );
        if (result == null || result.isEmpty()) {
            return new FastPathDecision(FastPathStatus.CACHE_MISS, "");
        }
        FastPathStatus status = FastPathStatus.valueOf(String.valueOf(result.getFirst()));
        String payload = result.size() > 1 && result.get(1) != null ? String.valueOf(result.get(1)) : "";
        return new FastPathDecision(status, payload);
    }

    public void syncAuctionState(AuctionEntity auction) {
        redisTemplate.execute(
                syncAuctionMetaScript,
                List.of(metaKey(auction.getId()), SCHEDULE_END_KEY),
                auction.getId().toString(),
                auction.getStatus().name(),
                auction.getCurrentPrice().toPlainString(),
                auction.getStepPrice().toPlainString(),
                auction.getStartPrice().toPlainString(),
                auction.getWinnerId() == null ? "" : auction.getWinnerId().toString(),
                Long.toString(auction.getEndTime().toEpochMilli()),
                Long.toString(META_TTL_SECONDS)
        );
    }

    public CachedIdempotencyRecord parseCachedRecord(String json) {
        try {
            return objectMapper.readValue(json, CachedIdempotencyRecord.class);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    public void cacheSuccessResponse(String idempotencyKey, BidPlacementResponse response) {
        writeIdem(idempotencyKey, new CachedIdempotencyRecord(200, null, response));
    }

    public void cacheErrorResponse(String idempotencyKey, int httpStatus, String errorCode) {
        if (httpStatus == 400 || httpStatus == 403 || httpStatus == 409) {
            writeIdem(idempotencyKey, new CachedIdempotencyRecord(httpStatus, errorCode, null));
        }
    }

    public void deleteIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            redisTemplate.delete(idemKey(idempotencyKey));
        }
    }

    public List<UUID> pollDueAuctionIds(Instant now, int limit) {
        Set<String> raw = redisTemplate.opsForZSet().rangeByScore(
                SCHEDULE_END_KEY, 0.0d, now.toEpochMilli(), 0L, limit);
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return raw.stream().map(UUID::fromString).toList();
    }

    private void writeIdem(String idempotencyKey, CachedIdempotencyRecord record) {
        try {
            String json = objectMapper.writeValueAsString(record);
            redisTemplate.opsForValue().set(
                    idemKey(idempotencyKey),
                    json,
                    Duration.ofHours(properties.getIdempotencyTtlHours())
            );
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize idempotency cache record", e);
        }
    }

    private static String idemKey(String key) {
        return "bid:idem:" + key;
    }

    private static String metaKey(UUID auctionId) {
        return "auction:meta:" + auctionId;
    }
}
