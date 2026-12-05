package com.bidvault.auction;

import com.bidvault.auction.grpc.WalletGrpcClient;
import com.bidvault.auction.model.dto.CreateAuctionRequest;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.auction.model.entity.OutboxEventEntity;
import com.bidvault.auction.repository.BidRepository;
import com.bidvault.auction.repository.OutboxEventRepository;
import com.bidvault.auction.service.AuctionCloseScheduler;
import com.bidvault.auction.service.AuctionLifecycleService;
import com.bidvault.auction.service.BidPlacementService;
import com.bidvault.auction.service.RedisAuctionCacheService;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.proto.wallet.v1.HoldFundsResponse;
import com.bidvault.proto.wallet.v1.HoldStatus;
import com.bidvault.proto.wallet.v1.VerifyAvailableFundsResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"bidvault.auction.close-scheduler-enabled=false"}
)
@Testcontainers(disabledWithoutDocker = true)
class AuctionRedisPostgresIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void configureRedis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @MockitoBean
    private WalletGrpcClient walletGrpcClient;

    @Autowired
    private AuctionLifecycleService lifecycleService;

    @Autowired
    private BidPlacementService bidPlacementService;

    @Autowired
    private AuctionCloseScheduler closeScheduler;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private OutboxEventRepository outboxRepository;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @BeforeEach
    void stubWalletDefaults() {
        when(walletGrpcClient.holdFunds(any(), any(), any(), any(), any()))
                .thenReturn(HoldFundsResponse.newBuilder().setStatus(HoldStatus.HOLD_SUCCESS).build());
        when(walletGrpcClient.verifyAvailableFunds(any(), any(), any()))
                .thenReturn(VerifyAvailableFundsResponse.newBuilder().setSufficient(true).setReason("OK").build());
    }

    @Test
    void fullAuctionLifecycleLuaFastPathAntiSnipingFreezeAndZsetClose() {
        UUID sellerId = UUID.randomUUID();
        UUID bidder1 = UUID.randomUUID();
        UUID bidder2 = UUID.randomUUID();
        UUID bidder3 = UUID.randomUUID();
        Instant base = Instant.now();

        var draft = lifecycleService.createDraft(sellerId, new CreateAuctionRequest(
                "Omega Speedmaster", "Caliber 321", "WATCHES", List.of("https://cdn.example/s.jpg"),
                new BigDecimal("10000000"), new BigDecimal("500000"),
                base.minusSeconds(5), base.plusSeconds(10), 10
        ));
        lifecycleService.submitForReview(draft.id(), sellerId);
        var active = lifecycleService.approveAuction(draft.id(), base);

        assertThat(active.status()).isEqualTo(AuctionStatus.ACTIVE);
        assertThat(redisTemplate.opsForZSet().score(
                RedisAuctionCacheService.SCHEDULE_END_KEY, draft.id().toString())).isNotNull();

        // Fast-path Lua rejects bid < start_price before invoking Wallet gRPC
        assertThatThrownBy(() -> bidPlacementService.placeBid(
                draft.id(), bidder1, new BigDecimal("5000000"), "int-low", "1.1.1.1", "fp", "cid", base))
                .isInstanceOf(BidVaultException.class);
        verifyNoInteractions(walletGrpcClient);

        // First bid locks 15M, price stays at 10M, triggers Anti-Sniping (+30s)
        var b1 = bidPlacementService.placeBid(
                draft.id(), bidder1, new BigDecimal("15000000"), "int-b1", "1.1.1.1", "fp1", "cid", base);
        assertThat(b1.antiSniped()).isTrue();
        assertThat(b1.currentPrice()).isEqualByComparingTo("10000000.0000");

        // Idempotent retry returns identical response from Redis cache
        var b1Retry = bidPlacementService.placeBid(
                draft.id(), bidder1, new BigDecimal("15000000"), "int-b1", "1.1.1.1", "fp1", "cid", base);
        assertThat(b1Retry).isEqualTo(b1);

        // Losing challenger (12M < 15M) triggers counter auto-bid pushing price to 12.5M
        var b2 = bidPlacementService.placeBid(
                draft.id(), bidder2, new BigDecimal("12000000"), "int-b2", "2.2.2.2", "fp2", "cid", base.plusSeconds(1));
        assertThat(b2.winnerId()).isEqualTo(bidder1);
        assertThat(b2.currentPrice()).isEqualByComparingTo("12500000.0000");

        // Higher challenger (18M > 15M) takes lead at 15.5M and emits WALLET_RELEASE_PREVIOUS
        var b3 = bidPlacementService.placeBid(
                draft.id(), bidder3, new BigDecimal("18000000"), "int-b3", "3.3.3.3", "fp3", "cid", base.plusSeconds(2));
        assertThat(b3.winnerId()).isEqualTo(bidder3);
        assertThat(b3.currentPrice()).isEqualByComparingTo("15500000.0000");
        assertThat(bidRepository.findByAuctionIdOrderByCreatedAtDesc(draft.id(), PageRequest.of(0, 20)).getTotalElements())
                .isGreaterThanOrEqualTo(4);

        // Freeze removes from ZSET; Unfreeze restores to ZSET
        var frozen = lifecycleService.freezeAuction(draft.id(), "AI review", base.plusSeconds(3));
        assertThat(frozen.status()).isEqualTo(AuctionStatus.FROZEN);
        assertThat(redisTemplate.opsForZSet().score(
                RedisAuctionCacheService.SCHEDULE_END_KEY, draft.id().toString())).isNull();

        var unfrozen = lifecycleService.unfreezeAuction(draft.id(), base.plusSeconds(20));
        assertThat(unfrozen.status()).isEqualTo(AuctionStatus.ACTIVE);
        assertThat(redisTemplate.opsForZSet().score(
                RedisAuctionCacheService.SCHEDULE_END_KEY, draft.id().toString())).isNotNull();

        // Scheduler closes expired auction and emits AUCTION_SETTLE_INITIATED
        closeScheduler.processDueAuctions(unfrozen.endTime().plusSeconds(1));
        var ended = lifecycleService.getAuction(draft.id());
        assertThat(ended.status()).isEqualTo(AuctionStatus.ENDED);
        assertThat(outboxRepository.findAll())
                .extracting(OutboxEventEntity::getEventType)
                .contains("WALLET_RELEASE_PREVIOUS", "AUCTION_SETTLE_INITIATED", "AUCTION_ENDED");
    }
}
