package com.omni.order.repository;

import com.omni.common.web.CorrelationId;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Thao tác tồn kho bằng SQL nguyên tử — trái tim của chống oversell (UC-05, BR-004).
 * <p>
 * Mỗi thao tác là MỘT câu UPDATE có điều kiện: PostgreSQL khóa dòng stocks, các request đồng thời
 * xếp hàng; request đến sau được đánh giá lại điều kiện WHERE sau khi request trước commit.
 * Không đủ hàng → 0 dòng → hết hàng. CHECK (reserved <= on_hand) là lớp chặn cuối nếu code sai.
 */
@Repository
public class StockRepository {

    /** version tăng mỗi lần đổi — Catalog dùng để bỏ qua event còn hàng/hết hàng đến trễ. */
    public record StockLevel(UUID warehouseId, UUID skuId, int onHand, int reserved, int available, long version) {
    }

    private final NamedParameterJdbcTemplate jdbc;
    private volatile UUID defaultWarehouseId;

    public StockRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID defaultWarehouseId() {
        UUID id = defaultWarehouseId;
        if (id == null) {
            id = jdbc.queryForObject("SELECT id FROM warehouses WHERE is_default", Map.of(), UUID.class);
            defaultWarehouseId = id;
        }
        return id;
    }

    /** Giữ kho: chỉ thành công khi còn đủ hàng khả dụng. Rỗng = hết hàng. */
    public Optional<StockLevel> reserve(UUID warehouseId, UUID skuId, int qty) {
        return update("""
                UPDATE stocks SET reserved = reserved + :qty, version = version + 1, updated_at = now()
                WHERE warehouse_id = :wh AND sku_id = :sku AND on_hand - reserved >= :qty
                RETURNING warehouse_id, sku_id, on_hand, reserved, available, version
                """, warehouseId, skuId, qty);
    }

    /** Nhả kho đang giữ (hủy đơn / hết hạn / thanh toán thất bại). */
    public Optional<StockLevel> release(UUID warehouseId, UUID skuId, int qty) {
        return update("""
                UPDATE stocks SET reserved = reserved - :qty, version = version + 1, updated_at = now()
                WHERE warehouse_id = :wh AND sku_id = :sku AND reserved >= :qty
                RETURNING warehouse_id, sku_id, on_hand, reserved, available, version
                """, warehouseId, skuId, qty);
    }

    /** Thanh toán thành công: hàng đang giữ thành hàng đã bán (on_hand và reserved cùng giảm). */
    public Optional<StockLevel> commit(UUID warehouseId, UUID skuId, int qty) {
        return update("""
                UPDATE stocks SET on_hand = on_hand - :qty, reserved = reserved - :qty,
                                  version = version + 1, updated_at = now()
                WHERE warehouse_id = :wh AND sku_id = :sku AND reserved >= :qty AND on_hand >= :qty
                RETURNING warehouse_id, sku_id, on_hand, reserved, available, version
                """, warehouseId, skuId, qty);
    }

    /** Hủy đơn đã thanh toán (chưa giao): trả hàng về kho. */
    public Optional<StockLevel> returnStock(UUID warehouseId, UUID skuId, int qty) {
        return update("""
                UPDATE stocks SET on_hand = on_hand + :qty, version = version + 1, updated_at = now()
                WHERE warehouse_id = :wh AND sku_id = :sku
                RETURNING warehouse_id, sku_id, on_hand, reserved, available, version
                """, warehouseId, skuId, qty);
    }

    /** Nhập/điều chỉnh tay: delta có thể âm nhưng không được làm on_hand < reserved. Tạo dòng nếu chưa có. */
    public Optional<StockLevel> adjust(UUID warehouseId, UUID skuId, int delta) {
        if (delta > 0) {
            return Optional.ofNullable(jdbc.queryForObject("""
                    INSERT INTO stocks (warehouse_id, sku_id, on_hand) VALUES (:wh, :sku, :qty)
                    ON CONFLICT (warehouse_id, sku_id) DO UPDATE
                        SET on_hand = stocks.on_hand + EXCLUDED.on_hand, version = stocks.version + 1, updated_at = now()
                    RETURNING warehouse_id, sku_id, on_hand, reserved, available, version
                    """, params(warehouseId, skuId, delta), StockRepository::map));
        }
        return update("""
                UPDATE stocks SET on_hand = on_hand - :qty, version = version + 1, updated_at = now()
                WHERE warehouse_id = :wh AND sku_id = :sku AND on_hand - :qty >= reserved
                RETURNING warehouse_id, sku_id, on_hand, reserved, available, version
                """, warehouseId, skuId, -delta);
    }

    public List<StockLevel> find(UUID warehouseId, Collection<UUID> skuIds) {
        return jdbc.query("""
                SELECT warehouse_id, sku_id, on_hand, reserved, available, version FROM stocks
                WHERE warehouse_id = :wh AND sku_id IN (:skus)
                """, new MapSqlParameterSource().addValue("wh", warehouseId).addValue("skus", skuIds),
                (rs, i) -> map(rs, i));
    }

    public List<StockLevel> findAll(UUID warehouseId, int limit, int offset) {
        return jdbc.query("""
                SELECT warehouse_id, sku_id, on_hand, reserved, available, version FROM stocks
                WHERE warehouse_id = :wh ORDER BY available, sku_id LIMIT :limit OFFSET :offset
                """, new MapSqlParameterSource().addValue("wh", warehouseId)
                .addValue("limit", limit).addValue("offset", offset), (rs, i) -> map(rs, i));
    }

    /** Ledger biến động tồn (bảng chỉ-thêm). reference_id unique theo type → mỗi reservation chỉ 1 lần/loại. */
    public void recordMovement(StockLevel after, String type, int qty, String referenceType, String referenceId,
                               String reason, UUID actorId) {
        jdbc.update("""
                INSERT INTO stock_movements (warehouse_id, sku_id, type, quantity, on_hand_after, reserved_after,
                                             reference_type, reference_id, reason, actor_type, actor_id, correlation_id)
                VALUES (:wh, :sku, :type, :qty, :onHand, :reserved, :refType, :refId, :reason, :actorType, :actorId, :cid)
                """, new MapSqlParameterSource()
                .addValue("wh", after.warehouseId())
                .addValue("sku", after.skuId())
                .addValue("type", type)
                .addValue("qty", qty)
                .addValue("onHand", after.onHand())
                .addValue("reserved", after.reserved())
                .addValue("refType", referenceType)
                .addValue("refId", referenceId)
                .addValue("reason", reason)
                .addValue("actorType", actorId == null ? "SYSTEM" : "STAFF")
                .addValue("actorId", actorId)
                .addValue("cid", CorrelationId.current()));
    }

    private Optional<StockLevel> update(String sql, UUID warehouseId, UUID skuId, int qty) {
        List<StockLevel> rows = jdbc.query(sql, params(warehouseId, skuId, qty), (rs, i) -> map(rs, i));
        return rows.stream().findFirst();
    }

    private static MapSqlParameterSource params(UUID warehouseId, UUID skuId, int qty) {
        return new MapSqlParameterSource().addValue("wh", warehouseId).addValue("sku", skuId).addValue("qty", qty);
    }

    private static StockLevel map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new StockLevel(rs.getObject("warehouse_id", UUID.class), rs.getObject("sku_id", UUID.class),
                rs.getInt("on_hand"), rs.getInt("reserved"), rs.getInt("available"), rs.getLong("version"));
    }
}
