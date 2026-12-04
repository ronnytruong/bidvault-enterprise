# ĐẶC TẢ KỸ THUẬT HỆ THỐNG: BIDVAULT ENTERPRISE

**Nền tảng Đấu giá Thời gian thực, Ví Ký quỹ Phân tán & Phát hiện Gian lận AI**

---

## 1. Kiến trúc Tổng thể (System Architecture)

Hệ thống áp dụng kiến trúc **Microservices** (6 services độc lập theo mô hình Database-per-service), giao tiếp đồng bộ độ trễ thấp qua **gRPC** cho luồng cần phản hồi tức thì và giao tiếp bất đồng bộ qua **Apache Kafka + Debezium CDC** để đảm bảo tính nhất quán cuối cùng (Eventual Consistency).

```mermaid
graph TD
    Client["Next.js App (Buyer / Seller / Admin War Room)"]

    Client -->|HTTPS REST| GW["api-gateway (Spring Cloud Gateway)"]
    Client -->|WSS STOMP / SSE| RT["realtime-gateway (WebSocket Hub)"]

    GW --> AUTH["identity-service (Auth / JWT / RBAC)"]
    GW --> AUC["auction-service (Core Engine / Saga Orchestrator)"]
    GW --> WAL["wallet-service (Escrow / Double-Entry Ledger)"]
    GW --> AI["ai-fraud-service (AI / Fraud / Search Indexer / DLQ)"]

    AUC <-->|"gRPC + Resilience4j (Hold / Verify / Cancel)"| WAL
    AUC <-->|"Fast-Path Meta Hash, Lock & ZSET"| REDIS[("Redis Cluster")]
    RT <-->|"Pub/Sub"| REDIS

    AUTH --> DB_AUTH[("PostgreSQL: identity_db")]
    AUC --> DB_AUC[("PostgreSQL: auction_db")]
    WAL --> DB_WAL[("PostgreSQL: wallet_db")]
    AI --> DB_AI[("PostgreSQL: ai_fraud_db")]

    DB_AUC -->|"WAL Log"| DEB["Debezium CDC"]
    DB_WAL -->|"WAL Log"| DEB

    DEB -->|"Outbox & CDC Events"| KAFKA[["Apache Kafka"]]

    KAFKA -->|"wallet.commands / auction.events"| WAL
    KAFKA -->|"fraud.commands / wallet.events"| AUC
    KAFKA -->|"price-updated / balance-updated / fraud.alert"| RT
    KAFKA -->|"bid.placed / auctions CDC / *.DLT"| AI

    AI <-->|"BM25 + kNN Vector"| ES[("Elasticsearch 8")]
    AI <-->|"Multimodal & Risk Agent"| LLM["Gemini / OpenAI API"]
    AUC --> MINIO[("MinIO S3 Storage")]
```

### Danh mục Tech Stack

| Nhóm | Công nghệ | Mục đích cụ thể |
| :--- | :--- | :--- |
| **Backend** | Java 21, Spring Boot 3.x, Spring Cloud Gateway, Spring AI | 6 Microservices cốt lõi, Virtual Threads tối ưu IO, tích hợp LLM. |
| **Giao tiếp** | REST (External), gRPC + Protobuf (Internal Sync), WebSocket STOMP | Giảm độ trễ giữa `auction-service` và `wallet-service`, đẩy dữ liệu live. |
| **Dữ liệu & Tìm kiếm** | PostgreSQL 16 (4 DB tách biệt), Redis, Elasticsearch 8, MinIO | Lưu trữ ACID, khóa phân tán, Fast-Path cache, Hybrid Search (BM25 + kNN Vector). |
| **Event & CDC** | Apache Kafka, Kafka Streams, Debezium Connect | Event-driven, Outbox Pattern không polling, Streaming phát hiện gian lận. |
| **Frontend** | Next.js (App Router), TypeScript, TanStack Query, TailwindCSS, React Flow | SSR/SEO, High-frequency Live Room, Admin War Room & Fraud Graph. |
| **Vận hành & Test** | OpenTelemetry, Grafana Stack (Tempo/Prometheus/Loki), k6, Toxiproxy, Kubernetes (Kind/k3s) + Helm | Distributed Tracing, Load Test, Chaos Engineering, Auto-scaling (HPA). |

---

## 2. Đặc tả chi tiết 6 Microservices

### 2.1. `api-gateway`
* **Trách nhiệm:** Điểm vào duy nhất cho mọi REST API. Xác thực JWT (xác minh chữ ký bằng Public Key/JWKS từ `identity-service`), gắn `X-Correlation-Id` và `X-User-Id` vào header chuyển xuống dưới.
* **Rate Limiting:** Redis Token Bucket phân tầng — `5 req/s` cho endpoint `/bids` (chống bot), `60 req/s` cho các endpoint đọc dữ liệu.
* **Device Fingerprinting:** Bắt buộc thu thập IP thật (`X-Forwarded-For`) và `X-Device-Fingerprint` đẩy kèm request để phục vụ module chống gian lận.

### 2.2. `identity-service` (`identity_db`)
* **Trách nhiệm:** Đăng ký, đăng nhập (Access Token ngắn hạn 15 phút + Refresh Token lưu Redis hỗ trợ thu hồi/rotation), cung cấp JWKS endpoint, phân quyền RBAC (`BIDDER`, `SELLER`, `ADMIN`), quản lý trạng thái khóa tài khoản (khi bị nghi gian lận).

### 2.3. `wallet-service` (`wallet_db`)
* **Trách nhiệm:** Quản lý số dư tài chính bằng **Double-Entry Ledger** cân bằng tuyệt đối theo từng tiểu khoản (`AVAILABLE` và `FROZEN`), vận hành 3 ví hệ thống (`SYSTEM_EXTERNAL_FUNDING`, `PLATFORM_ESCROW`, `PLATFORM_FEE`) và cơ chế **Upfront Full-Max Delta Hold**.
* **Cơ chế Upfront Full-Max Delta Hold:** Người đặt Proxy Bid bị khóa toàn bộ `maxAmount` ngay tại thời điểm trở thành người dẫn đầu (`HOLD`). Nếu User A đang giữ vị trí dẫn đầu với mức trần `maxA = 10 triệu` (đã khóa 10 triệu cho `auction_1`) và tự nâng trần lên `12 triệu`, hệ thống chỉ khóa thêm phần chênh lệch **2 triệu**. Khi phiên chốt (`ENDED`), hệ thống `CAPTURE` đúng `final_price` và `RELEASE` phần dư `(maxAmount - final_price)` về lại ví `AVAILABLE` của người thắng.
* **Giao tiếp:** Mở gRPC server (`HoldFunds`, `VerifyAvailableFunds`, `CancelHold`) cho `auction-service` gọi đồng bộ; lắng nghe Kafka topic `wallet.commands` / `auction.events` để xử lý `ReleaseFunds`, `CaptureAndReleaseRemainder`, `CompensateHold`, và phát `wallet.events` (`AUCTION_FUNDS_CAPTURED`, `WALLET_HOLD_COMPENSATED`).

### 2.4. `auction-service` (`auction_db`)
* **Trách nhiệm:** Quản lý vòng đời phiên đấu giá (`DRAFT -> PENDING_REVIEW -> SCHEDULED -> ACTIVE -> FROZEN / ENDED -> SETTLED`), thực thi **Redis Fast-Path Pre-Validation** qua Hash `auction:meta:{auctionId}`, điều phối **Saga Pattern**, chạy **Proxy Bidding Engine**, xử lý **Anti-Sniping** (`max_anti_snipe_count = 10`), xử lý lệnh `FREEZE_AUCTION` / `UNFREEZE` (`remaining_duration_ms`), và lên lịch chốt phiên đa replica bằng **Redis ZSET**.

### 2.5. `realtime-gateway` (Stateless)
* **Trách nhiệm:** Duy trì hàng nghìn kết nối WebSocket (STOMP) / SSE từ trình duyệt mà không chứa logic nghiệp vụ nặng.
* **Cơ chế Scale:** Subscribe các topic Kafka (`auction.price-updated`, `wallet.balance-updated`, `fraud.alert`) và đồng bộ qua Redis Pub/Sub để có thể chạy nhiều replica song song.

### 2.6. `ai-fraud-service` (`ai_fraud_db`)
* **Trách nhiệm 1 (AI Listing & RAG Pricing):** Nhận ảnh từ MinIO -> gọi Spring AI (Multimodal) trích xuất thông tin & kiểm duyệt hàng cấm -> tạo Vector Embedding -> truy vấn **Elasticsearch kNN** lấy 5 phiên `ENDED` tương đồng nhất -> sinh khoảng giá khởi điểm đề xuất kèm giải thích.
* **Trách nhiệm 2 (Real-time Shill Bidding Detection & Behavior Profiling):** Dùng **Kafka Streams** kết hợp hồ sơ lịch sử `bidder_behavior_profiles` trong `ai_fraud_db` để phát hiện quân xanh đẩy giá ảo, gọi AI Agent chấm điểm rủi ro (`0-100`), lưu `fraud_alerts` (phục vụ Fraud Graph) và phát lệnh `FREEZE_AUCTION` qua Kafka topic `fraud.commands` nếu vượt ngưỡng.
* **Trách nhiệm 3 (Search Indexer & DLQ Collector Module — nội bộ):**
  * **Search Indexer Consumer:** Lắng nghe sự kiện Debezium CDC từ bảng `auctions`, sinh vector embedding (khi text thay đổi) và upsert trực tiếp vào **Elasticsearch 8**.
  * **DLQ Consumer:** Thu thập mọi bản tin từ các topic `*.DLT` và lưu vào bảng `dlq_messages` trong `ai_fraud_db` để Admin kiểm tra/xử lý trên War Room.

---

## 3. Đặc tả 5 Luồng Kỹ thuật Cốt lõi

### Luồng A: Đặt giá Phân tán, Fast-Path & Saga Pattern (Hybrid Sync/Async)
Giải quyết bài toán nhất quán dữ liệu giữa `auction_db` và `wallet_db`, chặn tải rác ở tốc độ cao và giữ độ trễ ổn định trong Flash Crowd.

1. **Idempotency Check & Cache Policy:** Client bắt buộc gửi header `Idempotency-Key` (UUID). `auction-service` kiểm tra Redis:
   * Nếu đã có kết quả cached (`2xx` hoặc lỗi nghiệp vụ cố định `400`, `409`), trả về kết quả cũ ngay lập tức.
   * **Chính sách lỗi tạm thời:** Chỉ lưu cache Idempotency cho `2xx`, `400`, `409`. Nếu phát sinh `429`, `503` hoặc `5xx`, **xóa ngay `Idempotency-Key` khỏi Redis** để cho phép client retry an toàn bằng chính key đó.
2. **Redis Fast-Path Pre-Validation:** Trước khi xin lock, đọc Redis Hash `auction:meta:{auctionId}` (`status`, `current_price`, `step_price`, `winner_id`, `end_time_ms`):
   * Nếu `status != ACTIVE` hoặc `now > end_time_ms` -> trả ngay **`HTTP 409 Conflict`**.
   * Nếu `bidderId != winner_id` và `maxAmount < current_price + step_price` (hoặc `< start_price` khi chưa có `winner_id`) -> loại ngay bằng **`HTTP 409 Conflict`** mà không chạm Redisson Lock hay DB.
   * *(Fallback nếu cache miss: đi tiếp vào Lock để nạp lại từ DB).*
3. **Acquire Distributed Lock (Fail-Fast):** Xin khóa Redisson `lock:auction:{auctionId}` (`waitTime: 400ms`, `leaseTime: 5s`). Nếu quá `400ms` không lấy được lock -> fail-fast trả **`HTTP 429 Too Many Requests`**. Giữ **Optimistic Locking (`@Version`)** trên bảng `auctions` và `wallets` làm lớp bảo vệ nếu lease lock hết hạn do GC pause hoặc DB chậm.
4. **Calculate Outcome & Saga Init (Inside Lock):** Đọc/kiểm tra lại `status == ACTIVE && end_time > now` từ DB, chạy **Proxy Bidding Engine** (Luồng B) để xác định nhánh tài chính:
   * *Nhánh cần khóa tiền (`B` thắng `A`, `B` là người đầu tiên, hoặc `A` tự nâng trần):* Tạo bản ghi `saga_transactions` (`STARTED`) và chuyển sang `HoldFunds`.
   * *Nhánh giữ nguyên người dẫn đầu (`maxB <= maxA`, `B != A`):* `A` đã khóa đủ `maxA` trước đó nên không cần khóa thêm, `B` không bị khóa tiền -> chỉ gọi `VerifyAvailableFunds`.
5. **Step 1 — Synchronous Wallet Call (gRPC, timeout `500ms`, Resilience4j Circuit Breaker):**
   * *Với nhánh cần Hold:* Gọi `wallet-service.HoldFunds(targetUserId, auctionId, targetMaxAmount, idempotencyKey)` (`wallet-service` tự tính phần delta so với `auction_escrow_holds`).
     * Nếu `wallet-service` báo không đủ tiền -> ghi `REJECTED`, nhả Lock, cache Idempotency `400`, trả **`HTTP 400`**.
     * Nếu timeout / lỗi mạng -> ghi `WALLET_HOLD_COMPENSATE` vào `outbox_events`, đánh dấu Saga là `COMPENSATING`, nhả Lock, **xóa key Idempotency khỏi Redis**, trả **`HTTP 503`**.
   * *Với nhánh `maxB <= maxA` (`B != A`):* Gọi gRPC read-only `wallet-service.VerifyAvailableFunds(B, maxB)` để chặn user không đủ số dư khả dụng đẩy giá ảo.
     * Nếu `B` không đủ số dư khả dụng -> ghi `REJECTED`, nhả Lock, cache Idempotency `400`, trả **`HTTP 400`**.
     * Nếu timeout / lỗi mạng -> nhả Lock, xóa key Idempotency khỏi Redis, trả **`HTTP 503`** (không cần compensate vì không mutate ví).
6. **Step 2 — Atomic Commit & Anti-Sniping:** Khi gRPC thành công, trong 1 transaction trên `auction_db` (có `@Version` check):
   * Lưu bản ghi `bids` (bid của `B` và auto-bid phản hồi của `A` nếu có) và cập nhật `proxy_bids`.
   * Cập nhật `current_price`, `winner_id` của bảng `auctions`.
   * **Anti-Sniping:** Nếu `end_time - now < 15s` **và** `anti_snipe_count < max_anti_snipe_count` (`10`), cộng thêm `30s` vào `end_time`, tăng `anti_snipe_count`, và cập nhật score trong Redis ZSET `auction:schedule:end`.
   * Ghi `outbox_events`: `AUCTION_BID_ACCEPTED` (cho `realtime-gateway` và `ai-fraud-service`); nếu người dẫn đầu thay đổi (`B != previousLeaderId` và `previousLeaderId != null`), ghi thêm `WALLET_RELEASE_PREVIOUS` để `wallet-service` nhả toàn bộ `maxA` của `previousLeaderId` bất đồng bộ.
   * Cập nhật Saga sang `COMPLETED` (nếu có tạo Saga).
7. **Post-Commit Cache Sync & Release Lock:** Chỉ sau khi DB transaction commit hoàn tất (`TransactionSynchronizationManager.afterCompletion`): cập nhật Redis Hash `auction:meta:{auctionId}`, lưu response vào Redis Idempotency cache, rồi mới nhả khóa Redis.

### Luồng B: Thuật toán Proxy Bidding Nguyên tử (Atomic Auto-Bid & Upfront Full-Max)
Mọi lệnh đặt giá đều được quy về `maxAmount` (đặt thủ công xem như `maxAmount = bidAmount`). Khi User `B` đặt `maxB` vào phiên đang có User `A` dẫn đầu với mức giá trần bí mật `maxA` và bước giá `step`:

| Trường hợp | Người dẫn đầu mới | Mức giá hiển thị mới (`current_price`) | Trạng thái tiền ký quỹ (Upfront Full-Max Delta Hold) |
| :--- | :--- | :--- | :--- |
| **`B` là người đầu tiên** | `B` | `start_price` | Khóa toàn bộ `maxB` qua `HoldFunds(B, maxB)`. |
| **`B == A` & `maxB > maxA`** *(tự nâng trần)* | `A` | Giữ nguyên `current_price` | `HoldFunds(A, maxB)` — `wallet-service` chỉ khóa thêm phần chênh lệch `maxB - maxA`. |
| **`maxB > maxA`** (`B != A`) | `B` | `min(maxB, maxA + step)` | `HoldFunds(B, maxB)` khóa toàn bộ `maxB` của `B`; phát Outbox `WALLET_RELEASE_PREVIOUS` nhả toàn bộ `maxA` của `A`. |
| **`maxB == maxA`** (`B != A`) | `A` (ưu tiên đến trước) | `maxA` | Gọi `VerifyAvailableFunds(B, maxB)` (trả `400` nếu thiếu). `A` đã khóa đủ `maxA` nên không khóa thêm; `B` không bị khóa tiền. |
| **`maxB < maxA`** (`B != A`) | `A` | `min(maxA, maxB + step)` | Gọi `VerifyAvailableFunds(B, maxB)` (trả `400` nếu thiếu). `A` đã khóa đủ `maxA` nên không khóa thêm; `B` không bị khóa tiền. |

*Yêu cầu kỹ thuật:* Toàn bộ phép tính ra kết quả cuối cùng chạy trong **1 bước duy nhất** bên trong Distributed Lock, ghi lịch sử tối đa 2 dòng bid (bid của `B` và auto-bid phản hồi của `A`) nhưng tuyệt đối không tạo vòng lặp sự kiện qua Kafka.

### Luồng C: CQRS + Debezium CDC + Elasticsearch
Loại bỏ hoàn toàn lỗi *Dual-Write* (ghi DB thành công nhưng ghi Kafka/Elasticsearch thất bại):
* PostgreSQL bật cấu hình `wal_level = logical`.
* **Outbox Routing:** Debezium đọc bảng `outbox_events` ở `auction_db` và `wallet_db`, dùng `EventRouter SMT` đẩy thẳng payload vào đúng topic Kafka (`auction.events`, `wallet.commands`, `wallet.events`) với key là `aggregate_id` (đảm bảo đúng thứ tự xử lý trong partition).
* **Search Synchronization (Module nội bộ trong `ai-fraud-service`):** Debezium theo dõi trực tiếp bảng `auctions`. Khi phiên được duyệt/cập nhật giá, sự kiện CDC đẩy qua Kafka -> module Search Indexer trong `ai-fraud-service` tạo/cập nhật vector embedding (nếu text thay đổi) và upsert vào **Elasticsearch 8**.
* **Hybrid Search Query:** API tìm kiếm của Next.js truy vấn Elasticsearch kết hợp lọc cứng (`status`, `price range`, `category`) + full-text BM25 + vector `knn` (tính điểm bằng Reciprocal Rank Fusion - RRF).

### Luồng D: Pipeline Phát hiện Gian lận Thời gian thực (Kafka Streams + Profile DB + AI)
* **Đầu vào:** Stream sự kiện `auction.bid.placed` (chứa `auctionId`, `sellerId`, `bidderId`, `amount`, `ipAddress`, `deviceFingerprint`, `timestamp`), đồng thời consumer nền cập nhật hồ sơ dài hạn vào bảng `bidder_behavior_profiles` (`ai_fraud_db`).
* **Tầng 1 — Kafka Streams (Windowing độ trễ thấp) + Behavior Profile:**
  * *Rule 1 (Collision):* Trùng `ipAddress` hoặc `deviceFingerprint` giữa `bidderId` và `sellerId`.
  * *Rule 2 (Velocity/Shilling):* Cùng 1 `bidderId` đặt `> 5` lệnh liên tiếp trong cửa sổ 2 phút đẩy giá tăng `> 40%` nhưng lịch sử tỷ lệ thắng trên `bidder_behavior_profiles` `< 10%`.
  * *Rule 3 (Seller Affinity):* `> 75%` tổng số lượt bid lịch sử của user này trên `bidder_behavior_profiles` chỉ tập trung vào đúng 1 `sellerId`.
* **Tầng 2 — AI Risk Agent:** Khi vượt ngưỡng tầng 1, đẩy snapshot dữ liệu vào topic `fraud.suspect`. Spring AI gọi LLM phân tích mẫu hành vi, lưu kết quả vào bảng `fraud_alerts` (`ai_fraud_db`) kèm JSON có cấu trúc:
  ```json
  {
    "riskScore": 0,
    "flags": [],
    "explanation": "",
    "recommendedAction": "MONITOR | FREEZE_AUCTION"
  }
  ```
* **Hành động:** Nếu `riskScore >= 85`, `ai-fraud-service` bắn sự kiện `FREEZE_AUCTION` qua topic Kafka `fraud.commands` về `auction-service`, đồng thời bắn cảnh báo real-time lên **Admin War Room**. Khi nhận `FREEZE_AUCTION`, `auction-service` xin lock, lưu `remaining_duration_ms = max(0, end_time - now)`, chuyển trạng thái `FROZEN`, xóa khỏi Redis ZSET `auction:schedule:end` (`ZREM`) và cập nhật `auction:meta:{auctionId}`. Khi Admin bấm **Unfreeze**, hệ thống tính `end_time = now + remaining_duration_ms`, đưa lại về `ACTIVE` và `ZADD` lại vào Redis ZSET.

### Luồng E: Chốt phiên Tự động, Settlement & DLQ
1. Scheduler Worker trên các replica của `auction-service` chạy mỗi `500ms`, dùng lệnh Redis `ZRANGEBYSCORE auction:schedule:end 0 <currentTimestamp> LIMIT 0 50`.
2. Với mỗi phiên ứng viên: xin Distributed Lock `lock:auction:{auctionId}` -> **kiểm tra lại điều kiện `status == ACTIVE && end_time <= now` từ DB bên trong lock** (tránh trùng lặp giữa các replica HPA hoặc phiên vừa được gia hạn/freeze) -> chuyển trạng thái `ENDED`, ghi Outbox `AUCTION_SETTLE_INITIATED`, xóa khỏi ZSET (`ZREM`) và cập nhật `auction:meta:{auctionId}`.
3. `wallet-service` nhận `AUCTION_SETTLE_INITIATED` từ Kafka -> thực hiện bút toán kép **CAPTURE** đúng `final_price` từ `FROZEN` của người thắng sang `PLATFORM_ESCROW` (`AVAILABLE`), đồng thời **RELEASE** phần dư `(held_amount - final_price)` về ví `AVAILABLE` của người thắng (nếu `> 0`), cập nhật `auction_escrow_holds.status = 'CAPTURED'`, và phát sự kiện `AUCTION_FUNDS_CAPTURED` vào `outbox_events` (topic `wallet.events`). *(Khi đơn hàng hoàn tất giao nhận, hệ thống ghi bút toán `PAYOUT` 95% sang ví Seller và `FEE` 5% sang `PLATFORM_FEE`).*
4. `auction-service` lắng nghe topic `wallet.events`: nhận `AUCTION_FUNDS_CAPTURED` để chốt trạng thái phiên `ENDED -> SETTLED`, và nhận `WALLET_HOLD_COMPENSATED` để cập nhật `saga_transactions` từ `COMPENSATING -> COMPENSATED`.
5. **Dead Letter Queue (DLQ):** Mọi Kafka Consumer đều cấu hình Retry 3 lần (Exponential Backoff: `1s -> 5s -> 15s`). Nếu vẫn lỗi, bản tin rơi vào topic `*.DLT` -> DLQ Collector trong `ai-fraud-service` ghi vào bảng `dlq_messages` (`ai_fraud_db`) để Admin xử lý từ giao diện web.

---

## 4. Thiết kế Database (Database-per-Service)

*(Hệ thống sử dụng 4 logical databases PostgreSQL 16 riêng biệt: `identity_db`, `wallet_db`, `auction_db`, `ai_fraud_db`; trong đó `identity_db` lưu tài khoản, vai trò RBAC và trạng thái khóa).*

### 4.1. `wallet_db` (Tài chính — Chuẩn Bút toán Kép Bất biến)

```sql
-- Seed sẵn 3 ví hệ thống khi khởi tạo:
-- 1. SYSTEM_EXTERNAL_FUNDING (ví nguồn đối ứng nạp/rút bên ngoài)
-- 2. PLATFORM_ESCROW (ví trung gian giữ tiền chờ hoàn tất đơn)
-- 3. PLATFORM_FEE (ví doanh thu phí sàn 5%)
CREATE TABLE wallets (
    user_id UUID PRIMARY KEY,
    wallet_type VARCHAR(30) NOT NULL DEFAULT 'USER', -- USER, SYSTEM_EXTERNAL_FUNDING, PLATFORM_ESCROW, PLATFORM_FEE
    available_balance NUMERIC(19, 4) NOT NULL,
    frozen_balance NUMERIC(19, 4) NOT NULL CHECK (frozen_balance >= 0),
    version BIGINT NOT NULL DEFAULT 0, -- Optimistic Locking
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_wallet_available_non_negative
        CHECK (wallet_type = 'SYSTEM_EXTERNAL_FUNDING' OR available_balance >= 0)
);

-- Theo dõi số tiền đang khóa của từng user trên từng phiên (phục vụ Upfront Full-Max Delta Hold)
CREATE TABLE auction_escrow_holds (
    auction_id UUID NOT NULL,
    user_id UUID NOT NULL,
    held_amount NUMERIC(19, 4) NOT NULL CHECK (held_amount >= 0),
    status VARCHAR(20) NOT NULL, -- ACTIVE, RELEASED, CAPTURED
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (auction_id, user_id)
);

-- Sổ cái bất biến: CHỈ INSERT, KHÔNG UPDATE/DELETE
-- Mọi giao dịch (kể cả HOLD và RELEASE) đều ghi cặp DEBIT/CREDIT cân bằng theo tiểu khoản
CREATE TABLE ledger_entries (
    id UUID PRIMARY KEY,
    wallet_id UUID NOT NULL REFERENCES wallets(user_id),
    account_bucket VARCHAR(15) NOT NULL CHECK (account_bucket IN ('AVAILABLE', 'FROZEN')),
    entry_type VARCHAR(20) NOT NULL, -- DEPOSIT, WITHDRAW, HOLD, RELEASE, CAPTURE, FEE, PAYOUT
    direction VARCHAR(10) NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount NUMERIC(19, 4) NOT NULL CHECK (amount > 0),
    balance_after NUMERIC(19, 4) NOT NULL,
    reference_id UUID NOT NULL,      -- auction_id / order_id / deposit_id
    idempotency_key VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_ledger_idempotency
        UNIQUE (idempotency_key, wallet_id, account_bucket, entry_type, direction)
);
```

### 4.2. `auction_db` (Đấu giá & Saga)

```sql
CREATE TABLE auctions (
    id UUID PRIMARY KEY,
    seller_id UUID NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT NOT NULL,
    category VARCHAR(100) NOT NULL,
    image_urls JSONB NOT NULL,
    start_price NUMERIC(19, 4) NOT NULL,
    current_price NUMERIC(19, 4) NOT NULL,
    step_price NUMERIC(19, 4) NOT NULL,
    winner_id UUID,
    status VARCHAR(30) NOT NULL, -- DRAFT, PENDING_REVIEW, SCHEDULED, ACTIVE, FROZEN, ENDED, SETTLED
    start_time TIMESTAMPTZ NOT NULL,
    end_time TIMESTAMPTZ NOT NULL,
    remaining_duration_ms BIGINT, -- Lưu thời gian còn lại khi phiên bị FREEZE
    anti_snipe_count INT NOT NULL DEFAULT 0,
    max_anti_snipe_count INT NOT NULL DEFAULT 10,
    version BIGINT NOT NULL DEFAULT 0, -- Optimistic Locking
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE proxy_bids (
    auction_id UUID NOT NULL REFERENCES auctions(id),
    user_id UUID NOT NULL,
    max_amount NUMERIC(19, 4) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (auction_id, user_id)
);

CREATE TABLE bids (
    id UUID PRIMARY KEY,
    auction_id UUID NOT NULL REFERENCES auctions(id),
    bidder_id UUID NOT NULL,
    amount NUMERIC(19, 4) NOT NULL,
    is_auto_bid BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(20) NOT NULL, -- ACCEPTED, REJECTED, COMPENSATED
    ip_address VARCHAR(45),
    device_fingerprint VARCHAR(128),
    idempotency_key VARCHAR(100) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE saga_transactions (
    id UUID PRIMARY KEY,
    type VARCHAR(50) NOT NULL,       -- PLACE_BID_SAGA, SETTLEMENT_SAGA
    aggregate_id UUID NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(30) NOT NULL,     -- STARTED, COMPLETED, COMPENSATING, COMPENSATED, FAILED
    error_reason TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Bảng Outbox dùng chung cấu trúc cho cả auction_db và wallet_db (Debezium đọc bảng này)
CREATE TABLE outbox_events (
    id UUID PRIMARY KEY,
    aggregate_type VARCHAR(100) NOT NULL, -- VD: "auction.events", "wallet.events"
    aggregate_id VARCHAR(100) NOT NULL,   -- Kafka Partition Key
    event_type VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
```

### 4.3. `ai_fraud_db` (Hồ sơ Hành vi, Cảnh báo Gian lận & DLQ)

```sql
-- Hồ sơ hành vi dài hạn phục vụ Kafka Streams Rule 2–3 và Fraud Investigation Graph
CREATE TABLE bidder_behavior_profiles (
    bidder_id UUID PRIMARY KEY,
    total_bids BIGINT NOT NULL DEFAULT 0,
    won_auctions BIGINT NOT NULL DEFAULT 0,
    win_rate NUMERIC(5, 4) NOT NULL DEFAULT 0,
    seller_bid_counts JSONB NOT NULL DEFAULT '{}'::jsonb, -- Map { sellerId: bidCount }
    known_ips JSONB NOT NULL DEFAULT '[]'::jsonb,
    known_devices JSONB NOT NULL DEFAULT '[]'::jsonb,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Lưu kết quả phân tích của AI Risk Agent & liên kết đồ thị gian lận
CREATE TABLE fraud_alerts (
    id UUID PRIMARY KEY,
    auction_id UUID NOT NULL,
    seller_id UUID NOT NULL,
    suspect_bidder_id UUID NOT NULL,
    risk_score INT NOT NULL CHECK (risk_score BETWEEN 0 AND 100),
    flags JSONB NOT NULL,
    explanation TEXT NOT NULL,
    recommended_action VARCHAR(30) NOT NULL, -- MONITOR, FREEZE_AUCTION
    graph_snapshot JSONB NOT NULL,           -- Nodes/Edges Seller <-> Bidder <-> IP/Device
    status VARCHAR(20) NOT NULL DEFAULT 'OPEN', -- OPEN, RESOLVED, DISMISSED
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Gom mọi bản tin lỗi từ các topic *.DLT phục vụ Admin War Room
CREATE TABLE dlq_messages (
    id UUID PRIMARY KEY,
    original_topic VARCHAR(150) NOT NULL,
    dlt_topic VARCHAR(150) NOT NULL,
    partition_id INT NOT NULL,
    offset_id BIGINT NOT NULL,
    message_key VARCHAR(150),
    payload JSONB NOT NULL,
    exception_message TEXT,
    stack_trace TEXT,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING', -- PENDING, REPLAYED, COMPENSATED, IGNORED
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    resolved_at TIMESTAMPTZ
);
```

---

## 5. Đặc tả Frontend (Next.js App Router)

### 5.1. Buyer & Seller App
* **Khám phá & Tìm kiếm AI (SSR):** Thanh tìm kiếm ngôn ngữ tự nhiên (Hybrid Search qua Elasticsearch) kèm bộ lọc nhanh (danh mục, khoảng giá, sắp kết thúc).
* **Phòng Đấu Giá Live (High-Frequency Client Component):**
  * **Clock Synchronization:** Gọi `/api/v1/time` tính `serverOffset = serverTime - Date.now() - rtt/2` để đồng hồ đếm ngược chạy chính xác đến từng `100ms`, hiển thị hiệu ứng trực quan khi kích hoạt Anti-Sniping (`+30s`) hoặc tạm dừng khi phiên bị `FROZEN`.
  * **60 FPS Render Throttling:** Khi có 30–50 bid/giây đổ về qua WebSocket, không gọi `setState` trực tiếp cho từng tin nhắn. Đẩy dữ liệu vào `useRef` buffer và xả (flush) ra giao diện theo nhịp `requestAnimationFrame` hoặc mỗi `150ms`.
  * **Auto-Reconnect & Gap Recovery:** Khi rớt mạng, tự động kết nối lại STOMP với Exponential Backoff và gọi API `/auctions/{id}/snapshot` để đồng bộ lại toàn bộ lịch sử bid bị lỡ.
  * **Proxy Bid Control:** Chuyển đổi giữa đặt giá tay (1-click) và cài đặt giá trần tự động kèm ước tính chính xác số tiền `maxAmount` (hoặc phần delta) sẽ bị khóa trong ví.
* **Form Đăng bán hỗ trợ AI:** Kéo thả ảnh -> gọi API phân tích -> hiển thị Streaming/Skeleton trong lúc AI điền sẵn tiêu đề, mô tả, thẻ và biểu đồ so sánh giá chốt của 5 phiên tương đồng từ RAG.

### 5.2. Admin War Room (Trung tâm Điều hành)
* **Saga & DLQ Inspector:** Danh sách các giao dịch kẹt (`FAILED` / `COMPENSATING` từ `saga_transactions`) và tin nhắn trong `dlq_messages` (`ai_fraud_db`) kèm JSON payload chi tiết. Admin có 2 nút hành động trực tiếp: **Replay Event** (bắn lại vào original topic) hoặc **Force Compensate**.
* **Fraud Investigation Graph (React Flow):** Đọc dữ liệu từ `fraud_alerts` & `bidder_behavior_profiles`, vẽ sơ đồ nút kết nối trực quan giữa `Seller Node` <-> `Suspect Bidder Nodes` <-> `Shared IP / Device Nodes`, kèm bảng giải thích Risk Score từ AI Agent và nút **Unfreeze** (khôi phục `end_time` từ `remaining_duration_ms`) / **Ban Account**.
* **Live Observability Embed:** Nhúng trực tiếp panel Grafana (RPS, P95 Latency, Kafka Consumer Lag) ngay trong tab System Health của Admin.

---

## 6. Yêu cầu Phi chức năng, Kiểm thử & Proof of Work

1. **Distributed Tracing & Monitoring:**
   * Gắn OpenTelemetry Java Agent cho tất cả 6 service.
   * Ghi nhận Trace đầy đủ của 1 request Bid đi qua `Gateway -> Auction -> Wallet (gRPC) -> Debezium/Kafka -> Realtime` trên Grafana Tempo.
2. **Load Testing bằng k6 (2 kịch bản):**
   * *Kịch bản 1 (Sustained Load):* 200 VUs duyệt web, tìm kiếm Elasticsearch và đặt giá rải rác trên 50 phiên trong 5 phút.
   * *Kịch bản 2 (Last-10-Seconds Flash Crowd):* 500 VUs đồng thời bắn lệnh bid vào **duy nhất 1 phiên đấu giá** trong 15 giây cuối.
   * *KPI mục tiêu:*
     * **Tổng lưu lượng Flash Crowd (500 VUs / 1 phiên):** `P95 latency < 200ms` (nhờ Redis Fast-Path Rejection `HTTP 409`), tỷ lệ lỗi hệ thống (`5xx`) `0%`, đồng bộ WebSocket `< 300ms`.
     * **Nhóm Accepted Bids (qua full Distributed Lock + gRPC + Saga Commit):** Đo và báo cáo riêng throughput (`bids/s`) và `P95` latency thực tế của nhóm giao dịch hợp lệ qua full Saga.
3. **Chaos Engineering & Financial Reconciliation:**
   * Dùng **Toxiproxy** chèn độ trễ `2000ms` (gây timeout gRPC) hoặc tắt nóng container `wallet-service` ngay giữa lúc k6 đang chạy.
   * Sau khi bật lại và chờ Kafka xả hết hàng đợi, chạy **Reconciliation Script** tự động kiểm tra 3 bất biến tài chính (khớp 100% tuyệt đối):
     * Không có ví nào (trừ ví đối ứng `SYSTEM_EXTERNAL_FUNDING`) có `available_balance < 0`, và không có ví nào có `frozen_balance < 0`.
     * Với mọi ví: `SUM(CREDIT) - SUM(DEBIT)` trong `ledger_entries` khớp chính xác riêng theo từng `account_bucket` (`AVAILABLE` == `available_balance`, `FROZEN` == `frozen_balance`), đồng thời thỏa mãn bất biến toàn cục `SUM(ALL CREDIT) == SUM(ALL DEBIT)`.
     * Tổng `held_amount` của các bản ghi `auction_escrow_holds` có `status = 'ACTIVE'` bằng chính xác tổng `frozen_balance` toàn hệ thống.
4. **Triển khai Kubernetes (Local Cluster với Kind/k3s):**
   * Viết Helm Chart / K8s Manifests cho toàn bộ 6 microservices.
   * Cấu hình **HPA (Horizontal Pod Autoscaler)** cho `auction-service` (CPU > 60% tự động scale từ 1 lên 3 replicas).

---

## 7. Lộ trình Triển khai (7 Phases)

* **Phase 1 — Nền tảng & Hợp đồng giao tiếp:** Khởi tạo cấu trúc monorepo cho 6 microservices + frontend, dựng `docker-compose.infra.yml` (Postgres 4 DB tách biệt có bật logical replication, Redis, Kafka, MinIO), thiết kế file `.proto` cho gRPC (`HoldFunds`, `VerifyAvailableFunds`, `CancelHold`), dựng `api-gateway` và `identity-service`.
* **Phase 2 — Lõi Tài chính (`wallet-service`):** Khởi tạo `wallet_db` và seed 3 ví hệ thống; xây dựng Double-Entry Ledger theo tiểu khoản `AVAILABLE | FROZEN`, Upfront Full-Max Delta Hold, Composite Idempotency Key, gRPC server. Viết Integration Test (Testcontainers) bắn 100 luồng song song kiểm chứng không âm tiền và khớp sổ cái hai chiều.
* **Phase 3 — Lõi Đấu giá & Saga (`auction-service`):** Xây dựng Redis Fast-Path (`auction:meta:{auctionId}`), Distributed Lock (`waitTime: 400ms`) + Optimistic Locking, Proxy Bidding Engine, Anti-Sniping (`max_anti_snipe_count = 10`), trạng thái `FROZEN` (`remaining_duration_ms`), Hybrid Saga (gRPC + Outbox), Multi-replica Redis ZSET chốt phiên.
* **Phase 4 — Debezium CDC, Kafka & Realtime:** Cắm Debezium kết nối `auction_db` và `wallet_db` -> Kafka; hoàn tất luồng Kafka hai chiều (`wallet.events`, `fraud.commands` về `auction-service`); dựng `realtime-gateway` (WebSocket + Redis Pub/Sub); dựng module `search-indexer` & DLQ Collector bên trong `ai-fraud-service`.
* **Phase 5 — AI & Fraud Pipeline (`ai-fraud-service`):** Khởi tạo `ai_fraud_db` (`bidder_behavior_profiles`, `fraud_alerts`, `dlq_messages`); làm tính năng AI phân tích ảnh + RAG định giá với Spring AI & Elasticsearch kNN (kèm chế độ Mock/Deterministic cho Load Test); xây dựng Kafka Streams phát hiện Shill Bidding.
* **Phase 6 — Frontend Full-Featured (Next.js):** Hoàn thiện Live Auction Room (Clock sync, 60 FPS throttling, Auto-reconnect), AI Listing form, và Admin War Room (Saga/DLQ Inspector + React Flow Fraud Graph + Unfreeze/Ban).
* **Phase 7 — Observability, Chaos Test, K8s & Đóng gói CV:** Gắn OpenTelemetry + Grafana; chạy kịch bản k6 (200 VUs & 500 VUs Flash Crowd) + Toxiproxy + Reconciliation Script; đóng gói K8s/HPA cho 6 services; vẽ sơ đồ kiến trúc và viết `README.md` kèm số liệu benchmark thực tế.
