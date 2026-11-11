-- =====================================================================
-- catalog_db  |  V3__sku_availability.sql
-- FR-CAT-015 lọc "còn hàng": Catalog giữ bản sao cờ còn hàng của từng SKU, cập nhật từ event
-- inventory.availability-changed (Order & Inventory phát khi SKU chuyển còn hàng <-> hết hàng).
-- Không truy vấn chéo order_db (CON-02). stock_version: bỏ qua event đến trễ (cũ hơn bản đã áp dụng).
-- Lệch dữ liệu → POST /api/v1/inventory/availability/republish để phát lại toàn bộ (FR-CAT-018).
-- =====================================================================
ALTER TABLE skus
    ADD COLUMN in_stock      BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN stock_version BIGINT  NOT NULL DEFAULT -1;

-- SKU demo (V2) đều có tồn kho ban đầu > 0 trong order_db (V2__seed_demo_stock.sql)
UPDATE skus SET in_stock = true WHERE id::text LIKE 'd0000000-0000-0000-0000-%';

-- (GIN index trên attributes đã có từ V1 — dùng cho lọc thuộc tính attributes @> ...)
CREATE INDEX ix_skus_product_in_stock ON skus (product_id) WHERE status = 'ACTIVE' AND in_stock;
