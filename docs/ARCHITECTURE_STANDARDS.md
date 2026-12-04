# QUY CHUẨN KIẾN TRÚC & KỸ THUẬT CODE: BIDVAULT ENTERPRISE

Tài liệu này quy chuẩn hóa cấu trúc mã nguồn, xử lý lỗi tập trung, đa ngôn ngữ (i18n bằng YAML), chiến lược mapping DTO và ngưỡng áp dụng Design Patterns cho toàn bộ 6 microservices + frontend của **BidVault** (bổ trợ trực tiếp cho [SPEC.md](file:///d:/BIDVAULT/docs/SPEC.md)).

---

## 1. Cấu trúc Thư mục & Package (Package Structure)

### 1.1. Dùng như nào?
* **Service đơn nhiệm** (`identity-service`, `api-gateway`, `realtime-gateway`): tách package theo tầng rõ ràng, **không** gộp chung DTO, Controller và ExceptionHandler vào một thư mục `web/`:
  ```text
  com.bidvault.<service>
  ├── config/          # Security, Redis, i18n, gRPC / Kafka configuration
  ├── controller/      # REST / WebSocket controllers (chỉ nhận request, validate & gọi service)
  ├── exception/       # <Domain>ErrorCode enum & GlobalExceptionHandler
  ├── filter/          # (Riêng api-gateway) WebFilter / GlobalFilter
  ├── model/
  │   ├── entity/      # JPA @Entity & domain enums (UserStatus...)
  │   └── dto/         # Java record Request / Response DTOs
  ├── repository/      # Spring Data JPA / Redis repositories
  └── service/         # Business logic & transaction boundaries
  ```
* **Service đa nghiệp vụ** (`auction-service`, `wallet-service`, `ai-fraud-service`): áp dụng **Hybrid Package-by-Feature** — chia theo miền nghiệp vụ trước, rồi mới chia `controller/`, `model/`, `repository/`, `service/` bên trong từng feature (ví dụ trong `ai-fraud-service`: `pricing/`, `fraud/`, `search/`, `dlq/`, cùng `config/` và `exception/` dùng chung ở root service).

### 1.2. Tại sao dùng?
* Tách `controller/` khỏi `model/dto/` và `model/entity/` giúp ngăn việc trả trực tiếp JPA `@Entity` ra REST response (tránh rò rỉ `passwordHash`, lazy-loading `Open-Session-In-View`, hoặc vòng lặp JSON).
* Tất cả 6 microservices có cấu trúc đồng nhất để đọc hiểu và mở rộng nhanh qua các Phase 2–7.

### 1.3. Phản biện & Lưu ý ranh giới
* **Không ép Package-by-Layer phẳng ở service phức tạp:** Với `ai-fraud-service` (gồm 4 mảng độc lập: AI Pricing RAG, Kafka Streams Fraud, Search Indexer và DLQ Collector) hoặc `auction-service` (Auction CRUD, Proxy Engine, Saga, Scheduler, Outbox), nếu nhét 30 class vào 4 thư mục phẳng `controller/model/service/config` sẽ làm các module không liên quan bị trộn lẫn và buộc mọi class phải `public`.

---

## 2. Xử lý Ngoại lệ Tập trung & Hệ thống Mã lỗi (`GlobalExceptionHandler`)

### 2.1. Thành phần cốt lõi trong `libs/common-web`
* [`ErrorDescriptor`](file:///d:/BIDVAULT/libs/common-web/src/main/java/com/bidvault/common/web/exception/ErrorDescriptor.java): interface chuẩn cho mọi mã lỗi: `code()`, `httpStatus()`, `messageKey()`, `defaultMessage()`.
* [`CommonErrorCode`](file:///d:/BIDVAULT/libs/common-web/src/main/java/com/bidvault/common/web/exception/CommonErrorCode.java): các mã lỗi nền tảng dùng chung toàn hệ thống (`SYS_*` và `AUTH_001` / `AUTH_007`).
* [`BidVaultException`](file:///d:/BIDVAULT/libs/common-web/src/main/java/com/bidvault/common/web/exception/BidVaultException.java): exception nghiệp vụ duy nhất của toàn hệ thống, mang `ErrorDescriptor` và `Object... args` phục vụ i18n.
* [`ApiErrorResponse`](file:///d:/BIDVAULT/libs/common-web/src/main/java/com/bidvault/common/web/model/ApiErrorResponse.java): JSON payload chuẩn trả ra cho mọi REST API (`timestamp`, `status`, `errorCode`, `message`, `path`, `correlationId`).
* [`BaseGlobalExceptionHandler`](file:///d:/BIDVAULT/libs/common-web/src/main/java/com/bidvault/common/web/exception/BaseGlobalExceptionHandler.java): lớp cha cho Servlet MVC services (`@RestControllerAdvice`), tự động bắt `BidVaultException`, `MethodArgumentNotValidException` (`SYS_001`), `MissingRequestHeaderException` (`AUTH_001` cho `X-Device-Fingerprint`) và fallback `Exception` (`SYS_002` — nhưng **rethrow** các exception của Spring Security để không nuốt `401`/`403`).

### 2.2. Quy ước Prefix & Bảng Mã lỗi hiện tại
Mỗi microservice định nghĩa enum `<Domain>ErrorCode implements ErrorDescriptor` riêng với prefix cố định:
* `SYS_xxx`: Hệ thống & Gateway chung
* `AUTH_xxx`: Xác thực, phân quyền & thiết bị (`identity-service` + Gateway)
* `WAL_xxx`: Ví ký quỹ & sổ cái (`wallet-service` — Phase 2)
* `AUC_xxx`: Đấu giá, Proxy Bid & Saga (`auction-service` — Phase 3)
* `AI_xxx`: AI Listing, Fraud & DLQ (`ai-fraud-service` — Phase 4–5)

| Mã lỗi | HTTP | Message Key (YAML) | Ý nghĩa |
| :--- | :--- | :--- | :--- |
| `SYS_001` | `400` | `error.sys.validation` | Dữ liệu đầu vào không hợp lệ (`@Valid`, thiếu header) |
| `SYS_002` | `500` | `error.sys.internal` | Lỗi hệ thống nội bộ không mong muốn |
| `SYS_003` | `401` | `error.sys.unauthorized` | Chưa xác thực hoặc JWT không hợp lệ |
| `SYS_004` | `403` | `error.sys.forbidden` | Không đủ quyền RBAC cho tài nguyên |
| `SYS_005` | `429` | `error.sys.rate_limit` | Vượt ngưỡng Rate Limit |
| `AUTH_001` | `400` | `error.auth.missing_fingerprint` | Thiếu hoặc sai định dạng `X-Device-Fingerprint` |
| `AUTH_002` | `403` | `error.auth.admin_registration_forbidden` | Cấm tự đăng ký vai trò `ADMIN` |
| `AUTH_003` | `409` | `error.auth.email_exists` | Email đã tồn tại |
| `AUTH_004` | `401` | `error.auth.invalid_credentials` | Sai email hoặc mật khẩu |
| `AUTH_005` | `403` | `error.auth.account_locked` | Tài khoản đang bị khóa (`LOCKED`) |
| `AUTH_006` | `403` | `error.auth.account_banned` | Tài khoản đã bị cấm (`BANNED`) |
| `AUTH_007` | `403` | `error.auth.account_blocked` | Tài khoản bị chặn tức thì trên Redis |
| `AUTH_008` | `401` | `error.auth.invalid_refresh_token` | Refresh token không hợp lệ hoặc hết hạn |
| `AUTH_009` | `401` | `error.auth.refresh_token_reused` | Phát hiện reuse refresh token -> thu hồi cả family |
| `AUTH_010` | `401` | `error.auth.device_mismatch` | `X-Device-Fingerprint` khi refresh không khớp thiết bị login |
| `AUTH_011` | `404` | `error.auth.user_not_found` | Không tìm thấy người dùng |

### 2.3. Dùng như nào?
1. Trong service nghiệp vụ, ném `throw new BidVaultException(IdentityErrorCode.EMAIL_ALREADY_EXISTS);` (không tạo class Exception riêng lẻ cho từng lỗi).
2. Ở Servlet MVC service (`identity-service`, `wallet-service`, `auction-service`, `ai-fraud-service`), tạo `@RestControllerAdvice` kế thừa `BaseGlobalExceptionHandler`.
3. Ở Reactive WebFlux (`api-gateway`), các filter trả `Mono.error(new BidVaultException(...))`; lớp [`GatewayExceptionHandler`](file:///d:/BIDVAULT/services/api-gateway/src/main/java/com/bidvault/gateway/exception/GatewayExceptionHandler.java) (`ErrorWebExceptionHandler` `@Order(-2)`) bắt tập trung và render `ApiErrorResponse` thống nhất (bao gồm cả `401`/`403` từ Spring Security).

### 2.4. Phản biện & Ranh giới quan trọng
* **Không dùng 1 Enum khổng lồ trong `common-web`:** Đặt toàn bộ mã lỗi `WAL_*`, `AUC_*`, `AI_*` vào `common-web` sẽ biến `common-web` thành điểm nghẽn coupling (sửa 1 lỗi AI phải rebuild cả 6 services). Chỉ dùng interface `ErrorDescriptor` ở `common-web`, còn từng service tự giữ `<Domain>ErrorCode`.
* **Tách ranh giới Servlet MVC vs Reactive WebFlux:** Trong `libs/common-web/pom.xml`, `spring-context`, `spring-web`, `jakarta.servlet-api` và `jakarta.validation-api` phải để `<optional>true</optional>`, tuyệt đối không kéo `spring-boot-starter-web` / Tomcat vào classpath `api-gateway` (sẽ làm Spring Cloud Gateway crash khi khởi động).
* **`GlobalExceptionHandler` không thay thế gRPC & Kafka Error Handling:**
  * Giao tiếp sync nội bộ (`auction-service` <-> `wallet-service`) dùng **gRPC** (`HoldStatus` trong Protobuf hoặc `@GrpcAdvice` ở Phase 2).
  * Giao tiếp async qua **Kafka** dùng `DefaultErrorHandler` Retry + đẩy sang `*.DLT` -> lưu `dlq_messages`.

---

## 3. Đa ngôn ngữ i18n bằng YAML (`.yml`)

### 3.1. Dùng như nào?
* Mặc định Spring `ResourceBundleMessageSource` **chỉ đọc `.properties` và `.xml`**, không đọc `.yml`. Do đó `common-web` cung cấp [`YamlMessageSource`](file:///d:/BIDVAULT/libs/common-web/src/main/java/com/bidvault/common/web/i18n/YamlMessageSource.java) (dùng `YamlPropertiesFactoryBean` + `snakeyaml` sẵn có của Spring Boot) và [`ErrorMessageResolver`](file:///d:/BIDVAULT/libs/common-web/src/main/java/com/bidvault/common/web/i18n/ErrorMessageResolver.java).
* Mỗi service khai báo cấu hình bean `MessageSource` trong `config/I18nConfig.java`:
  ```java
  @Bean
  public MessageSource messageSource() {
      return new YamlMessageSource("messages", "common-messages");
  }
  ```
* Tạo file YAML trực tiếp theo UTF-8 không cần escape `\uXXXX`:
  * Dùng chung toàn hệ thống: `libs/common-web/src/main/resources/common-messages.yml` (mặc định EN) và `common-messages_vi.yml`.
  * Riêng từng service: `services/<service>/src/main/resources/messages.yml` và `messages_vi.yml`.
  * Muốn thêm ngôn ngữ mới (VD: tiếng Nhật): chỉ cần thêm `common-messages_ja.yml` / `messages_ja.yml`, không phải sửa code Java.
* Client gửi header `Accept-Language: vi` (hoặc `vi-VN`, `en`) để nhận thông điệp tương ứng.

### 3.2. Tại sao dùng `.yml`?
* Gõ tiếng Việt UTF-8 trực tiếp, sạch sẽ và dễ review diff trên Git hơn `.properties` truyền thống (tránh chuỗi `\u0111\u0103ng`).
* Cấu trúc cây YAML phân nhóm `error.auth.*`, `error.sys.*` gọn, không lặp lại prefix dài.

### 3.3. Phản biện — Những thứ TUYỆT ĐỐI KHÔNG i18n
* **`errorCode`, Enum, Log hệ thống, Trace OpenTelemetry, và Kafka Events:** Phải cố định bằng ASCII/tiếng Anh. Nếu dịch log hoặc Kafka event theo ngôn ngữ request, Admin War Room, Kafka Streams và Elasticsearch sẽ hỏng hoàn toàn.
* **Không lạm dụng ở đường nóng (Hot-Path `/bids`):** Frontend Next.js (Phase 6) nên ưu tiên map UI theo `errorCode` (`next-intl` hoặc từ điển JSON `vi`/`en`), còn Backend chỉ resolve i18n ở tầng Exception Handler khi phát sinh lỗi trả về HTTP client.

---

## 4. Chiến lược Mapping (`MapStruct` vs Java `record`)

### 4.1. Dùng như nào?
* **Dùng MapStruct** (từ Phase 3 trở đi): cho các DTO lớn nhiều trường hoặc có cấu trúc lồng nhau (`AuctionDetailResponse`, `CreateAuctionRequest`, document mapping của Elasticsearch / AI).
* **Dùng Java `record` + static factory / helper** (như Phase 1 `UserProfileResponse`): cho DTO gọn 2–6 trường.

### 4.2. Phản biện
* **Không ép dùng MapStruct ở DTO nhỏ:** Thêm `mapstruct-processor` + `lombok-mapstruct-binding` chỉ để map 5–6 field làm nặng cấu hình build và dễ phát sinh lỗi thứ tự annotation processor khi chạy **OpenJDK 25 + Lombok**.
* **Cấm đưa logic tài chính vào MapStruct:** Các phép tính `BigDecimal` (`scale(4, HALF_UP)`), chuyển đổi `AVAILABLE`/`FROZEN` hoặc ghép cặp `DEBIT`/`CREDIT` ở `wallet-service` phải viết bằng code Java tường minh có unit test kiểm soát.

---

## 5. Design Patterns (`Strategy`, `Factory`, `Template`)

### 5.1. Nơi nên áp dụng chuẩn chỉ trong BidVault
Chỉ tạo `Interface + Strategy / Factory` khi tồn tại **từ 2 biến thể hành vi thực sự khác nhau tại runtime (Rule of Three)**:
1. **`ai-fraud-service` (Phase 5):** `FraudRuleStrategy` (`CollisionRule`, `VelocityShillingRule`, `SellerAffinityRule`) và `AiAnalyzerStrategy` (chuyển đổi sạch giữa `SpringAiClient` thật và `MockDeterministicClient` khi chạy load test `k6`).
2. **`wallet-service` (Phase 2):** Bảng/Template sinh cặp bút toán kép (`DEPOSIT`, `HOLD`, `RELEASE`, `CAPTURE`, `PAYOUT`, `FEE`) để đảm bảo 100% giao dịch cân bằng `DEBIT` = `CREDIT`.
3. **`auction-service` (Phase 3–4):** Saga / Compensation dispatcher theo loại Saga (`PLACE_BID_SAGA`, `SETTLEMENT_SAGA`).

### 5.2. Phản biện — Chống "Patternitis"
* **Cấm tạo `Interface + Impl + Factory` khi chỉ có 1 cài đặt:** Ví dụ `AuthService` hoặc `UserRepository` chỉ có 1 luồng chạy thật — đẻ thêm `IAuthService` + `AuthServiceImpl` + `AuthServiceFactory` là code thừa.
* **Không xé vụn thuật toán nguyên tử:** Thuật toán **Proxy Bidding** (Luồng B trong [SPEC.md](file:///d:/BIDVAULT/docs/SPEC.md#L108-L118)) là một hàm tính toán chặt chẽ ~40 dòng. Hãy giữ nguyên trong 1 class thuần (`ProxyBiddingCalculator`) thay vì chia thành 5 Strategy class rời rạc làm khó kiểm chứng tính đúng đắn.

---

## 6. Những quy tắc bắt buộc khác cho Phase 2–7

1. **Bảo vệ Trust Boundaries:** Mọi downstream service chỉ đọc danh tính từ header `X-User-Id` và `X-User-Role` đã được `api-gateway` làm sạch (strip header giả mạo từ client trước khi bơm từ JWT); mọi mutation API bắt buộc có `X-Device-Fingerprint` và (với `/bids` / `/wallets`) `Idempotency-Key`.
2. **Bất biến Tài chính (`wallet-service` & `auction-service`):** Mọi số tiền dùng `BigDecimal` + `NUMERIC(19, 4)`, tuyệt đối không dùng `double`/`float`; mọi cập nhật số dư và phiên đấu giá phải kết hợp `@Version` Optimistic Locking.
3. **TDD (`RED -> GREEN`):** Mọi logic nghiệp vụ mới (tính toán ví, bút toán kép, proxy bidding, fast-path validation, fraud rules) phải có test chạy fail trước khi viết code xử lý thật.
4. **Cấu hình & Bộ nhớ Local:** Giữ nguyên các service nặng ở Profile Docker riêng và đặt `-Xmx` hợp lý khi mở thêm Kafka Connect (Debezium), Elasticsearch và Grafana Stack ở Phase 4–7.
