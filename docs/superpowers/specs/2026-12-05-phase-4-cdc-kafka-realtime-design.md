# Phase 4 Design: Debezium CDC, Two-Way Kafka, Realtime Gateway & Search/DLQ

**Date:** 2026-12-05  
**Branch:** `feat/phase-4-cdc-kafka-realtime`  
**Scope:** Phase 4 of [SPEC.md](file:///d:/BIDVAULT/docs/SPEC.md#L380) following [ARCHITECTURE_STANDARDS.md](file:///d:/BIDVAULT/docs/ARCHITECTURE_STANDARDS.md).

## 1. Intent & Goals
Connect the transactional Outbox tables created in Phase 2 (`wallet_db.outbox_events`) and Phase 3 (`auction_db.outbox_events`) plus `auction_db.auctions` CDC via **Debezium Connect -> Apache Kafka**, implement bidirectional asynchronous Kafka workflows across `wallet-service` and `auction-service` with standardized `1s -> 5s -> 15s` (3 retries -> `*.DLT`) error handling, build stateless **WebSocket STOMP + Redis Pub/Sub** fanout in `realtime-gateway`, and build the **DLQ Collector** (`/api/v1/admin/dlq/**`) and **Elasticsearch 8 Search Indexer** (`/api/v1/auctions/search` & `/api/v1/ai/search`) modules inside `ai-fraud-service`.

## 2. Key Architectural Decisions
1. **Local Compose & Connector Topology (`infra/`):**  
   Add `debezium` (`quay.io/debezium/connect:2.7.3.Final`, mapped to host port `8086` to avoid conflicting with `auction-service` on `8083`) and single-node `elasticsearch` (`8.17.2`, port `9200`) to `infra/docker-compose.infra.yml`, backed by versioned Debezium connector configs under `infra/debezium/` (`EventRouter` SMT for outbox routing + `ExtractNewRecordState` for `public.auctions` CDC).
2. **Optional Kafka Utilities in `common-web`:**  
   Add `spring-kafka` as `<optional>true</optional>` in `libs/common-web/pom.xml` (preserving WebFlux isolation in `api-gateway`) providing `KafkaTopics`, `KafkaErrorHandlerFactory` (3 retries `1s -> 5s -> 15s` + `DeadLetterPublishingRecoverer`), and `OutboxMessageExtractor` (reading both Debezium `eventType` header and JSON envelope payloads cleanly).
3. **Bidirectional Kafka Integration:**  
   - `wallet-service` consumes `wallet.commands` (`WALLET_RELEASE_PREVIOUS`, `WALLET_HOLD_COMPENSATE`, `AUCTION_SETTLE_INITIATED`).
   - `auction-service` consumes `wallet.events` (`AUCTION_FUNDS_CAPTURED`, `WALLET_HOLD_COMPENSATED`) and `fraud.commands` (`FREEZE_AUCTION`, idempotently ignoring already frozen/ended auctions).
4. **Stateless Multi-Replica Realtime Fanout (`realtime-gateway`):**  
   Kafka listeners map domain events (`auction.events`, `wallet.events`, `fraud.alert`) into targeted STOMP destinations (`/topic/auctions/{auctionId}`, `/topic/wallets/{userId}`, `/topic/admin/alerts`) and publish them onto Redis Pub/Sub (`bidvault:realtime:broadcast`) so every connected replica fans out updates regardless of Kafka partition ownership.
5. **Hybrid Package-by-Feature in `ai-fraud-service` + Full `ai_fraud_db` Schema:**  
   Initialize all 3 `SPEC.md` §4.3 tables (`bidder_behavior_profiles`, `fraud_alerts`, `dlq_messages`) in `V1__init_ai_fraud_schema.sql`. Organize Phase 4 features into `dlq/` (`*.DLT` consumer -> PostgreSQL + `/api/v1/admin/dlq/**` replay/compensate/ignore) and `search/` (CDC indexer + Strategy interface `AuctionSearchStore` supporting live Elasticsearch 8 HTTP `RestClient` and in-memory mode for unit/load tests).
