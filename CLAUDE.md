# CLAUDE.md — Omnichannel E-commerce (SRS-OMNI-ECOM-001)

> File bàn giao để tiếp tục công việc trong Claude Code. Đặt ở thư mục gốc dự án
> (`C:\Users\ADMIN\Desktop\Omnichannel_Ecommerce\CLAUDE.md`) để Claude Code tự đọc khi mở project.
> Cập nhật lần cuối: 09/11/2026.

---

## 1. Tổng quan dự án

- **Đề tài:** Hệ thống thương mại điện tử đa kênh (Web + Mobile qua một API Gateway) theo kiến trúc **microservices**. Đặc tả: SRS-OMNI-ECOM-001 v1.0, chuẩn IEEE 830.
- **Bối cảnh:** đồ án nhóm sinh viên, **chỉ có 4 tuần** (bắt đầu khoảng 26/10/2026). Ngôn ngữ giao tiếp: tiếng Việt.
- **Môi trường dev:** Windows, PowerShell, Docker Desktop (WSL2), IntelliJ IDEA.

### Phần được chấm nặng nhất (ưu tiên tuyệt đối)
1. **Chống oversell** khi tranh mua (UC-05: ≥100 request đồng thời mua SKU còn 1).
2. **Saga + hành động bù** cho luồng Đặt hàng → Giữ kho → Thanh toán → Xác nhận/Hủy.
3. **Transactional Outbox** + consumer **idempotent** (chịu at-least-once delivery).
4. **Webhook thanh toán là nguồn sự thật** (kiểm chữ ký, chống replay/trùng, đối chiếu số tiền).
5. **Notification chết không làm hỏng đặt hàng** (UC-07: tắt Notification → đặt hàng vẫn OK → bật lại gửi đúng 1 lần).
6. **Load test 500 rps / 15 phút** (k6).

### Ràng buộc bắt buộc của SRS
- CON-01: ≥ 4 microservice build/chạy độc lập. CON-02: database per service, cấm truy vấn chéo DB.
- CON-03: API công khai qua Gateway + HTTPS. CON-04: ≥ 1 luồng dùng message broker.
- CON-05: Saga cho đặt hàng–tồn kho–thanh toán. CON-06: Outbox. CON-09: không hard-code secret.
- Format lỗi thống nhất `{code, message, details?, correlationId}` (Phụ lục A/B), correlationId xuyên suốt, event envelope có `eventId, eventType, eventVersion, occurredAt, correlationId, producer, payload` (COM-07).
- SRS **bắt buộc có frontend** (UI-01..08, UI-ADM-01..04). Postman/k6 là công cụ test bổ sung.

---

## 2. Quyết định đã chốt

| Hạng mục | Quyết định |
|---|---|
| Backend | Java 21, **Spring Boot 4.0.9 + Spring Cloud 2025.1.4** (cặp ổn định; Spring Cloud cho Boot 4.1 — 2026.0 — mới có RC). Starter kiểu Boot 4: `spring-boot-starter-webmvc`, `spring-boot-starter-flyway`... **Jackson 3** (`tools.jackson.databind`, annotation vẫn `com.fasterxml.jackson.annotation`). Mọi module dùng version 0.1.0 của parent (jar: `<service>-0.1.0.jar`) |
| Build tool | **Maven** (monorepo multi-module, parent POM ở gốc) |
| Frontend | React + Vite (web responsive, không làm mobile native); Ant Design cho admin |
| Database | **PostgreSQL 16 cho tất cả** (1 container, 5 database riêng, 5 user riêng). Dùng **JSONB** thay MongoDB, **full-text search Postgres** thay Elasticsearch |
| Broker | **RabbitMQ** (topic exchange `ecommerce.events`, DLX `ecommerce.dlx`) |
| Cache/rate limit | Redis |
| Lưu ảnh | **MinIO** (DB chỉ lưu metadata + `storage_key` + `url`). Image chính thức `minio/minio`, `minio/mc` đã bị gỡ khỏi Docker Hub/quay.io → dùng fork cộng đồng `pgsty/minio:RELEASE.2026-08-04T00-00-00Z` (có sẵn `mc`, `minio-init` dùng lại image này) |
| Email | MailHog (SMTP giả, chỉ email; bỏ SMS/push) |
| Thanh toán | **Cổng thật đã chọn: VNPay sandbox** (chốt 08/11/2026; đã loại Stripe, đã cân nhắc ZaloPay). Làm `MockPaymentProvider` trước để code Saga, sau đó thêm `VnPayAdapter`; chọn bằng `PAYMENT_PROVIDER=MOCK|VNPAY`. Chi tiết ở mục 10 "Payment" |
| Gateway | Spring Cloud Gateway |
| Nghiệp vụ | 1 kho mặc định `MAIN`; giữ kho 15 phút; thuế + phí ship = 0; tiền VND lưu `BIGINT`; thời gian `TIMESTAMPTZ` UTC; khách được hủy khi PENDING/CONFIRMED |
| Cắt bỏ (ngoài phạm vi demo) | SMS/push, job đối soát provider, hoàn tiền một phần, Elasticsearch, MongoDB, mobile native, mục tiêu 1.000 rps, WCAG, export |

### Câu hỏi cần xác nhận với giảng viên (chưa hỏi)
- Thay MongoDB/Elasticsearch bằng PostgreSQL JSONB + full-text có được không?
- Web responsive thay mobile native có được không?
- Trang admin bắt buộc UI hay dùng Swagger/Postman là đủ?
- Demo bằng cổng Mock có được không, hay bắt buộc VNPay sandbox (SRS A-04 nói dùng sandbox thật)? → quyết định có phải làm `VnPayAdapter` trước demo không.

---

## 3. Kiến trúc

```
React (5173) ──HTTPS──► API Gateway (8080: JWT, rate limit, routing, correlationId) ◄──► Redis
                          │
     ┌──────────────┬─────┴────────┬──────────────────┬─────────────────┐
 Identity (8081) Catalog (8082) Order&Inventory (8083) Payment (8084) ◄── Webhook (Mock/VNPay)
 identity_db     catalog_db     order_db               payment_db
                 + MinIO        ▲ gRPC/REST → Catalog
     └──────────────┴──────────────┴─────── RabbitMQ (ecommerce.events) ─┘
                                                   │
                                        Notification (8085) → MailHog
                                        notification_db
```

- Order và Inventory **chung 1 service** → tạo đơn + giữ kho trong **cùng 1 transaction DB**. Saga chỉ cần cho đoạn liên quan Payment.
- Đồng bộ: Frontend → Gateway → service; Order → Catalog (lấy giá/trạng thái SKU).
- Bất đồng bộ (RabbitMQ):

| Queue | Routing key | Consumer |
|---|---|---|
| `payment.order-events` | `order.created`, `order.cancelled` | Payment |
| `order.payment-events` | `payment.succeeded`, `payment.failed`, `refund.completed` | Order |
| `notification.all-events` | `#` | Notification |

Mỗi queue có DLQ `<queue>.dlq` qua DLX. Chọn **một** cách khai báo topology: `definitions.json` hoặc `@Bean` trong `RabbitConfig` (chưa chốt — đề xuất `@Bean`).

### Luồng event
```
Order:OrderCreated       → Payment (tạo payment intent), Notification
Payment:PaymentSucceeded → Order (commit tồn, CONFIRMED), Notification
Payment:PaymentFailed    → Order (release reservation, CANCELLED), Notification
Order:OrderCancelled     → Payment (refund nếu đã trả), Notification
Payment:RefundCompleted  → Order, Notification
Identity:UserRegistered  → Notification (lưu customer_contacts + gửi email)
```

### 6 vai trò (RBAC)
`CUSTOMER(1)`, `CATALOG_STAFF(2)`, `INVENTORY_STAFF(3)`, `ORDER_STAFF(4)`, `FINANCE_STAFF(5)`, `ADMIN(6)`. Khách vãng lai = request không có JWT. Đăng ký tự gán CUSTOMER; chỉ ADMIN gán vai trò nhân viên (có audit). Một user có thể nhiều vai trò.

---

## 4. Cấu trúc thư mục mục tiêu

```
Omnichannel_Ecommerce/
├── CLAUDE.md
├── pom.xml                       ← parent POM (ĐÃ CÓ file)
├── .env / .env.example           ← backend (ĐÃ CÓ file)
├── .gitignore                    ← ĐÃ CÓ
├── docker-compose.infra.yml      ← hạ tầng (ĐÃ CÓ file)
├── docker-compose.yml            ← hạ tầng + 6 service (CHƯA làm, dùng khi demo)
├── sql/                          ← script SQL thử nghiệm (ĐÃ CÓ)
│   ├── 00_init_databases.sql
│   ├── setup_all.psql
│   └── <service>/V1__init.sql    (5 thư mục)
├── common-lib/                   ← ĐÃ CÓ
├── services/
│   ├── gateway/                  ← ĐÃ CÓ (bản tối thiểu, xem mục 10 bước 7)
│   ├── identity-service/         ← XONG
│   ├── catalog-service/          ← XONG
│   ├── order-inventory-service/  ← XONG
│   ├── payment-service/          ← XONG (Mock provider; VNPay chưa làm)
│   └── notification-service/     ← chỉ có khung
├── frontend/                     ← CHƯA tạo (sẽ có .env + .env.example riêng)
├── proto/catalog.proto           ← nếu dùng gRPC Order↔Catalog
├── tests/e2e/                    ← ĐÃ CÓ: test_order.mjs, test_saga.mjs, uc05.mjs (xem README trong đó)
├── tests/k6/  tests/postman/
├── docs/ (erd, sequence-saga, events.md, adr/)
└── .github/workflows/ci.yml
```

### Cấu trúc trong mỗi service (chia theo chức năng, không theo tầng)
```
services/order-inventory-service/src/main/java/com/omni/order/
├── OrderApplication.java
├── config/      (SecurityConfig, RabbitQueueConfig, ...)
├── cart/  inventory/  order/  saga/
├── messaging/   (listeners)
└── client/      (CatalogClient)
src/main/resources/application.yml
src/main/resources/db/migration/V1__init.sql
```
Package gốc: `com.omni.identity`, `com.omni.catalog`, `com.omni.order`, `com.omni.payment`, `com.omni.notification`.

### `common-lib` (chỉ hạ tầng kỹ thuật + hợp đồng event, KHÔNG chứa entity nghiệp vụ) — ĐÃ CÓ
Nạp vào service bằng **auto-configuration** (`META-INF/spring/...AutoConfiguration.imports`), service chỉ cần thêm dependency.
- `api/`: `ErrorCode` (interface, service tự tạo enum riêng), `CommonErrorCode`, `ErrorResponse`, `BusinessException`, `GlobalExceptionHandler`, `PageResponse`. (Không dùng wrapper ApiResponse — trả DTO trực tiếp.)
- `web/`: `CorrelationId` (MDC), `CorrelationIdFilter` (header `X-Correlation-Id`, chạy trước Security). Log in `[correlationId]` qua `logging.pattern.level`.
- `event/`: `EventEnvelope<T>` (record), `EventTypes`. `messaging/Messaging`: hằng exchange + `queueWithDlq(queue, routingKeys...)` trả `Declarables`. Auto-config khai báo `ecommerce.events`, `ecommerce.dlx` + `JacksonJsonMessageConverter`.
- `outbox/`: `OutboxService.append(...)` (JdbcTemplate, `Propagation.MANDATORY` — phải gọi trong transaction nghiệp vụ), `OutboxPublisher` (@Scheduled, `FOR UPDATE SKIP LOCKED`, publisher confirm, quá `maxAttempts` → FAILED). Bật bằng `omni.outbox.enabled=true` (identity, catalog, order, payment) + `spring.rabbitmq.publisher-confirm-type: correlated`.
- `inbox/IdempotentConsumer.runOnce(eventId, consumer, action)`: INSERT `processed_events` ON CONFLICT DO NOTHING + xử lý cùng transaction. Bật bằng `omni.inbox.enabled=true` (order, payment).
- Dùng JdbcTemplate (không JPA entity) để khỏi phải `@EntityScan` ở service.
- `security/` (auto-config khi service có `spring-boot-starter-security-oauth2-resource-server`): `JwtProperties` (`omni.jwt.*`, secret bắt buộc ≥32 byte), `JwtDecoder` HS256 + kiểm issuer, claim `roles` → `ROLE_*`, `OmniSecurity.applyDefaults(http)` (stateless, CSRF off, Bearer JWT, 401/403 JSON), `AuthUser.current()` (id/email/roles từ JWT), `Roles`, `SecurityExceptionAdvice`. `SecurityConfig` mỗi service chỉ còn khai báo quy tắc phân quyền.
- `ValidationMessages.properties`: thông báo validation tiếng Việt.
- **Jackson 3**: field `boolean` nguyên thủy trong request record mà client không gửi → 400 → dùng `Boolean`.
- `audit/AuditLogger` (JDBC, bật bằng `omni.audit.enabled=true` — identity/catalog/order/payment). `GlobalExceptionHandler` xử lý thêm: tham số sai kiểu/thiếu → 400 `VALIDATION_ERROR`, file quá lớn → 413 `PAYLOAD_TOO_LARGE`, `OptimisticLockingFailureException` → 409 `CONFLICT`.
- **Chưa có:** `idempotency/` (Idempotency-Key — làm cùng tạo đơn), set correlationId vào MDC khi nhận message ở listener. Notification không có bảng outbox/processed_events → dùng `notification_logs UNIQUE(event_id, channel)`.

---

## 5. Database (ĐÃ thiết kế + viết SQL + test trên PostgreSQL 16)

5 database, mỗi DB có user riêng (`REVOKE CONNECT ... FROM PUBLIC`):

| DB | User / mật khẩu dev | Bảng |
|---|---|---|
| identity_db | identity_user / identity_pw | users, roles, user_roles, refresh_tokens, one_time_tokens, addresses, audit_logs, outbox_events (8) |
| catalog_db | catalog_user / catalog_pw | categories, brands, products, skus, product_images, audit_logs, outbox_events (7) |
| order_db | order_user / order_pw | carts, cart_items, warehouses, stocks, orders, order_items, order_status_history, reservations, stock_movements, saga_instances, audit_logs, outbox_events, processed_events (13) |
| payment_db | payment_user / payment_pw | payments, payment_status_history, webhook_events, refunds, audit_logs, outbox_events, processed_events (7) |
| notification_db | notification_user / notification_pw | customer_contacts, notification_templates, notification_logs (3) |

Điểm quan trọng trong schema (đã test chạy đúng):
- `stocks`: `CHECK (reserved <= on_hand)`, cột `available` GENERATED. Giữ kho bằng `UPDATE stocks SET reserved = reserved + :q WHERE sku_id=? AND on_hand - reserved >= :q` (0 dòng → hết hàng).
- `reservations`: `UNIQUE(order_id, sku_id)`. `stock_movements`: unique `(type, reference_id)` cho RESERVE/RELEASE/COMMIT/RETURN → mỗi reservation chỉ commit/release 1 lần (BR-005).
- `orders`: `UNIQUE(customer_id, idempotency_key)` + `request_hash`; `CHECK grand_total = subtotal - discount + tax + ship`. `order_items`: snapshot, `CHECK line_total = unit_price*quantity`.
- `payments`: partial unique 1 PENDING + 1 đã thu / đơn; `refunded_amount <= amount`. `webhook_events`: `UNIQUE(provider, provider_event_id)`.
- `notification_logs`: `UNIQUE(event_id, channel)` chống gửi trùng.
- Trigger `forbid_modification()` chặn UPDATE/DELETE trên audit_logs, stock_movements, order_status_history, payment_status_history.
- Trigger chống chu trình cây danh mục. `products.search_vector` tsvector ('simple') + GIN.
- Trạng thái lưu `VARCHAR + CHECK` → JPA dùng `@Enumerated(EnumType.STRING)`. Cột GENERATED → `insertable=false, updatable=false`. `ddl-auto=validate`.
- Seed: 6 roles, admin `admin@omni.local` / `Admin@123` (BCrypt `$2b$10$...`), kho `MAIN`, 7 email templates.
- Không có FK xuyên service (customer_id, sku_id chỉ là UUID).

---

## 6. File đã tạo (đã gửi cho user)

| File | Trạng thái |
|---|---|
| `sql/00_init_databases.sql` | Xong, đã test. Mount vào `docker-entrypoint-initdb.d` trong compose |
| `sql/<service>/V1__init.sql` (5 file) | Xong, đã test. **Cần copy vào `services/<service>/src/main/resources/db/migration/`** |
| `sql/setup_all.psql` | Xong. Chỉ dùng để thử schema bằng psql, không dùng khi có Flyway |
| `.env`, `.env.example` (gốc) | Xong. JWT_SECRET đã sinh ngẫu nhiên; STRIPE_* đang là giá trị giả. **Cần thêm** `PAYMENT_PROVIDER=MOCK`, `MOCK_WEBHOOK_SECRET=...` |
| `frontend/.env`, `frontend/.env.example` | Xong (`VITE_API_BASE_URL=http://localhost:8080/api/v1`). Chờ tạo thư mục frontend |
| `docker-compose.infra.yml` | Xong, `docker compose config` hợp lệ. postgres, rabbitmq (3.13-management), redis, minio + minio-init (tạo bucket `product-images` public), mailhog. Project name `omni` |
| `pom.xml` (parent) + 5 `services/*/pom.xml` | Xong, XML hợp lệ, **chưa build thử được** (sandbox bị chặn Maven Central). Mỗi service: web, jpa, validation, actuator, amqp, postgresql, flyway-core + flyway-database-postgresql, springdoc 2.7.0, lombok, test. Security + oauth2-resource-server cho identity/catalog/order/payment; MinIO 8.5.14 cho catalog; mail cho notification. Dependency `common-lib` đã comment sẵn |

File cũ user có (`docker-compose.yml` dùng Zookeeper/Kafka của dự án pharmacy) → **không dùng**.

---

## 7. Trạng thái môi trường trên máy user (cập nhật 08/11/2026)

- Hạ tầng chạy bằng `docker-compose.infra.yml` (đã xóa container `docker run` cũ): 6 container OK, minio-init exited(0), bucket `product-images` đọc public.
- **Máy có PostgreSQL 18 cài trên Windows** (service `postgresql-x64-18`) chiếm cổng 5432 → Postgres của Docker map ra **host 5433** (`POSTGRES_HOST_PORT`). `application.yml` mặc định `POSTGRES_PORT:5433`; trong mạng Docker vẫn là `postgres:5432` (`.env` giữ `POSTGRES_PORT=5432`).
- 5 service build + chạy được, `/actuator/health` = UP, Flyway tạo đủ bảng (8/7/13/7/3), seed admin có.
- Git: đã commit theo từng phần (v0.1, common-lib, gateway, identity, catalog, ...). Repo chỉ ở máy, chưa có remote.
- Chạy service bằng jar cần env: `JWT_SECRET` (gateway, identity, catalog, order, payment), `MINIO_ROOT_USER` + `MINIO_ROOT_PASSWORD` (catalog). Lấy từ `.env`.

### Việc đầu tiên khi tiếp tục
```powershell
cd "C:\Users\ADMIN\Desktop\Omnichannel_Ecommerce"     # BẮT BUỘC: lệnh compose phải chạy trong thư mục dự án
docker compose -f docker-compose.infra.yml up -d
docker compose -f docker-compose.infra.yml ps  # tất cả healthy, minio-init exited(0)
```
**Quan trọng:** khi đã dùng Flyway thì KHÔNG chạy tay các file V1__init.sql nữa (Flyway sẽ lỗi "non-empty schema"). Compose chỉ chạy `00_init_databases.sql` để tạo DB rỗng.

---

## 8. Cấu hình `application.yml` (mẫu — mỗi service đổi 3 chỗ)

```yaml
server:
  port: ${ORDER_PORT:8083}
spring:
  application:
    name: order-inventory-service
  datasource:
    url: jdbc:postgresql://${POSTGRES_HOST:localhost}:${POSTGRES_PORT:5432}/${ORDER_DB_NAME:order_db}
    username: ${ORDER_DB_USER:order_user}
    password: ${ORDER_DB_PASSWORD:order_pw}
  jpa:
    hibernate:
      ddl-auto: validate
    open-in-view: false
    properties:
      hibernate.jdbc.time_zone: UTC
  flyway:
    enabled: true
  rabbitmq:
    host: ${RABBITMQ_HOST:localhost}
    port: ${RABBITMQ_PORT:5672}
    username: ${RABBITMQ_USER:omni}
    password: ${RABBITMQ_PASSWORD:omni_pw}
management:
  endpoints:
    web:
      exposure:
        include: health,info
```

| Service | name | port | Biến DB | Mặc định |
|---|---|---|---|---|
| identity | identity-service | IDENTITY_PORT:8081 | IDENTITY_DB_* | identity_db / identity_user / identity_pw |
| catalog | catalog-service | CATALOG_PORT:8082 | CATALOG_DB_* | catalog_db / catalog_user / catalog_pw |
| order-inventory | order-inventory-service | ORDER_PORT:8083 | ORDER_DB_* | order_db / order_user / order_pw |
| payment | payment-service | PAYMENT_PORT:8084 | PAYMENT_DB_* | payment_db / payment_user / payment_pw |
| notification | notification-service | NOTIFICATION_PORT:8085 | NOTIFICATION_DB_* | notification_db / notification_user / notification_pw |

Notification thêm `spring.mail.host: ${MAIL_HOST:localhost}`, `port: ${MAIL_PORT:1025}`.

Lưu ý: chạy từ IntelliJ **không nạp `.env`** (trong `.env` `POSTGRES_HOST=postgres` là tên trong Docker) → dùng mặc định `localhost`. Secret thật (VNPay…) dùng plugin EnvFile hoặc biến trong Run Configuration. **`JWT_SECRET` bắt buộc** cho gateway, identity, catalog, order, payment (thiếu → không khởi động được) — copy từ `.env` vào Run Configuration.

Tạm thời mỗi service có Security cần `SecurityConfig` permit `/actuator/health`, stateless, CSRF off; JWT bổ sung sau.

---

## 9. Bảng cổng

| Thành phần | Cổng |
|---|---|
| Frontend | 5173 |
| Gateway | 8080 |
| Identity / Catalog / Order / Payment / Notification | 8081 / 8082 / 8083 / 8084 / 8085 |
| PostgreSQL | **5433** trên host (5432 bị Postgres Windows chiếm), 5432 trong Docker (postgres / admin) |
| RabbitMQ | 5672, UI 15672 (omni / omni_pw) |
| Redis | 6379 |
| MinIO | 9000, console 9001 (minio / minio123) |
| MailHog | SMTP 1025, UI 8025 |

---

## 10. Kế hoạch & tiến độ

Kế hoạch 4 tuần (bắt đầu ~26/10/2026). **Hiện đang chậm**: theo lịch đã hết tuần 2 nhưng chưa có code service.

| Tuần | Mục tiêu | Trạng thái |
|---|---|---|
| 1 | Thiết kế, hạ tầng Docker, common-lib, khung 5 service + Gateway, bắt đầu Identity | Thiết kế + SQL + env + compose + pom + khung 5 service + common-lib + Gateway tối thiểu: xong |
| 2 | Identity, Catalog, giỏ hàng, giữ kho, FE cơ bản | **Identity** (08/11), **Catalog** (09/11), **giỏ hàng + giữ kho: xong**. FE: **chưa** |
| 3 | Tạo đơn (Idempotency-Key, snapshot, Outbox), Payment Mock + webhook, Saga, job hết hạn reservation, Notification, FE checkout | **Tạo đơn, Saga đầu-cuối Order↔Payment, job hết hạn, Payment Mock + webhook, hoàn tiền: xong** (09/11). Notification, FE: **chưa** |
| 4 | Hủy đơn + hoàn tiền, admin tối giản, unit test, k6 UC-05 + 500 rps, UC-07, tài liệu, demo | Chưa |

### Việc tiếp theo (theo thứ tự)
1. ~~Bật hạ tầng bằng compose~~ — xong.
2. ~~Tạo 5 project, mvnw ở gốc, đổi package `com.omni.<x>` + class `<X>Application`~~ — xong.
3. ~~`V1__init.sql`, `application.yml`, `SecurityConfig` tạm (identity/catalog/order/payment)~~ — xong.
4. ~~Chạy 5 service, health UP, Flyway OK~~ — xong. Build: `.\mvnw.cmd clean package -DskipTests`.
5. ~~`.gitignore`, `git init`, commit v0.1~~ — xong.
6. ~~Boot 4.0.9 + Spring Cloud 2025.1.4; `common-lib` (api/web/event/messaging/outbox/inbox)~~ — xong, đã chạy thử: lỗi 404 đúng format + correlationId, exchange có trên RabbitMQ, outbox của identity publish đúng envelope.
7. ~~Gateway tối thiểu~~ — xong, đã chạy thử. `services/gateway`, package `com.omni.gateway`, **Spring Cloud Gateway bản WebFlux** (`spring-cloud-starter-gateway-server-webflux`, cấu hình prefix `spring.cloud.gateway.server.webflux.*`), **không dùng common-lib**.
   - Routes trong `application.yml` (URL service đổi bằng `IDENTITY_URL`, `CATALOG_URL`, `ORDER_URL`, `PAYMENT_URL`): `/api/v1/auth|users → 8081`, `/catalog → 8082`, `/cart|orders|inventory → 8083`, `/payments|webhooks → 8084`. Timeout kết nối 2s, phản hồi 10s.
   - `web/CorrelationIdWebFilter`: gán/chuyển `X-Correlation-Id`, **xóa header `X-User-*` client gửi** (đã kiểm tra bằng server echo). `web/GatewayErrorHandler` + `ErrorResponseWriter`: lỗi tại Gateway theo format chung (404 không có route, 503 service chết, 504 timeout). Boot 4 không còn `ErrorWebExceptionHandler` ở package cũ → implement thẳng `WebExceptionHandler` với `@Order(-2)`.
   - `ratelimit/RateLimitWebFilter`: đếm cửa sổ cố định trên Redis theo IP; `POST /api/v1/auth/login` 10 lần/phút, còn lại 100 lần/giây (env `RATE_LIMIT_*`); 429 có `Retry-After`; Redis lỗi → cho qua.
   - CORS allowlist `CORS_ALLOWED_ORIGINS` (đã thử: 5173 được, origin lạ 403).
   - `security/JwtRelayWebFilter`: có Bearer → kiểm JWT (HS256, `JWT_SECRET`), sai → 401 JSON; đúng → gắn `X-User-Id`, `X-User-Roles` (chỉ để trace, service tự kiểm JWT) và rate limit theo user id. Không có token → cho qua (service quyết định).
   - **Còn thiếu:** HTTPS (keystore qua env), circuit breaker Resilience4j, đưa vào `docker-compose.yml`.
8. ~~Identity~~ — xong, đã chạy thử 21 kịch bản qua Gateway. Package: `auth/` (AuthController, AuthService, TokenService, RefreshToken), `user/` (User, UserController, UserService, UserRoleRepository JDBC), `address/`, `audit/AuditLogger` (JDBC), `IdentityErrorCode`.
   - API: `POST /api/v1/auth/register|login|refresh|logout`; `GET|PATCH /users/me`, `PUT /users/me/password`; `/users/me/addresses` (GET, POST, PUT /{id}, POST /{id}/default, DELETE /{id}); ADMIN: `GET /users?q&page&size`, `GET /users/{id}`, `PUT /users/{id}/roles`.
   - Access token JWT HS256 15 phút (claim sub, email, roles, iss, jti). Refresh token ngẫu nhiên 256 bit, DB lưu SHA-256, xoay vòng theo `family_id`; dùng lại token đã ROTATED → thu hồi cả family (`REFRESH_TOKEN_REUSED`). Hai request refresh cùng token song song → request sau bị coi là reuse (chấp nhận).
   - Sai mật khẩu 5 lần → khóa 15 phút (423 `ACCOUNT_LOCKED`). Email không tồn tại vẫn chạy BCrypt giả (chống dò email). Đổi mật khẩu → thu hồi mọi refresh token.
   - Đăng ký: email chuẩn hóa chữ thường, tự gán CUSTOMER, ghi outbox `user.registered` {userId, email, fullName, phone} + audit. Gán vai trò: ADMIN, audit trước/sau, không tự gỡ ADMIN của mình; vai trò mới có hiệu lực sau khi access token hết hạn/refresh.
   - **Chưa làm (cố ý):** xác minh email + quên mật khẩu (bảng `one_time_tokens` đã có) → đăng ký đặt luôn `ACTIVE`; admin khóa/mở tài khoản; Swagger.
9. ~~Catalog~~ — xong, đã chạy thử 29 kịch bản qua Gateway. Package: `category/`, `brand/`, `product/` (Product, Sku, ProductAdminService, ProductReader, ProductSearchRepository JDBC, SkuAttributes), `image/` (ImageService, StorageService MinIO), `web/` (CatalogPublicController, CatalogAdminController), `support/` (BaseEntity, Slugs, ActiveStatus), `CatalogErrorCode`.
   - Công khai (GET, không cần token): `/api/v1/catalog/categories` (cây ACTIVE), `/brands`, `/products?q&categoryId&brandId&minPrice&maxPrice&sort=RELEVANCE|NEWEST|PRICE_ASC|PRICE_DESC|NAME&page&size` (chỉ PUBLISHED có SKU ACTIVE; lọc danh mục gồm cả con), `/products/{id hoặc slug}`, **`/skus?ids=a,b` cho Order service** (giá, tên, thuộc tính, `sellable` = SKU ACTIVE + sản phẩm PUBLISHED, `maxOrderQty`, ảnh).
   - Quản trị `/api/v1/catalog/admin/**` (CATALOG_STAFF, ADMIN): danh mục/thương hiệu (tạo, sửa), sản phẩm (tạo DRAFT, sửa, `publish` — cần ≥1 SKU ACTIVE, `unpublish`, `archive`), `POST /products/{id}/skus`, `PATCH /skus/{id}` (đổi giá ghi audit `PRICE_CHANGED`), ảnh (`POST /products/{id}/images` multipart `file`, `/images/{id}/primary`, `DELETE /images/{id}`).
   - Tìm kiếm: `search_vector @@ plainto_tsquery('simple', q)` HOẶC `name ILIKE %q%` (bắt từ gõ dở). Chưa bỏ dấu tiếng Việt (gõ "ao" không ra "Áo") — có thể thêm extension `unaccent` sau.
   - Slug tự sinh từ tên tiếng Việt (`Đồ Gỗ` → `do-go`, trùng thì `-2`). Mã SKU tự viết hoa. `skus.attributes` JSONB map bằng `String` + `@ColumnTransformer(write="?::jsonb")` (tránh phụ thuộc bộ chuyển JSON của Hibernate).
   - Ảnh: kiểm magic bytes (JPEG/PNG/WebP, ≤5 MB), key do server sinh `products/{productId}/{uuid}.{ext}`; DB rollback → xóa file vừa upload; xóa ảnh → xóa file sau commit. URL công khai `MINIO_PUBLIC_URL/bucket/key`. Cần env `MINIO_ROOT_USER`, `MINIO_ROOT_PASSWORD`.
   - **`V2__seed_demo_data.sql`**: 6 danh mục, 2 thương hiệu, 5 sản phẩm PUBLISHED, 9 SKU với **UUID cố định** `d0000000-0000-0000-0000-0000000000xx`; SKU `d0000000-0000-0000-0000-000000000101` (`WATCH-FLASH-SALE`) dùng cho UC-05 → seed tồn kho trong order_db phải dùng đúng các UUID này.
   - **Bẫy khi test bằng curl trên Windows:** body có chữ tiếng Việt truyền qua `-d '...'` bị hỏng mã hóa → 400 `MALFORMED_REQUEST`; ghi body ra file UTF-8 rồi `--data-binary @file` (Postman không bị).
10. ~~Order & Inventory~~ — xong (09/11), chạy thử 30 kịch bản + UC-05 qua Gateway. Package: `inventory/` (StockRepository JDBC, ReservationRepository, InventoryService, InventoryController), `cart/` (CartRepository JDBC upsert, CartService, CartController), `client/CatalogClient` (RestClient, timeout 2s/3s, truyền correlationId), `order/` (Order, OrderItem, OrderCreator, PlaceOrderService, OrderLifecycleService, OrderQueryService, OrderEvents, ReservationExpiryJob, OrderController), `saga/SagaRepository`, `messaging/PaymentEventsListener`, `config/RabbitQueueConfig`, `OrderErrorCode`.
   - **Chống oversell:** giữ kho = 1 câu `UPDATE stocks SET reserved = reserved + q WHERE ... AND on_hand - reserved >= q RETURNING ...`; 0 dòng → `OUT_OF_STOCK` → rollback cả đơn. Khóa dòng theo thứ tự `sku_id` (tránh deadlock). **UC-05 đã đạt:** 100 tài khoản bắn đồng thời mua `WATCH-FLASH-SALE` (còn 1) → 1 × 201, 99 × 409 `OUT_OF_STOCK`, ~1,4 s; DB: on_hand 1, reserved 1, 1 reservation, 1 movement RESERVE. Script: `uc05.mjs` (nên chuyển vào `tests/` khi làm k6).
   - **Tạo đơn** (`POST /api/v1/orders`, header `Idempotency-Key` bắt buộc): gọi Catalog `/skus` NGOÀI transaction → 1 transaction: order + order_items snapshot (giá, tên, thuộc tính, ảnh) + giữ kho + `order_status_history` + `saga_instances` (STARTED/AWAITING_PAYMENT) + outbox `order.created` + xóa các dòng đó khỏi giỏ. Body: `items` (null = đặt cả giỏ; có = mua ngay), `shippingAddress` (FE lấy từ sổ địa chỉ Identity, Order lưu snapshot), `note`. Email liên hệ lấy từ JWT. Tổng tiền tính ở server; giảm giá/thuế/ship = 0. Mã đơn `ORD-yyyyMMdd-XXXXXX` (ngày giờ VN).
   - **Idempotency:** `request_hash` = SHA-256 nội dung đã chuẩn hóa. Cùng key + cùng nội dung → 200 + header `Idempotent-Replayed: true`, trả đơn cũ, không giữ kho lần 2; khác nội dung → 409 `IDEMPOTENCY_KEY_REUSED` (đã đổi mã này sang 409 trong common-lib). 5 request song song cùng key → đúng 1 đơn (unique `(customer_id, idempotency_key)` + đọc lại).
   - **Vòng đời** (`OrderLifecycleService`, mọi hàm khóa dòng đơn `FOR UPDATE`): khách hủy PENDING → nhả kho, saga COMPENSATED; khách hủy CONFIRMED → trả hàng về kho (RETURN), `paymentStatus=REFUND_PENDING`, `order.cancelled{refundRequired:true}`; SHIPPING/COMPLETED không hủy được. Nhân viên: `POST /orders/{id}/ship` (CONFIRMED→SHIPPING), `/complete` (SHIPPING→COMPLETED), `GET /orders/manage?status`.
   - **Job hết hạn** (`ReservationExpiryJob`, mặc định quét 30 s, `RESERVATION_TTL` mặc định 15m): đơn PENDING quá hạn → reservation EXPIRED, nhả kho, CANCELLED, `paymentStatus=EXPIRED`, outbox `order.cancelled`. `lockExpired` dùng SKIP LOCKED.
   - **Saga phía Order** — queue `order.payment-events` (+ DLQ), retry 3 lần rồi vào DLQ, idempotent qua `processed_events`: `payment.succeeded` → commit kho (on_hand & reserved cùng giảm), CONFIRMED, outbox `order.confirmed`, saga COMPLETED (số tiền lệch → saga `MANUAL_INTERVENTION`, không xác nhận); `payment.failed` → nhả kho, CANCELLED, saga COMPENSATED; tiền về khi đơn đã hủy → `order.cancelled{refundRequired:true}`; `refund.completed` → `paymentStatus=REFUNDED`. Đã thử bằng cách publish event giả qua RabbitMQ Management API, gửi trùng eventId → chỉ xử lý 1 lần.
   - **Hợp đồng event** (Payment phải theo): nhận `payment.succeeded {orderId, paymentId, amount}`, `payment.failed {orderId, paymentId, reason}`, `refund.completed {orderId, refundId, amount}`. Phát `order.created {orderId, orderCode, customerId, contactEmail, amount, currency, expiresAt, items[]}`, `order.confirmed {...}`, `order.cancelled {..., reason, refundRequired}`.
   - Giỏ hàng (`/api/v1/cart`, đăng nhập): `GET`, `PUT /items {skuId, quantity}` (đặt số lượng tuyệt đối, kiểm `sellable` + `maxOrderQty`), `DELETE /items/{skuId}`, `DELETE`. Không lưu giá — mỗi lần xem lấy giá + tồn mới, kèm `warning` từng dòng và `checkoutReady`. Tối đa 50 dòng.
   - Kho: `GET /api/v1/inventory/availability?skuIds=` công khai (chỉ trả `available`); INVENTORY_STAFF/ADMIN: `GET /inventory/stocks`, `POST /stocks/{skuId}/import {quantity, reason}`, `POST /stocks/{skuId}/adjust` (không cho on_hand < reserved), có ledger + audit.
   - `V2__seed_demo_stock.sql`: tồn kho MAIN cho 9 SKU seed (flash sale = 1, B2 = 1000 cho load test) + movement IMPORT.
   - Job hết hạn đã kiểm chứng (09/11): 5 đơn tự hủy 4–5 s sau hạn, reservation EXPIRED, kho trả về, saga COMPENSATED/RESERVATION_EXPIRED.
   - **Chưa làm:** gọi Payment `queryStatus` trước khi hủy đơn hết hạn (để khi có VNPay); trả `Retry-After`/hàng đợi khi Catalog chết (hiện trả 503).
11. ~~Payment (Mock)~~ — xong (09/11), Saga đầu-cuối 25/25 kịch bản (`tests/e2e/test_saga.mjs`), DLQ rỗng. Package: `payment/` (Payment, PaymentStatus, PaymentRepository, PaymentService, PaymentEvents, PaymentJournal JDBC, PaymentController), `refund/` (Refund, RefundRepository), `provider/` (PaymentProviderAdapter, MockPaymentProvider, MockGatewaySimulator, HmacSigner), `webhook/` (MockWebhookController, WebhookProcessor, WebhookEventRepository JDBC), `messaging/OrderEventsListener`, `config/` (SecurityConfig, RabbitQueueConfig), `PaymentErrorCode`. `V2__payment_customer_id.sql` thêm cột `payments.customer_id`.
   - **Luồng:** `order.created` (queue `payment.order-events` + DLQ, idempotent) → giao dịch PENDING (amount lấy từ event, không từ client) + `checkoutUrl` = `MOCK_CHECKOUT_URL?paymentId=...` (mặc định `http://localhost:5173/mock-pay`). Webhook SUCCEEDED → SUCCEEDED + outbox `payment.succeeded`; FAILED → FAILED + `payment.failed`. `order.cancelled{refundRequired:false}` → PENDING thành EXPIRED; `{refundRequired:true}` → hoàn tiền toàn bộ (refund `idempotency_key = "order-cancelled:" + eventId`, không hoàn 2 lần) → REFUNDED + `refund.completed`.
   - **Webhook** `POST /api/v1/webhooks/mock` (công khai, qua Gateway): (1) chữ ký `X-Mock-Signature` = HMAC-SHA256(body thô, `MOCK_WEBHOOK_SECRET`), so thời gian hằng số → sai 401; (2) `timestamp` (epoch giây, trong phần được ký) lệch > 5 phút → 400 `WEBHOOK_EXPIRED` (chống replay); (3) `webhook_events` UNIQUE(provider, eventId) → trùng trả 200 `DUPLICATE`; (4) số tiền ≠ giao dịch → 400 `AMOUNT_MISMATCH`, lưu webhook FAILED, không đổi trạng thái. Body `{eventId, paymentId, status: SUCCEEDED|FAILED, amount, timestamp, reason?}`. Ghi webhook + cập nhật payment + outbox trong 1 transaction.
   - **Webhook là nguồn sự thật:** SUCCEEDED đến khi giao dịch đã EXPIRED/FAILED (khách trả tiền sau khi đơn hủy) vẫn ghi nhận → Order thấy đơn đã hủy → `order.cancelled{refundRequired}` → Payment tự hoàn tiền. Đã test.
   - **Đổi so với thiết kế cũ:** FE KHÔNG giữ `MOCK_WEBHOOK_SECRET`. Trang `/mock-pay` gọi `POST /api/v1/payments/{id}/mock/success|fail` (chủ giao dịch, chỉ khi PENDING, chỉ khi `PAYMENT_PROVIDER=MOCK`) → `MockGatewaySimulator` tự ký rồi gọi HTTP vào webhook (`MOCK_WEBHOOK_URL`, mặc định `http://localhost:8084/api/v1/webhooks/mock`) sau ~1 s — đi đúng đường webhook thật.
   - API: `GET /api/v1/payments/orders/{orderId}` (giao dịch mới nhất của đơn; tạo bất đồng bộ nên ngay sau đặt hàng có thể 404 vài trăm ms → FE thử lại), `GET /payments/{id}` (kèm lịch sử trạng thái), `GET /payments?status` (FINANCE_STAFF/ADMIN). Khách chỉ xem giao dịch của mình (404 nếu không phải).
   - Cần env: `JWT_SECRET`, `MOCK_WEBHOOK_SECRET` (≥16 ký tự, không có mặc định). `omni.payment.ttl` dùng chung `RESERVATION_TTL`.
   - **Chưa làm:** `VnPayAdapter` + IPN `GET /api/v1/webhooks/vnpay` (thiết kế ở mục "Payment" bên dưới), `queryStatus`, hoàn tiền một phần / hoàn tiền tay cho FINANCE_STAFF, retry hoàn tiền khi provider lỗi (hiện để REFUND_PENDING + log).
12. Tiếp theo: **Notification** (nghe `#` trên `notification.all-events`, gửi email qua MailHog, chống gửi trùng bằng `notification_logs UNIQUE(event_id, channel)`, UC-07) → **Frontend** → k6 500 rps. Nếu cuối tuần 3 chưa xong → cắt admin.

### Payment (thiết kế đã thống nhất)
- Interface `PaymentProviderAdapter { createCheckout, verifyWebhookSignature, queryStatus, refund }`; chọn bằng `PAYMENT_PROVIDER=MOCK|VNPAY`.
- Mọi webhook xử lý giống nhau: kiểm chữ ký → dedupe `webhook_events` → đối chiếu số tiền → cập nhật payment → Outbox `payment.succeeded/failed`. Trang return URL chỉ để hiển thị, **không** đổi trạng thái.

**Mock** (ĐÃ LÀM — xem mục 10 bước 11):
- `checkoutUrl` → trang FE `/mock-pay?paymentId=...` có nút Thành công / Thất bại / Bỏ qua.
- Nút gọi `POST /api/v1/payments/{id}/mock/success|fail` → server tự ký và gửi webhook `POST /api/v1/webhooks/mock` (header `X-Mock-Signature` = HMAC-SHA256(body, `MOCK_WEBHOOK_SECRET`), body `{eventId, paymentId, status, amount, timestamp}`). Secret không xuống FE.

**VNPay sandbox** (API 2.1.0 — đối chiếu lại tài liệu VNPay khi code):
- **Đã đăng ký sandbox (08/11/2026), key đã điền vào `.env` và đã kiểm tra**: URL ký đúng → trang chọn phương thức thanh toán; ký sai → `Error.html?code=70`; `CreateDate` sai giờ (UTC thay vì GMT+7) → `code=15`.
- Đăng ký sandbox tại `https://sandbox.vnpayment.vn/devreg/` → nhận `vnp_TmnCode` + `vnp_HashSecret` qua email → điền `.env` (`VNPAY_TMN_CODE`, `VNPAY_HASH_SECRET`; `VNPAY_PAY_URL`, `VNPAY_API_URL`, `VNPAY_RETURN_URL` đã có).
- Tạo URL thanh toán: tham số `vnp_*` sắp xếp theo tên, URL-encode, ký HMAC-SHA512 bằng HashSecret → `vnp_SecureHash`. `vnp_Amount` = số tiền × 100. `vnp_TxnRef` = mã payment (duy nhất). `vnp_CreateDate`/`vnp_ExpireDate` dạng `yyyyMMddHHmmss` **giờ GMT+7** (hệ thống lưu UTC → phải đổi). Đặt hết hạn = 15 phút cho khớp giữ kho.
- **IPN** (nguồn sự thật): `GET /api/v1/webhooks/vnpay?vnp_...`. IPN URL **khai báo trong trang quản trị merchant sandbox**, không truyền theo request. Cần URL công khai → cloudflared/ngrok trỏ vào Gateway. Bỏ `vnp_SecureHash`/`vnp_SecureHashType` khỏi tham số trước khi ký lại để so sánh. Dedupe theo `vnp_TransactionNo`. `vnp_ResponseCode`/`vnp_TransactionStatus` = `00` → thành công, khác → thất bại.
- Phản hồi IPN dạng `{"RspCode":"00","Message":"Confirm Success"}`; các mã lỗi thường dùng: `01` không thấy đơn, `02` đơn đã xác nhận (trùng), `04` sai số tiền, `97` sai chữ ký, `99` lỗi khác.
- Khách đóng trang/không thanh toán thì có thể không có IPN → job hết hạn reservation gọi `queryStatus` (API `querydr`) trước khi hủy đơn.
- Hoàn tiền: API `refund` (cùng `VNPAY_API_URL`) — **chưa chắc sandbox hỗ trợ đầy đủ**, thử sớm; không được thì hoàn tiền giữ ở Mock.
- Thẻ test: dùng thẻ ngân hàng NCB test do VNPay công bố trong email/tài liệu sandbox.

---

## 11. Lưu ý / bẫy đã gặp

- Tải nhiều file cùng tên (`V1__init.sql`) bị trình duyệt đổi thành `_1, _2...` → dòng 2 của mỗi file SQL ghi tên service để nhận diện.
- File `.env` tải về có thể bị đổi tên thành `env`/`.env.txt` → bật "File name extensions" và đổi lại.
- Đường dẫn dự án không dấu cách, không tiếng Việt có dấu, tránh OneDrive.
- 6 service Spring Boot + hạ tầng cần ~16 GB RAM; máy yếu đặt `-Xmx256m`.
- `frontend/.env` chỉ chứa biến công khai (`VITE_`), không đặt secret.
- `sql/00_init_databases.sql` hard-code mật khẩu dev (chấp nhận cho đồ án; nếu cần chuẩn CON-09 hơn thì đổi thành script shell đọc env).
- Không tạo container bằng `docker run` nữa, chỉ dùng compose (tránh trùng tên/cổng).
- Chạy `docker compose -f docker-compose.infra.yml ...` ở `C:\Users\ADMIN` sẽ lỗi "cannot find the file" → phải `cd` vào thư mục dự án.
- Lỗi `password authentication failed for user "xxx_user"` = đang nối nhầm vào Postgres Windows ở 5432 → kiểm tra cổng 5433.
- Initializr sinh POM có `flyway-database-postgresql` bị trùng (đã xóa) và `application.yml` có thể dính ký tự TAB (YAML cấm TAB).
