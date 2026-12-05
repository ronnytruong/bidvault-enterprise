# Phase 2 (`wallet-service`) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:executing-plans` (native inline execution) with `superpowers:test-driven-development` and `superpowers:verification-before-completion`. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement the complete `wallet-service` financial engine with Flyway `wallet_db` schema, Double-Entry Ledger (`AVAILABLE` / `FROZEN`), Upfront Full-Max Delta Hold, gRPC server (`HoldFunds`, `VerifyAvailableFunds`, `CancelHold`), REST APIs, YAML i18n (`WAL_*` codes), and 100-thread Testcontainers reconciliation verification.

**Architecture:** `wallet-service` persists balances in `wallets`, per-auction locks in `auction_escrow_holds`, append-only balanced legs in `ledger_entries`, and CDC events in `outbox_events`. Multi-wallet updates lock rows in ascending `UUID` order (`PESSIMISTIC_WRITE`) with `@Version` protection.

**Tech Stack:** Java 21 bytecode (`OpenJDK 25`), Spring Boot `3.5.16`, Spring Data JPA + PostgreSQL 16 + Flyway, `net.devh:grpc-server-spring-boot-starter:3.1.0.RELEASE`, `proto-contracts`, `common-web`, Testcontainers PostgreSQL 16, JUnit 5 + AssertJ.

**Spec:** [SPEC.md](file:///d:/BIDVAULT/docs/SPEC.md) & [ARCHITECTURE_STANDARDS.md](file:///d:/BIDVAULT/docs/ARCHITECTURE_STANDARDS.md)

## Global Constraints
- All monetary values use `BigDecimal` scaled strictly to 4 decimal places (`NUMERIC(19, 4)`); inputs with `scale > 4` or `<= 0` fail with `WAL_001`.
- Every ledger mutation writes balanced `DEBIT` and `CREDIT` pairs (`SUM(CREDIT) == SUM(DEBIT)` globally and matching per-bucket balances).
- `SYSTEM_EXTERNAL_FUNDING` (`00000000-0000-0000-0000-000000000001`), `PLATFORM_ESCROW` (`...002`), and `PLATFORM_FEE` (`...003`) are seeded via Flyway.
- Package structure must follow `config/`, `controller/`, `exception/`, `grpc/`, `model/{entity,dto}/`, `repository/`, `service/` with `YamlMessageSource` i18n.
- Follow RED -> GREEN TDD for every service, template, gRPC server, controller, and reconciliation component.

## Review Focus
- Concurrent first-time `deposit` on the same `userId` must not throw duplicate-PK exceptions (`INSERT ... ON CONFLICT DO NOTHING` before `FOR UPDATE`).
- Duplicate `idempotencyKey` retries (both sequential and concurrent) must never double-credit or double-hold funds.
- `HoldFunds` for a user who previously had an active hold that was `RELEASED` (`status = RELEASED`) must re-activate the hold and lock full `targetMaxAmount` rather than subtracting stale `held_amount`.
- `CaptureAndReleaseRemainder` when `heldAmount > finalPrice` must both `CAPTURE` `finalPrice` to `PLATFORM_ESCROW` and `RELEASE` the remainder `(heldAmount - finalPrice)` back to winner `AVAILABLE`.
- `AdminWalletController` (`GET /api/v1/admin/wallets/reconciliation`) must reject non-`ADMIN` `X-User-Role` headers with `403` (`SYS_004`).

---

### Task 1: Dependencies, Configuration, Flyway Schema & Domain Entities
**Files:**
- Modify: `services/wallet-service/pom.xml`, `services/wallet-service/src/main/resources/application.yml`
- Create: `services/wallet-service/src/main/resources/db/migration/V1__init_wallet_schema.sql`
- Create: `services/wallet-service/src/main/resources/messages.yml`, `services/wallet-service/src/main/resources/messages_vi.yml`
- Create: `services/wallet-service/src/main/java/com/bidvault/wallet/config/I18nConfig.java`
- Create: `services/wallet-service/src/main/java/com/bidvault/wallet/exception/{WalletErrorCode,GlobalExceptionHandler}.java`
- Create: `services/wallet-service/src/main/java/com/bidvault/wallet/model/entity/{WalletType,AccountBucket,EntryType,EntryDirection,EscrowHoldStatus,WalletEntity,AuctionEscrowHoldId,AuctionEscrowHoldEntity,LedgerEntryEntity,OutboxEventEntity}.java`
- Create: `services/wallet-service/src/main/java/com/bidvault/wallet/repository/{WalletRepository,AuctionEscrowHoldRepository,LedgerEntryRepository,OutboxEventRepository}.java`

- [ ] **Step 1:** Update `pom.xml` (JPA, PostgreSQL, Flyway, Validation, Lombok, Testcontainers PostgreSQL) and `application.yml` (datasource `wallet_db`, `open-in-view: false`, `ddl-auto: validate`, `flyway.enabled: true`).
- [ ] **Step 2:** Create `V1__init_wallet_schema.sql` matching `SPEC.md` Section 4.1 + `outbox_events` + deterministic UUID seeds for the 3 system wallets.
- [ ] **Step 3:** Create `WalletErrorCode` (`WAL_001`–`WAL_008`), `GlobalExceptionHandler`, `I18nConfig`, and YAML messages (`messages.yml`, `messages_vi.yml`).
- [ ] **Step 4:** Create JPA entities and Spring Data repositories (including native `insertIfAbsent` and ordered `findAllByUserIdInOrderByUserIdAscForUpdate`).
- [ ] **Step 5:** Update `WalletContractTest` or run `.\mvnw.cmd -pl services/wallet-service -am test-compile` to verify clean compilation.

---

### Task 2: `LedgerPostingTemplate` & Double-Entry Invariants (TDD)
**Files:**
- Create: `services/wallet-service/src/main/java/com/bidvault/wallet/service/LedgerPostingTemplate.java`
- Test: `services/wallet-service/src/test/java/com/bidvault/wallet/service/LedgerPostingTemplateTest.java`

**Interfaces:**
- Produces: `postBalancedTransfer(WalletEntity debitWallet, AccountBucket debitBucket, WalletEntity creditWallet, AccountBucket creditBucket, EntryType entryType, BigDecimal amount, UUID referenceId, String idempotencyKey)`

- [ ] **Step 1:** Write failing unit tests in `LedgerPostingTemplateTest` verifying: (a) `DEPOSIT` (`SYSTEM_EXTERNAL_FUNDING.AVAILABLE` -> `USER.AVAILABLE`) allows negative funding balance and updates `balance_after`; (b) `HOLD` (`USER.AVAILABLE` -> `USER.FROZEN`) rejects insufficient available balance with `WAL_002`; (c) `HOLD` updates both buckets on the same `WalletEntity` accurately; (d) `CAPTURE` + `RELEASE` balances sum to zero.
- [ ] **Step 2:** Run `.\mvnw.cmd -f services/wallet-service/pom.xml test -Dtest=LedgerPostingTemplateTest` -> verify RED (`UnsupportedOperationException`).
- [ ] **Step 3:** Implement `LedgerPostingTemplate` mutating `WalletEntity` balances, validating non-negative constraints for non-funding wallets, and persisting paired `DEBIT`/`CREDIT` `LedgerEntryEntity` rows.
- [ ] **Step 4:** Run `LedgerPostingTemplateTest` -> verify GREEN.

---

### Task 3: `WalletCommandService`, `WalletQueryService` & `ReconciliationService` (TDD)
**Files:**
- Create: `services/wallet-service/src/main/java/com/bidvault/wallet/model/dto/{DepositRequest,WithdrawRequest,WalletBalanceResponse,LedgerEntryResponse,ReconciliationReportResponse}.java`
- Create: `services/wallet-service/src/main/java/com/bidvault/wallet/service/{WalletCommandService,WalletQueryService,ReconciliationService}.java`
- Test: `services/wallet-service/src/test/java/com/bidvault/wallet/service/WalletCommandServiceTest.java`

**Interfaces:**
- Produces:
  - `deposit(UUID userId, BigDecimal amount, String idempotencyKey)` -> `WalletBalanceResponse`
  - `withdraw(UUID userId, BigDecimal amount, String idempotencyKey)` -> `WalletBalanceResponse`
  - `holdFunds(UUID userId, UUID auctionId, BigDecimal targetMaxAmount, String idempotencyKey)` -> `HoldResult`
  - `verifyAvailableFunds(UUID userId, BigDecimal requiredAmount)` -> `VerifyResult`
  - `cancelHold(UUID userId, UUID auctionId, String idempotencyKey, String reason)` -> `CancelResult`
  - `releaseFunds(UUID userId, UUID auctionId, String idempotencyKey)` -> `CancelResult`
  - `captureAndReleaseRemainder(UUID auctionId, UUID winnerId, BigDecimal finalPrice, String idempotencyKey)` -> `void`
  - `payoutOrder(UUID orderId, UUID sellerId, BigDecimal grossAmount, String idempotencyKey)` -> `void`
  - `verifyInvariants()` -> `ReconciliationReportResponse`

- [ ] **Step 1:** Write failing unit tests in `WalletCommandServiceTest` covering: (a) Delta Hold (`10M` -> `12M` locks only `2M`, and `10M` -> `9M` returns `INVALID_REQUEST`); (b) idempotent `deposit` / `holdFunds` retry does not duplicate ledger entries; (c) re-bidding after `RELEASED` hold locks full `targetMaxAmount`; (d) `captureAndReleaseRemainder` captures `finalPrice` to `PLATFORM_ESCROW` and releases excess `(maxAmount - finalPrice)` to winner `AVAILABLE`, emitting `AUCTION_FUNDS_CAPTURED` outbox event; (e) `payoutOrder` splits 95% to seller and 5% to `PLATFORM_FEE`; (f) `verifyAvailableFunds` handles missing wallet / insufficient / sufficient cleanly.
- [ ] **Step 2:** Run `WalletCommandServiceTest` -> verify RED.
- [ ] **Step 3:** Implement `WalletCommandService`, `WalletQueryService`, `ReconciliationService`, and DTOs.
- [ ] **Step 4:** Run `WalletCommandServiceTest` -> verify GREEN.

---

### Task 4: gRPC Server & Exception Advice (TDD)
**Files:**
- Create: `services/wallet-service/src/main/java/com/bidvault/wallet/grpc/{WalletGrpcServer,GrpcExceptionAdvice}.java`
- Test: `services/wallet-service/src/test/java/com/bidvault/wallet/grpc/WalletGrpcServerTest.java`

- [ ] **Step 1:** Write failing unit tests in `WalletGrpcServerTest` exercising `HoldFunds` (valid, invalid UUID/amount -> `INVALID_REQUEST`, missing wallet -> `WALLET_NOT_FOUND`, insufficient -> `INSUFFICIENT_FUNDS`), `VerifyAvailableFunds`, and `CancelHold` (`CANCELLED`, `NOT_FOUND`, `ALREADY_RELEASED`).
- [ ] **Step 2:** Run `WalletGrpcServerTest` -> verify RED.
- [ ] **Step 3:** Implement `WalletGrpcServer` (`@GrpcService`) delegating to `WalletCommandService` and `GrpcExceptionAdvice` (`@GrpcAdvice`).
- [ ] **Step 4:** Run `WalletGrpcServerTest` -> verify GREEN.

---

### Task 5: REST Controllers & Localized Validation (TDD)
**Files:**
- Create: `services/wallet-service/src/main/java/com/bidvault/wallet/controller/{WalletController,AdminWalletController}.java`
- Test: `services/wallet-service/src/test/java/com/bidvault/wallet/controller/WalletControllerWebTest.java`

- [ ] **Step 1:** Write failing `@WebMvcTest` tests in `WalletControllerWebTest` verifying: (a) `GET /api/v1/wallets/me` uses `X-User-Id` header; (b) `POST /api/v1/wallets/deposit` missing `Idempotency-Key` returns `400` (`SYS_001`) and invalid amount `> 4` decimals returns `400` (`WAL_001`) localized in `vi` (`Accept-Language: vi`); (c) `GET /api/v1/admin/wallets/reconciliation` rejects `X-User-Role: BIDDER` with `403` (`SYS_004`) and allows `ADMIN`.
- [ ] **Step 2:** Run `WalletControllerWebTest` -> verify RED.
- [ ] **Step 3:** Implement `WalletController` and `AdminWalletController`.
- [ ] **Step 4:** Run `WalletControllerWebTest` -> verify GREEN.

---

### Task 6: 100-Thread Concurrency & 3-Invariant Reconciliation Integration Test (Testcontainers)
**Files:**
- Create: `services/wallet-service/src/test/java/com/bidvault/wallet/WalletConcurrencyIntegrationTest.java`

- [ ] **Step 1:** Write `WalletConcurrencyIntegrationTest` (`@SpringBootTest`, `@Testcontainers(disabledWithoutDocker = true)` with PostgreSQL 16 + Flyway + real gRPC `in-process` or `WalletGrpcServer` + HTTP `TestRestTemplate`):
  - **Scenario A (100 concurrent threads hitting same user wallet):** 50 concurrent deposits + 50 concurrent `HoldFunds` / `CancelHold` calls across multiple auctions -> assert zero negative balances and zero unhandled deadlocks.
  - **Scenario B (Full auction lifecycle + settlement + payout):** User A holds `15M`, outbid/released, User B holds `20M`, raises to `25M` (delta `5M`), auction settles at `18M` (`CAPTURE` `18M` + `RELEASE` `7M` excess), order pays out (`95%` Seller, `5%` Fee).
  - **Scenario C (Assert all 3 Financial Invariants via `ReconciliationService`):**
    1. No non-funding wallet has `available_balance < 0`; no wallet has `frozen_balance < 0`.
    2. For every wallet & bucket: `SUM(CREDIT) - SUM(DEBIT)` matches `available_balance` / `frozen_balance`, and `SUM(ALL CREDIT) == SUM(ALL DEBIT)` globally.
    3. `SUM(held_amount)` for `ACTIVE` `auction_escrow_holds` == `SUM(frozen_balance)` across all wallets.
- [ ] **Step 2:** Run `.\mvnw.cmd clean test` across all 9 reactor modules and confirm `BUILD SUCCESS` (noting Docker/Testcontainers run status explicitly).
- [ ] **Step 3:** Update ledger & commit cleanly onto `feat/phase-2-wallet-service` (branched from current `feat/phase-1-foundation` or PR flow).
