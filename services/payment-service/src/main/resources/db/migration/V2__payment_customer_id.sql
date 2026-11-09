-- =====================================================================
-- payment_db  |  V2__payment_customer_id.sql
-- Lưu khách hàng sở hữu thanh toán (lấy từ order.created) để khách chỉ xem được thanh toán của mình.
-- =====================================================================
ALTER TABLE payments ADD COLUMN customer_id UUID;
CREATE INDEX ix_payments_order ON payments (order_id, attempt_no DESC);
