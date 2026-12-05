# Phase 4 Implementation Plan: Debezium CDC, Kafka, Realtime & Search/DLQ

> **Goal:** Connect `wallet-service`, `auction-service`, `realtime-gateway`, and `ai-fraud-service` asynchronously via Debezium + Kafka, WebSocket/Redis Pub/Sub, Elasticsearch 8 indexing, and DLT management.

**Build / Test Commands (Windows PowerShell from repo root):**
- Reactor tests: `.\mvnw.cmd clean test`
- Per-service tests: `.\mvnw.cmd -pl services/<service> -am test`

---

### Task 1: Debezium + Elasticsearch Infrastructure (`infra/`)
- Add `debezium` (`8086:8083`) and `elasticsearch` (`9200:9200`) to `infra/docker-compose.infra.yml`.
- Create `infra/debezium/{wallet-outbox-connector.json,auction-outbox-connector.json,auction-cdc-connector.json,register-connectors.ps1,register-connectors.sh}`.

### Task 2: Shared Kafka Error Handler & Outbox Envelope Utilities (`libs/common-web`)
- Add `<optional>true</optional>` `spring-kafka` dependency in `libs/common-web/pom.xml`.
- Implement `KafkaTopics`, `KafkaErrorHandlerFactory` (`1s -> 5s -> 15s` 3 retries + `DeadLetterPublishingRecoverer`), and `OutboxMessageExtractor` with unit tests (`KafkaErrorHandlerFactoryTest`, `OutboxMessageExtractorTest`).

### Task 3: Bidirectional Kafka Consumers in `wallet-service` & `auction-service` (TDD)
- Update `wallet-service` (`WalletCommandKafkaConsumer`, `KafkaConfig`) consuming `wallet.commands` -> dispatching `WALLET_RELEASE_PREVIOUS`, `WALLET_HOLD_COMPENSATE`, `AUCTION_SETTLE_INITIATED`.
- Update `auction-service` (`AuctionEventKafkaConsumer`, `KafkaConfig`, idempotent `freezeIfActive`) consuming `wallet.events` (`AUCTION_FUNDS_CAPTURED`, `WALLET_HOLD_COMPENSATED`) & `fraud.commands` (`FREEZE_AUCTION`).
- Add unit + `@EmbeddedKafka` tests in both services.

### Task 4: `realtime-gateway` — STOMP WebSocket + Kafka + Redis Pub/Sub (TDD)
- Configure `pom.xml`, `application.yml`, `WebSocketConfig` (`/ws`), `RedisPubSubConfig`, `RealtimeEnvelope`, `RealtimeKafkaConsumer`, `RedisBroadcastPublisher`, `RedisBroadcastSubscriber`.
- Add `/ws/**` route in `api-gateway`.
- Add unit tests verifying destination routing and Redis Pub/Sub -> `SimpMessagingTemplate` delivery.

### Task 5: `ai-fraud-service` — `V1` Schema, `dlq/` Collector & Replay, `search/` Indexer + Strategy (TDD)
- Add `pom.xml`, `application.yml`, `V1__init_ai_fraud_schema.sql`, YAML i18n (`messages*.yml`), `AiFraudErrorCode` (`AI_001`..`AI_006`), `GlobalExceptionHandler`.
- Implement `dlq/` (`DlqMessageEntity`, `DlqMessageRepository`, MapStruct `DlqMapper`, `DlqCollectorConsumer` listening to `.*\\.DLT`, `DlqAdminService`, `DlqAdminController`).
- Implement `search/` (`AuctionDocument`, `AuctionSearchStore` Strategy interface with `ElasticsearchSearchStore` & `InMemorySearchStore`, `AuctionSearchIndexerConsumer`, `AuctionSearchController`).
- Update `api-gateway` routes (`/api/v1/auctions/search` -> `ai-fraud-service`, plus `GET /api/v1/ai/**` / `/api/v1/admin/dlq/**`).
- Write unit + `@WebMvcTest` tests for DLQ and Search.

### Task 6: Full Reactor Verification & Commit
- Run `.\mvnw.cmd clean test` and `npm --prefix d:\BIDVAULT\frontend run lint` and commit onto `feat/phase-4-cdc-kafka-realtime`.
