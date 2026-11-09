-- =====================================================================
-- order_db  |  V2__seed_demo_stock.sql
-- Tồn kho mẫu ở kho MAIN cho các SKU seed của catalog_db (V2__seed_demo_data.sql, UUID cố định).
--   WATCH-FLASH-SALE (…0101) chỉ có 1 cái → test tranh mua UC-05.
-- =====================================================================

INSERT INTO stocks (warehouse_id, sku_id, on_hand)
SELECT w.id, s.sku_id, s.qty
FROM warehouses w
CROSS JOIN (VALUES
    ('d0000000-0000-0000-0000-000000000011'::uuid, 100),   -- AO-THUN-TRANG-M
    ('d0000000-0000-0000-0000-000000000012'::uuid, 100),   -- AO-THUN-TRANG-L
    ('d0000000-0000-0000-0000-000000000013'::uuid, 50),    -- AO-THUN-DEN-M
    ('d0000000-0000-0000-0000-000000000021'::uuid, 30),    -- JEAN-SLIM-30
    ('d0000000-0000-0000-0000-000000000022'::uuid, 30),    -- JEAN-SLIM-32
    ('d0000000-0000-0000-0000-000000000031'::uuid, 20),    -- X1-128GB-DEN
    ('d0000000-0000-0000-0000-000000000032'::uuid, 10),    -- X1-256GB-XANH
    ('d0000000-0000-0000-0000-000000000041'::uuid, 1000),  -- B2-DEN (đủ lớn cho load test)
    ('d0000000-0000-0000-0000-000000000101'::uuid, 1)      -- WATCH-FLASH-SALE: chỉ 1 cái
) AS s(sku_id, qty)
WHERE w.code = 'MAIN';

-- Ghi ledger nhập kho ban đầu (FR-INV-004: mọi biến động tồn đều có dòng movement)
INSERT INTO stock_movements (warehouse_id, sku_id, type, quantity, on_hand_after, reserved_after,
                             reference_type, reason, actor_type)
SELECT warehouse_id, sku_id, 'IMPORT', on_hand, on_hand, 0, 'MANUAL', 'Seed dữ liệu demo', 'SYSTEM'
FROM stocks;
