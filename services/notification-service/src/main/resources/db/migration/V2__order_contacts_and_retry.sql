-- =====================================================================
-- notification_db  |  V2__order_contacts_and_retry.sql
-- 1. order_contacts: read model email theo đơn (từ order.created) — để gửi mail cho các event
--    không mang email (vd. refund.completed), không phải gọi sang Order/Identity (FR-NOT-004).
-- 2. Lưu nội dung đã render vào notification_logs để job thử lại gửi được khi SMTP lỗi.
-- =====================================================================

CREATE TABLE order_contacts (
    order_id     UUID         PRIMARY KEY,
    order_code   VARCHAR(30)  NOT NULL,
    customer_id  UUID,
    email        VARCHAR(255) NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

ALTER TABLE notification_logs
    ADD COLUMN recipient VARCHAR(255),
    ADD COLUMN subject   VARCHAR(255),
    ADD COLUMN body      TEXT;
