package com.omni.order.repository;

import com.omni.common.api.PageResponse;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Màn hình kho cho INVENTORY_STAFF: danh sách reservation và ledger biến động tồn (chỉ đọc). */
@Repository
public class InventoryQueryRepository {

    public record ReservationView(UUID id, UUID orderId, String orderCode, UUID skuId, int quantity, String status,
                                  Instant expiresAt, Instant committedAt, Instant releasedAt, Instant createdAt) {
    }

    public record MovementView(UUID id, UUID skuId, String type, int quantity, int onHandAfter, int reservedAfter,
                               String referenceType, String referenceId, String reason, String actorType,
                               UUID actorId, String correlationId, Instant createdAt) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public InventoryQueryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public PageResponse<ReservationView> reservations(UUID skuId, UUID orderId, String status, int page, int size) {
        MapSqlParameterSource p = new MapSqlParameterSource();
        List<String> where = new ArrayList<>();
        if (skuId != null) {
            where.add("r.sku_id = :sku");
            p.addValue("sku", skuId);
        }
        if (orderId != null) {
            where.add("r.order_id = :orderId");
            p.addValue("orderId", orderId);
        }
        if (status != null) {
            where.add("r.status = :status");
            p.addValue("status", status);
        }
        String sql = """
                SELECT r.id, r.order_id, o.order_code, r.sku_id, r.quantity, r.status, r.expires_at,
                       r.committed_at, r.released_at, r.created_at, count(*) OVER () AS total
                FROM reservations r JOIN orders o ON o.id = r.order_id
                %s ORDER BY r.created_at DESC, r.id LIMIT :limit OFFSET :offset
                """.formatted(where.isEmpty() ? "" : "WHERE " + String.join(" AND ", where));
        long[] total = {0};
        List<ReservationView> items = jdbc.query(sql, page(p, page, size), (rs, i) -> {
            total[0] = rs.getLong("total");
            return new ReservationView(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class),
                    rs.getString("order_code"), rs.getObject("sku_id", UUID.class), rs.getInt("quantity"),
                    rs.getString("status"), ts(rs, "expires_at"), ts(rs, "committed_at"), ts(rs, "released_at"),
                    ts(rs, "created_at"));
        });
        return PageResponse.of(items, page, size, total[0]);
    }

    public PageResponse<MovementView> movements(UUID skuId, String type, int page, int size) {
        MapSqlParameterSource p = new MapSqlParameterSource();
        List<String> where = new ArrayList<>();
        if (skuId != null) {
            where.add("sku_id = :sku");
            p.addValue("sku", skuId);
        }
        if (type != null) {
            where.add("type = :type");
            p.addValue("type", type);
        }
        String sql = """
                SELECT id, sku_id, type, quantity, on_hand_after, reserved_after, reference_type, reference_id,
                       reason, actor_type, actor_id, correlation_id, created_at, count(*) OVER () AS total
                FROM stock_movements
                %s ORDER BY created_at DESC, id LIMIT :limit OFFSET :offset
                """.formatted(where.isEmpty() ? "" : "WHERE " + String.join(" AND ", where));
        long[] total = {0};
        List<MovementView> items = jdbc.query(sql, page(p, page, size), (rs, i) -> {
            total[0] = rs.getLong("total");
            return new MovementView(rs.getObject("id", UUID.class), rs.getObject("sku_id", UUID.class),
                    rs.getString("type"), rs.getInt("quantity"), rs.getInt("on_hand_after"),
                    rs.getInt("reserved_after"), rs.getString("reference_type"), rs.getString("reference_id"),
                    rs.getString("reason"), rs.getString("actor_type"), rs.getObject("actor_id", UUID.class),
                    rs.getString("correlation_id"), ts(rs, "created_at"));
        });
        return PageResponse.of(items, page, size, total[0]);
    }

    private static MapSqlParameterSource page(MapSqlParameterSource p, int page, int size) {
        return p.addValue("limit", size).addValue("offset", (long) page * size);
    }

    private static Instant ts(ResultSet rs, String col) throws SQLException {
        OffsetDateTime v = rs.getObject(col, OffsetDateTime.class);
        return v == null ? null : v.toInstant();
    }
}
