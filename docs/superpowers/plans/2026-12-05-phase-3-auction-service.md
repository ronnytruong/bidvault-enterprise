# Phase 3 Implementation Plan: `auction-service`

> **Goal:** Implement `auction-service` with Flyway schema (`auction_db`), MapStruct DTO mapping, Redis Lua Fast-Path/sync scripts, Redisson distributed lock + `@Version`, deterministic Proxy Bidding Engine, Resilience4j gRPC Wallet client + Saga Outbox compensation, Anti-Sniping, `FROZEN`/`UNFREEZE`, and ZSET scheduler.

**Build / Test Commands (Windows PowerShell from repo root):**
- Module tests: `.\mvnw.cmd -pl services/auction-service -am test`
- Full reactor: `.\mvnw.cmd clean test`

---

### Task 1: Dependencies, Flyway Schema, i18n, Exceptions, Entities, MapStruct & Repositories
- Update `services/auction-service/pom.xml` (`jpa`, `validation`, `flyway`, `postgresql`, `data-redis`, `redisson-spring-boot-starter:3.52.0`, `resilience4j-circuitbreaker:2.3.0`, `mapstruct:1.6.3`, `lombok-mapstruct-binding:0.2.0`, `testcontainers`).
- Configure `services/auction-service/src/main/resources/application.yml` (`auction_db`, Redis, Flyway, Resilience4j settings, scheduler interval).
- Add Flyway migration `services/auction-service/src/main/resources/db/migration/V1__init_auction_schema.sql` matching `SPEC.md` §4.2.
- Create `config/{I18nConfig,RedisConfig,ResilienceConfig,WebConfig}.java`, `exception/{AuctionErrorCode,GlobalExceptionHandler}.java`, `messages.yml`, `messages_vi.yml`.
- Create JPA entities (`AuctionStatus`, `AuctionEntity`, `ProxyBidId`, `ProxyBidEntity`, `BidStatus`, `BidEntity`, `SagaType`, `SagaStatus`, `SagaTransactionEntity`, `OutboxEventEntity`), DTOs, `mapper/AuctionMapper.java`, and Spring Data JPA repositories.

### Task 2: Pure Proxy Bidding Calculator & Auction Lifecycle State Machine (TDD)
- Write `ProxyBiddingCalculatorTest` covering all 5 `SPEC.md` Luồng B cases (first bidder, self-raise, new bidder > leader, tie maxB == maxA, incoming < leader max), invalid/self-bid rejection, and `:auto` counter-bid generation.
- Write `AuctionLifecycleServiceTest` verifying valid transitions (`DRAFT -> PENDING_REVIEW -> SCHEDULED -> ACTIVE -> FROZEN <-> ACTIVE -> ENDED -> SETTLED`), invalid transitions -> `AUC_003`, `FREEZE` capturing `remaining_duration_ms`, and `UNFREEZE` recomputing `endTime`.
- Implement `ProxyBiddingCalculator` and `AuctionLifecycleService` (+ `RedisAuctionCacheService` calls for scheduled/frozen/active sync).

### Task 3: Redis Lua Fast-Path Scripts, `WalletGrpcClient` (500ms + CircuitBreaker) & Bid Saga (TDD)
- Add Lua scripts in `src/main/resources/lua/fast_path_bid_guard.lua` and `src/main/resources/lua/sync_auction_meta.lua`.
- Implement `RedisAuctionCacheService` (executes scripts, manages cached idempotency responses & transient key deletion).
- Implement `WalletGrpcClient` calling `WalletGrpcServiceBlockingStub` with `500ms` deadline + programmatic Resilience4j `CircuitBreaker` (`WALLET_UNAVAILABLE` fallback + `WalletCallResult`).
- Implement `SagaCompensationStrategy` registry (`PLACE_BID_SAGA`, `SETTLEMENT_SAGA`) and `BidSagaService`.
- Implement `BidCommitTxService` (transactional DB commit + Anti-Sniping `<15s -> +30s`, max 10 + `AUCTION_BID_ACCEPTED` & `WALLET_RELEASE_PREVIOUS` outbox) and `BidPlacementService` (Luồng A orchestrator with Redisson `RLock`).
- Write comprehensive unit tests (`BidPlacementServiceTest`, `WalletGrpcClientTest`).

### Task 4: REST Controllers, ZSET Close Scheduler & API Gateway Admin Route (TDD)
- Implement `AuctionController` (`POST /api/v1/auctions`, `POST /api/v1/auctions/{id}/submit`, `GET /api/v1/auctions`, `GET /api/v1/auctions/{id}`, `GET /api/v1/auctions/{id}/bids`).
- Implement `BidController` (`POST /api/v1/auctions/{id}/bids` enforcing `X-User-Id`, `Idempotency-Key`, `X-Device-Fingerprint`, `X-Forwarded-For`).
- Implement `AdminAuctionController` (`POST /api/v1/admin/auctions/{id}/approve`, `/freeze`, `/unfreeze` checking `ADMIN` role).
- Implement `AuctionCloseScheduler` (`@Scheduled(fixedDelay = 500)`) polling `auction:schedule:end` ZSET and locking `lock:auction:{auctionId}` to transition `ACTIVE -> ENDED` and write `AUCTION_SETTLE_INITIATED` outbox.
- Add `/api/v1/admin/auctions/**` to `services/api-gateway/src/main/resources/application.yml`.
- Write `@WebMvcTest` suite (`AuctionControllerWebTest`).

### Task 5: Postgres + Redis Testcontainers Integration Test & Full Reactor Verification
- Write `AuctionRedisPostgresIntegrationTest` using Testcontainers Postgres 16 + Redis 7 verifying Redis Lua fast-path, `ProxyBidding` concurrency under Redisson lock, Anti-Sniping `+30s`, `FROZEN`/`UNFREEZE`, and `ZSET` close scheduler.
- Run `.\mvnw.cmd clean test` and `npm --prefix d:\BIDVAULT\frontend run lint` and commit onto `feat/phase-3-auction-service`.
