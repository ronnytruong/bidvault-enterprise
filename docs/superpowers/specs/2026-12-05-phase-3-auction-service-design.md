# Phase 3 Design: `auction-service` (Redis Lua Fast-Path, Proxy Bidding, gRPC Saga, Anti-Sniping & State Machine)

**Date:** 2026-12-05  
**Branch:** `feat/phase-3-auction-service`  
**Scope:** Phase 3 of [SPEC.md](file:///d:/BIDVAULT/docs/SPEC.md) (Hướng 1 — Hybrid Lua Fast-Path + Redisson Lock & gRPC Saga) following [ARCHITECTURE_STANDARDS.md](file:///d:/BIDVAULT/docs/ARCHITECTURE_STANDARDS.md).

## 1. Intent & Goals
Implement the core `auction-service` managing auction creation/approval lifecycle (`DRAFT -> PENDING_REVIEW -> SCHEDULED -> ACTIVE -> FROZEN / ENDED -> SETTLED`), atomic **Redis Lua** Fast-Path pre-validation and idempotency reservation, fail-fast **Redisson Distributed Lock** (`waitTime: 400ms`, `leaseTime: 5s`), deterministic **Proxy Bidding Engine**, synchronous **gRPC calls to `wallet-service`** (`HoldFunds` / `VerifyAvailableFunds`, `500ms` deadline + Resilience4j Circuit Breaker + Saga compensation outbox), **Anti-Sniping** (`< 15s -> +30s`, `max_anti_snipe_count = 10`), `FROZEN` / `UNFREEZE` pause mechanics (`remaining_duration_ms`), and a `500ms` multi-replica **Redis ZSET** end-of-auction scheduler.

## 2. Key Architectural Decisions
1. **Why Hybrid Lua Fast-Path + Redisson Lock + PostgreSQL/gRPC Saga (Hướng 1):**  
   `SPEC.md` Luồng A/B requires synchronous wallet escrow verification/holding (`HoldFunds` / `VerifyAvailableFunds`) *before* a winning price becomes visible. Redis Lua handles fast stateless edge checks (`Idempotency-Key` lookup/reservation and `auction:meta:{auctionId}` bounds check) plus post-commit atomic `auction:meta:{auctionId}` + `auction:schedule:end` ZSET synchronization, while Redisson Lock + PostgreSQL `@Version` protects the critical proxy-bidding + gRPC Saga transaction.
2. **Idempotency & Error Caching Policy:**  
   Outcomes for `2xx`, `400`, and `409` are cached in Redis under `bid:idem:{key}` (TTL 24h) and returned idempotently on retry. Transient `429`, `503`, and `5xx` errors explicitly **delete** the key so callers can retry safely with the same `Idempotency-Key`.
3. **MapStruct for Multi-Field DTOs & Package Structure:**  
   Use MapStruct (`1.6.3` + `lombok-mapstruct-binding` `0.2.0`) in `mapper/AuctionMapper.java` for `AuctionEntity -> AuctionDetailResponse` and `BidEntity -> BidResponse` mappings, while keeping financial and proxy-bid math strictly in `ProxyBiddingCalculator`. Organize packages cleanly under `config/`, `controller/`, `exception/`, `grpc/`, `mapper/`, `model/{entity,dto}/`, `repository/`, and `service/`.
4. **Strategy Pattern for Saga Compensation:**  
   Define a `SagaCompensationStrategy` registry (`PLACE_BID_SAGA`, `SETTLEMENT_SAGA`) rather than monolithic conditional branching so Phase 4 Kafka consumers plug directly into `markCompensated` / `markSettled`.
5. **Typed Error Codes (`AUC_001`–`AUC_012`) + YAML i18n:**  
   All REST errors flow through `GlobalExceptionHandler extends BaseGlobalExceptionHandler` with UTF-8 YAML bundles (`messages.yml`, `messages_vi.yml`).

## 3. Verification Scope
- Unit tests (`ProxyBiddingCalculatorTest`, `AuctionLifecycleServiceTest`, `BidPlacementServiceTest`, `WalletGrpcClientTest`, `AuctionMapperTest`).
- `@WebMvcTest` (`AuctionControllerWebTest`) verifying validation, idempotency header checks, RBAC (`ADMIN` on `/api/v1/admin/auctions/**`), and `vi` i18n translations.
- Integration test (`AuctionRedisPostgresIntegrationTest`) using Testcontainers PostgreSQL 16 + Redis 7 verifying Redis Lua Fast-Path rejection, Redisson locking, Anti-Sniping (`+30s` and max 10 cap), `FROZEN`/`UNFREEZE`, `500ms` ZSET scheduler expiration, and multi-thread concurrency.
