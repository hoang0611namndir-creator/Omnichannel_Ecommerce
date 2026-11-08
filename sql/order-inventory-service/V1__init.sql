-- =====================================================================
-- order_db  |  order-inventory-service/src/main/resources/db/migration/V1__init.sql
-- Giỏ hàng, tồn kho, giữ kho, đơn hàng, Saga
-- Lưu ý: customer_id, sku_id là ID của service khác -> KHÔNG có foreign key (DR-002)
-- =====================================================================

CREATE OR REPLACE FUNCTION forbid_modification() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Table % is append-only', TG_TABLE_NAME;
END;
$$;

-- =========================== GIỎ HÀNG ===============================

CREATE TABLE carts (
    id           UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id  UUID        NOT NULL UNIQUE,               -- 1 giỏ/khách, dùng chung Web + Mobile
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE cart_items (
    id          UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    cart_id     UUID        NOT NULL REFERENCES carts (id) ON DELETE CASCADE,
    sku_id      UUID        NOT NULL,                       -- không lưu giá: lấy lại từ Catalog
    quantity    INT         NOT NULL,
    added_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_cart_items_qty CHECK (quantity > 0),
    CONSTRAINT ux_cart_items_sku UNIQUE (cart_id, sku_id)
);

-- =========================== TỒN KHO ================================

CREATE TABLE warehouses (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    code        VARCHAR(30)  NOT NULL UNIQUE,
    name        VARCHAR(150) NOT NULL,
    is_default  BOOLEAN      NOT NULL DEFAULT false,
    status      VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_warehouses_status CHECK (status IN ('ACTIVE','INACTIVE'))
);
CREATE UNIQUE INDEX ux_warehouses_default ON warehouses (is_default) WHERE is_default;

-- FR-INV-002, BR-004: available = on_hand - reserved, không bao giờ âm
CREATE TABLE stocks (
    warehouse_id  UUID        NOT NULL REFERENCES warehouses (id),
    sku_id        UUID        NOT NULL,
    on_hand       INT         NOT NULL DEFAULT 0,
    reserved      INT         NOT NULL DEFAULT 0,
    available     INT GENERATED ALWAYS AS (on_hand - reserved) STORED,
    version       BIGINT      NOT NULL DEFAULT 0,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (warehouse_id, sku_id),
    CONSTRAINT ck_stocks_on_hand  CHECK (on_hand >= 0),
    CONSTRAINT ck_stocks_reserved CHECK (reserved >= 0),
    CONSTRAINT ck_stocks_no_oversell CHECK (reserved <= on_hand)   -- lớp chặn oversell cuối cùng
);
CREATE INDEX ix_stocks_sku ON stocks (sku_id);

-- =========================== ĐƠN HÀNG ===============================

CREATE TABLE orders (
    id                      UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    order_code              VARCHAR(30)  NOT NULL UNIQUE,   -- ORD-20261027-8F3K, không chứa PII
    customer_id             UUID         NOT NULL,
    status                  VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    payment_status          VARCHAR(30),                    -- bản sao để hiển thị, nguồn thật ở Payment
    -- tiền (VND, BIGINT) - FR-ORD-006
    subtotal                BIGINT       NOT NULL,
    discount_total          BIGINT       NOT NULL DEFAULT 0,
    tax_total               BIGINT       NOT NULL DEFAULT 0,
    shipping_fee            BIGINT       NOT NULL DEFAULT 0,
    grand_total             BIGINT       NOT NULL,
    currency                CHAR(3)      NOT NULL DEFAULT 'VND',
    -- snapshot địa chỉ + liên hệ (FR-ORD-005)
    ship_recipient_name     VARCHAR(150) NOT NULL,
    ship_phone              VARCHAR(20)  NOT NULL,
    ship_address_line       VARCHAR(255) NOT NULL,
    ship_ward               VARCHAR(100) NOT NULL,
    ship_district           VARCHAR(100) NOT NULL,
    ship_province           VARCHAR(100) NOT NULL,
    contact_email           VARCHAR(255) NOT NULL,
    note                    VARCHAR(500),
    -- idempotency (FR-ORD-002)
    idempotency_key         VARCHAR(100) NOT NULL,
    request_hash            CHAR(64)     NOT NULL,          -- SHA-256 payload: cùng key khác payload -> 409
    -- vòng đời
    reservation_expires_at  TIMESTAMPTZ,
    confirmed_at            TIMESTAMPTZ,
    cancelled_at            TIMESTAMPTZ,
    cancel_reason           VARCHAR(500),
    cancelled_by            UUID,
    version                 BIGINT       NOT NULL DEFAULT 0,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_orders_status CHECK (status IN ('PENDING','CONFIRMED','SHIPPING','COMPLETED','CANCELLED')),
    CONSTRAINT ck_orders_payment_status CHECK (payment_status IS NULL OR payment_status IN
        ('PENDING','SUCCEEDED','FAILED','EXPIRED','REFUND_PENDING','PARTIALLY_REFUNDED','REFUNDED')),
    CONSTRAINT ck_orders_amounts CHECK (subtotal >= 0 AND discount_total >= 0 AND tax_total >= 0
                                        AND shipping_fee >= 0 AND grand_total >= 0),
    CONSTRAINT ck_orders_total CHECK (grand_total = subtotal - discount_total + tax_total + shipping_fee),
    CONSTRAINT ux_orders_idempotency UNIQUE (customer_id, idempotency_key)
);
CREATE INDEX ix_orders_customer ON orders (customer_id, created_at DESC);
CREATE INDEX ix_orders_status   ON orders (status, created_at DESC);

-- Snapshot hàng hóa tại thời điểm mua (FR-ORD-004, BR-002)
CREATE TABLE order_items (
    id                  UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id            UUID         NOT NULL REFERENCES orders (id),
    sku_id              UUID         NOT NULL,
    sku_code            VARCHAR(64)  NOT NULL,
    product_id          UUID         NOT NULL,
    product_name        VARCHAR(255) NOT NULL,
    variant_attributes  JSONB        NOT NULL DEFAULT '{}'::jsonb,
    image_url           VARCHAR(500),
    unit_price          BIGINT       NOT NULL,
    quantity            INT          NOT NULL,
    line_total          BIGINT       NOT NULL,
    CONSTRAINT ck_order_items_price CHECK (unit_price >= 0),
    CONSTRAINT ck_order_items_qty CHECK (quantity > 0),
    CONSTRAINT ck_order_items_total CHECK (line_total = unit_price * quantity),
    CONSTRAINT ux_order_items_sku UNIQUE (order_id, sku_id)
);

-- FR-ORD-011: lịch sử chuyển trạng thái (chỉ thêm)
CREATE TABLE order_status_history (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id        UUID         NOT NULL REFERENCES orders (id),
    from_status     VARCHAR(20),                            -- NULL khi tạo đơn
    to_status       VARCHAR(20)  NOT NULL,
    reason          VARCHAR(500),
    actor_type      VARCHAR(20)  NOT NULL,
    actor_id        UUID,
    correlation_id  VARCHAR(64),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_osh_actor CHECK (actor_type IN ('CUSTOMER','STAFF','SYSTEM'))
);
CREATE INDEX ix_osh_order ON order_status_history (order_id, created_at);
CREATE TRIGGER trg_osh_append_only
    BEFORE UPDATE OR DELETE ON order_status_history
    FOR EACH ROW EXECUTE FUNCTION forbid_modification();

-- =========================== GIỮ KHO ================================

-- FR-INV-007, 008: giữ kho theo đơn, lặp lại không giữ 2 lần
CREATE TABLE reservations (
    id            UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id      UUID        NOT NULL REFERENCES orders (id),
    warehouse_id  UUID        NOT NULL REFERENCES warehouses (id),
    sku_id        UUID        NOT NULL,
    quantity      INT         NOT NULL,
    status        VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    expires_at    TIMESTAMPTZ NOT NULL,
    committed_at  TIMESTAMPTZ,
    released_at   TIMESTAMPTZ,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_reservations_qty CHECK (quantity > 0),
    CONSTRAINT ck_reservations_status CHECK (status IN ('ACTIVE','COMMITTED','RELEASED','EXPIRED')),
    CONSTRAINT ux_reservations_order_sku UNIQUE (order_id, sku_id)
);
-- job quét reservation hết hạn (FR-INV-011)
CREATE INDEX ix_reservations_expiry ON reservations (expires_at) WHERE status = 'ACTIVE';

-- FR-INV-004: ledger biến động tồn, bất biến
CREATE TABLE stock_movements (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    warehouse_id    UUID         NOT NULL REFERENCES warehouses (id),
    sku_id          UUID         NOT NULL,
    type            VARCHAR(20)  NOT NULL,
    quantity        INT          NOT NULL,                  -- luôn dương, chiều do type quyết định
    on_hand_after   INT          NOT NULL,
    reserved_after  INT          NOT NULL,
    reference_type  VARCHAR(30)  NOT NULL,                  -- RESERVATION, ORDER, MANUAL
    reference_id    VARCHAR(64),
    reason          VARCHAR(255),
    actor_type      VARCHAR(20)  NOT NULL DEFAULT 'SYSTEM',
    actor_id        UUID,
    correlation_id  VARCHAR(64),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_movements_type CHECK (type IN
        ('IMPORT','ADJUST_IN','ADJUST_OUT','RESERVE','RELEASE','COMMIT','RETURN')),
    CONSTRAINT ck_movements_qty CHECK (quantity > 0),
    CONSTRAINT ck_movements_actor CHECK (actor_type IN ('STAFF','SYSTEM')),
    -- nhập/điều chỉnh tay bắt buộc có lý do (FR-INV-003)
    CONSTRAINT ck_movements_reason CHECK (type NOT IN ('IMPORT','ADJUST_IN','ADJUST_OUT') OR reason IS NOT NULL)
);
CREATE INDEX ix_movements_sku ON stock_movements (sku_id, created_at DESC);
-- BR-005: mỗi reservation chỉ RESERVE/RELEASE/COMMIT/RETURN đúng 1 lần
CREATE UNIQUE INDEX ux_movements_once ON stock_movements (type, reference_id)
    WHERE type IN ('RESERVE','RELEASE','COMMIT','RETURN');
CREATE TRIGGER trg_movements_append_only
    BEFORE UPDATE OR DELETE ON stock_movements
    FOR EACH ROW EXECUTE FUNCTION forbid_modification();

-- =========================== SAGA ===================================

-- FR-SAGA-001: định danh, trạng thái, correlation ID, lịch sử bước
CREATE TABLE saga_instances (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    saga_type       VARCHAR(30)  NOT NULL,
    order_id        UUID         NOT NULL REFERENCES orders (id),
    state           VARCHAR(30)  NOT NULL DEFAULT 'STARTED',
    current_step    VARCHAR(50),                            -- AWAITING_PAYMENT, REFUNDING...
    steps           JSONB        NOT NULL DEFAULT '[]'::jsonb, -- [{step, status, at, error}]
    correlation_id  VARCHAR(64)  NOT NULL,
    retry_count     INT          NOT NULL DEFAULT 0,
    next_retry_at   TIMESTAMPTZ,
    last_error      TEXT,
    version         BIGINT       NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_saga_type CHECK (saga_type IN ('PLACE_ORDER','CANCEL_ORDER')),
    CONSTRAINT ck_saga_state CHECK (state IN
        ('STARTED','IN_PROGRESS','COMPENSATING','COMPLETED','COMPENSATED','FAILED','MANUAL_INTERVENTION'))
);
-- mỗi đơn chỉ có 1 saga cùng loại đang chạy
CREATE UNIQUE INDEX ux_saga_active ON saga_instances (order_id, saga_type)
    WHERE state IN ('STARTED','IN_PROGRESS','COMPENSATING');
CREATE INDEX ix_saga_retry ON saga_instances (state, next_retry_at);

-- =========================== HẠ TẦNG ================================

CREATE TABLE audit_logs (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id        UUID,
    actor_type      VARCHAR(20)  NOT NULL DEFAULT 'USER',
    action          VARCHAR(100) NOT NULL,                  -- STOCK_ADJUSTED, ORDER_STATUS_CHANGED...
    target_type     VARCHAR(50)  NOT NULL,
    target_id       VARCHAR(64),
    before_data     JSONB,
    after_data      JSONB,
    result          VARCHAR(20)  NOT NULL DEFAULT 'SUCCESS',
    ip_address      VARCHAR(45),
    correlation_id  VARCHAR(64),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_audit_actor_type CHECK (actor_type IN ('USER','SYSTEM')),
    CONSTRAINT ck_audit_result CHECK (result IN ('SUCCESS','FAILURE'))
);
CREATE INDEX ix_audit_target ON audit_logs (target_type, target_id);
CREATE INDEX ix_audit_actor  ON audit_logs (actor_id, created_at DESC);
CREATE TRIGGER trg_audit_logs_append_only
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION forbid_modification();

CREATE TABLE outbox_events (
    id              UUID         PRIMARY KEY,
    aggregate_type  VARCHAR(50)  NOT NULL,
    aggregate_id    VARCHAR(64)  NOT NULL,
    event_type      VARCHAR(100) NOT NULL,                  -- order.created, order.cancelled...
    event_version   INT          NOT NULL DEFAULT 1,
    payload         JSONB        NOT NULL,
    correlation_id  VARCHAR(64),
    status          VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempts        INT          NOT NULL DEFAULT 0,
    last_error      TEXT,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ,
    CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING','PUBLISHED','FAILED'))
);
CREATE INDEX ix_outbox_pending ON outbox_events (created_at) WHERE status = 'PENDING';

-- FR-SAGA-009: consumer chống xử lý trùng
CREATE TABLE processed_events (
    event_id      UUID         NOT NULL,
    consumer      VARCHAR(100) NOT NULL,
    processed_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (event_id, consumer)
);

-- ---------- Seed: kho mặc định ----------
INSERT INTO warehouses (code, name, is_default) VALUES ('MAIN', 'Kho mặc định', true);
