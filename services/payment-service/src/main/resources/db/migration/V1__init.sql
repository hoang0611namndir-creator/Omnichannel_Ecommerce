-- =====================================================================
-- payment_db  |  payment-service/src/main/resources/db/migration/V1__init.sql
-- Thanh toán, webhook, hoàn tiền
-- =====================================================================

CREATE OR REPLACE FUNCTION forbid_modification() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Table % is append-only', TG_TABLE_NAME;
END;
$$;

-- ---------- payments (FR-PAY-001..006) ----------
CREATE TABLE payments (
    id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    order_id         UUID         NOT NULL,                 -- ID bên Order, không FK
    order_code       VARCHAR(30)  NOT NULL,
    attempt_no       INT          NOT NULL DEFAULT 1,
    amount           BIGINT       NOT NULL,                 -- lấy từ OrderCreated, KHÔNG từ client
    currency         CHAR(3)      NOT NULL DEFAULT 'VND',
    provider         VARCHAR(20)  NOT NULL,
    provider_ref     VARCHAR(255),                          -- mã giao dịch phía provider
    checkout_url     TEXT,
    status           VARCHAR(30)  NOT NULL DEFAULT 'PENDING',
    refunded_amount  BIGINT       NOT NULL DEFAULT 0,
    failure_reason   VARCHAR(255),
    expires_at       TIMESTAMPTZ,
    succeeded_at     TIMESTAMPTZ,
    version          BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_payments_amount CHECK (amount > 0),
    CONSTRAINT ck_payments_provider CHECK (provider IN ('STRIPE','VNPAY','MOMO','ZALOPAY','MOCK')),
    CONSTRAINT ck_payments_status CHECK (status IN
        ('PENDING','SUCCEEDED','FAILED','EXPIRED','REFUND_PENDING','PARTIALLY_REFUNDED','REFUNDED')),
    -- FR-PAY-015, BR-009: tổng hoàn không vượt số đã thu
    CONSTRAINT ck_payments_refunded CHECK (refunded_amount >= 0 AND refunded_amount <= amount),
    CONSTRAINT ux_payments_attempt UNIQUE (order_id, attempt_no),
    CONSTRAINT ux_payments_provider_ref UNIQUE (provider, provider_ref)
);
-- mỗi đơn tối đa 1 payment đang chờ và 1 payment đã thu tiền
CREATE UNIQUE INDEX ux_payments_one_pending ON payments (order_id) WHERE status = 'PENDING';
CREATE UNIQUE INDEX ux_payments_one_paid ON payments (order_id)
    WHERE status IN ('SUCCEEDED','REFUND_PENDING','PARTIALLY_REFUNDED','REFUNDED');
CREATE INDEX ix_payments_status ON payments (status, created_at DESC);

-- FR-PAY-019: lịch sử trạng thái giao dịch, không sửa/xóa
CREATE TABLE payment_status_history (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id      UUID         NOT NULL REFERENCES payments (id),
    from_status     VARCHAR(30),
    to_status       VARCHAR(30)  NOT NULL,
    source          VARCHAR(20)  NOT NULL,                  -- WEBHOOK, SYSTEM, STAFF, EXPIRY_JOB
    reference_id    VARCHAR(255),                           -- webhook event id / refund id
    correlation_id  VARCHAR(64),
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_psh_source CHECK (source IN ('WEBHOOK','SYSTEM','STAFF','EXPIRY_JOB'))
);
CREATE INDEX ix_psh_payment ON payment_status_history (payment_id, created_at);
CREATE TRIGGER trg_psh_append_only
    BEFORE UPDATE OR DELETE ON payment_status_history
    FOR EACH ROW EXECUTE FUNCTION forbid_modification();

-- ---------- webhook_events (FR-PAY-007..009) ----------
CREATE TABLE webhook_events (
    id                 UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    provider           VARCHAR(20)  NOT NULL,
    provider_event_id  VARCHAR(255) NOT NULL,
    event_type         VARCHAR(100),
    signature_valid    BOOLEAN      NOT NULL,
    payload            JSONB        NOT NULL,               -- payload thô để debug/đối soát
    payment_id         UUID         REFERENCES payments (id),
    status             VARCHAR(20)  NOT NULL DEFAULT 'RECEIVED',
    error              TEXT,
    received_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    processed_at       TIMESTAMPTZ,
    CONSTRAINT ck_webhook_status CHECK (status IN ('RECEIVED','PROCESSED','IGNORED','FAILED')),
    CONSTRAINT ux_webhook_event UNIQUE (provider, provider_event_id)   -- webhook trùng bị chặn
);
CREATE INDEX ix_webhook_payment ON webhook_events (payment_id);

-- ---------- refunds (FR-PAY-014..017) ----------
CREATE TABLE refunds (
    id                 UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id         UUID         NOT NULL REFERENCES payments (id),
    order_id           UUID         NOT NULL,
    amount             BIGINT       NOT NULL,
    reason             VARCHAR(500) NOT NULL,
    status             VARCHAR(20)  NOT NULL DEFAULT 'REQUESTED',
    provider_ref       VARCHAR(255),
    idempotency_key    VARCHAR(100) NOT NULL UNIQUE,
    requested_by       UUID,
    requested_by_type  VARCHAR(20)  NOT NULL,
    failure_reason     VARCHAR(255),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    completed_at       TIMESTAMPTZ,
    CONSTRAINT ck_refunds_amount CHECK (amount > 0),
    CONSTRAINT ck_refunds_status CHECK (status IN ('REQUESTED','PROCESSING','SUCCEEDED','FAILED')),
    CONSTRAINT ck_refunds_requested_by CHECK (requested_by_type IN ('STAFF','SYSTEM','CUSTOMER'))
);
CREATE INDEX ix_refunds_payment ON refunds (payment_id);

-- ---------- hạ tầng ----------
CREATE TABLE audit_logs (
    id              UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id        UUID,
    actor_type      VARCHAR(20)  NOT NULL DEFAULT 'USER',
    action          VARCHAR(100) NOT NULL,                  -- REFUND_REQUESTED...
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
    event_type      VARCHAR(100) NOT NULL,                  -- payment.succeeded, refund.completed...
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

CREATE TABLE processed_events (
    event_id      UUID         NOT NULL,
    consumer      VARCHAR(100) NOT NULL,
    processed_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (event_id, consumer)
);
