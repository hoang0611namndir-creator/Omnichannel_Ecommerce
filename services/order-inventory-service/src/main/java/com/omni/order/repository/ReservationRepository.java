package com.omni.order.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class ReservationRepository {

    public record Reservation(UUID id, UUID orderId, UUID warehouseId, UUID skuId, int quantity, String status) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public ReservationRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(UUID orderId, UUID warehouseId, UUID skuId, int qty, Instant expiresAt) {
        return jdbc.queryForObject("""
                INSERT INTO reservations (order_id, warehouse_id, sku_id, quantity, expires_at)
                VALUES (:orderId, :wh, :sku, :qty, :expiresAt) RETURNING id
                """, new MapSqlParameterSource()
                .addValue("orderId", orderId).addValue("wh", warehouseId).addValue("sku", skuId)
                .addValue("qty", qty).addValue("expiresAt", OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC)),
                UUID.class);
    }

    /** Khóa các reservation của đơn (FOR UPDATE) để commit/release không chạy chồng nhau. */
    public List<Reservation> lockByOrder(UUID orderId, String status) {
        return jdbc.query("""
                SELECT id, order_id, warehouse_id, sku_id, quantity, status FROM reservations
                WHERE order_id = :orderId AND status = :status ORDER BY sku_id FOR UPDATE
                """, Map.of("orderId", orderId, "status", status), (rs, i) -> new Reservation(
                rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class),
                rs.getObject("warehouse_id", UUID.class), rs.getObject("sku_id", UUID.class),
                rs.getInt("quantity"), rs.getString("status")));
    }

    public void markCommitted(UUID id) {
        jdbc.update("UPDATE reservations SET status = 'COMMITTED', committed_at = now(), updated_at = now() WHERE id = :id",
                Map.of("id", id));
    }

    /** status = RELEASED (hủy/thanh toán lỗi) hoặc EXPIRED (quá hạn giữ). */
    public void markReleased(UUID id, String status) {
        jdbc.update("UPDATE reservations SET status = :status, released_at = now(), updated_at = now() WHERE id = :id",
                Map.of("id", id, "status", status));
    }
}
