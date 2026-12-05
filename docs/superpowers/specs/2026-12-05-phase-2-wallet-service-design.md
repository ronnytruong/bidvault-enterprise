# Phase 2 Design: `wallet-service` (Double-Entry Ledger, Upfront Full-Max Delta Hold & gRPC Server)

**Date:** 2026-12-05  
**Scope:** Phase 2 of [SPEC.md](file:///d:/BIDVAULT/docs/SPEC.md) following [ARCHITECTURE_STANDARDS.md](file:///d:/BIDVAULT/docs/ARCHITECTURE_STANDARDS.md).

## 1. Intent & Goals
Build the financial core (`wallet-service`) managing user and system balances with immutable double-entry accounting (`AVAILABLE` and `FROZEN` buckets), **Upfront Full-Max Delta Hold** escrow semantics, composite idempotency, transactional outbox records (`wallet_db.outbox_events`), synchronous gRPC operations (`HoldFunds`, `VerifyAvailableFunds`, `CancelHold`), user/admin REST APIs, and automated 3-invariant financial reconciliation verified under 100-thread concurrency.

## 2. Key Architectural Decisions
1. **Concurrency & Deadlock Prevention:** Use pessimistic row locking (`SELECT ... FOR UPDATE`) ordered deterministically by ascending `wallet_id` (`UUID`), combined with `@Version` optimistic locking as a safety guard. Avoid pure optimistic retry loops because 100 concurrent threads hitting a single user wallet or `SYSTEM_EXTERNAL_FUNDING` would cause retry storms.
2. **Idempotent First-Deposit Wallet Creation:** `POST /api/v1/wallets/deposit` lazily creates `USER` wallets (`0.0000`) via PostgreSQL `INSERT ... ON CONFLICT DO NOTHING` before locking, preventing concurrent PK collisions on first deposit. `HoldFunds` for a missing wallet returns `HoldStatus.WALLET_NOT_FOUND`.
3. **Complete Financial Operations + Outbox Readiness:** Implement `deposit`, `withdraw`, `holdFunds`, `verifyAvailableFunds`, `cancelHold`, `releaseFunds`, `captureAndReleaseRemainder`, and `payoutOrder` (95% Seller / 5% `PLATFORM_FEE`), persisting `outbox_events` inside the same database transaction so Phase 4 Debezium CDC plugs in directly.
4. **Standards Compliance:** Follow `com.bidvault.wallet.{config,controller,exception,grpc,model/{entity,dto},repository,service}`, typed `WalletErrorCode` (`WAL_001`–`WAL_008`), `BidVaultException`, `BaseGlobalExceptionHandler`, and UTF-8 YAML i18n (`messages.yml` / `messages_vi.yml`).
