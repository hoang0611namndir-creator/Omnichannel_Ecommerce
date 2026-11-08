-- =====================================================================
-- notification_db  |  notification-service/src/main/resources/db/migration/V1__init.sql
-- Mẫu thông báo, nhật ký gửi, bản sao thông tin liên hệ khách
-- =====================================================================

-- ---------- customer_contacts (read model) ----------
-- Notification không được đọc identity_db (FR-NOT-004), nên lưu bản sao email/tên
-- từ event user.registered / user.updated để gửi thông báo cho các event không chứa email.
CREATE TABLE customer_contacts (
    customer_id  UUID         PRIMARY KEY,
    email        VARCHAR(255) NOT NULL,
    full_name    VARCHAR(150),
    phone        VARCHAR(20),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- ---------- notification_templates (FR-NOT-003) ----------
CREATE TABLE notification_templates (
    id          UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    type        VARCHAR(50)  NOT NULL,                      -- ORDER_CONFIRMED...
    channel     VARCHAR(10)  NOT NULL,
    locale      VARCHAR(10)  NOT NULL DEFAULT 'vi',
    version     INT          NOT NULL DEFAULT 1,
    subject     VARCHAR(255),
    body        TEXT         NOT NULL,                      -- placeholder dạng {{orderCode}}
    is_active   BOOLEAN      NOT NULL DEFAULT true,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_templates_channel CHECK (channel IN ('EMAIL','SMS','PUSH')),
    CONSTRAINT ux_templates UNIQUE (type, channel, locale, version)
);
CREATE UNIQUE INDEX ux_templates_active ON notification_templates (type, channel, locale) WHERE is_active;

-- ---------- notification_logs (FR-NOT-005..007, 009) ----------
CREATE TABLE notification_logs (
    id                   UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id             UUID         NOT NULL,
    event_type           VARCHAR(100) NOT NULL,
    channel              VARCHAR(10)  NOT NULL,
    customer_id          UUID,
    recipient_masked     VARCHAR(255) NOT NULL,             -- n***@gmail.com (che PII)
    template_id          UUID         REFERENCES notification_templates (id),
    status               VARCHAR(20)  NOT NULL DEFAULT 'QUEUED',
    provider_message_id  VARCHAR(255),
    attempts             INT          NOT NULL DEFAULT 0,
    last_error           TEXT,
    next_retry_at        TIMESTAMPTZ,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    sent_at              TIMESTAMPTZ,
    CONSTRAINT ck_logs_channel CHECK (channel IN ('EMAIL','SMS','PUSH')),
    CONSTRAINT ck_logs_status CHECK (status IN ('QUEUED','SENT','DELIVERED','FAILED')),
    -- event trùng không gửi lặp (FR-NOT-007)
    CONSTRAINT ux_logs_event_channel UNIQUE (event_id, channel)
);
CREATE INDEX ix_logs_retry    ON notification_logs (next_retry_at) WHERE status = 'QUEUED';
CREATE INDEX ix_logs_customer ON notification_logs (customer_id, created_at DESC);

-- ---------- Seed: mẫu email ----------
INSERT INTO notification_templates (type, channel, subject, body) VALUES
('USER_REGISTERED',  'EMAIL', 'Chào mừng bạn đến với Omni Shop',
 'Xin chào {{fullName}}, tài khoản của bạn đã được tạo thành công.'),
('ORDER_CREATED',    'EMAIL', 'Đã nhận đơn hàng {{orderCode}}',
 'Đơn hàng {{orderCode}} trị giá {{grandTotal}} đã được tạo. Vui lòng thanh toán trước {{expiresAt}}.'),
('ORDER_CONFIRMED',  'EMAIL', 'Đơn hàng {{orderCode}} đã được xác nhận',
 'Thanh toán thành công. Đơn hàng {{orderCode}} đang được chuẩn bị.'),
('PAYMENT_FAILED',   'EMAIL', 'Thanh toán đơn hàng {{orderCode}} không thành công',
 'Thanh toán cho đơn hàng {{orderCode}} thất bại hoặc đã hết hạn.'),
('ORDER_STATUS_CHANGED', 'EMAIL', 'Cập nhật đơn hàng {{orderCode}}',
 'Đơn hàng {{orderCode}} chuyển sang trạng thái {{newStatus}}.'),
('ORDER_CANCELLED',  'EMAIL', 'Đơn hàng {{orderCode}} đã bị hủy',
 'Đơn hàng {{orderCode}} đã bị hủy. Lý do: {{reason}}.'),
('REFUND_COMPLETED', 'EMAIL', 'Hoàn tiền đơn hàng {{orderCode}}',
 'Đã hoàn {{amount}} cho đơn hàng {{orderCode}}.');
