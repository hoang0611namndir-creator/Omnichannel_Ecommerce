package com.omni.order.repository;


import com.omni.order.entity.OrderStatus;
import com.omni.common.web.CorrelationId;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** order_status_history — bảng chỉ-thêm (FR-ORD-011). */
@Repository
public class OrderHistoryRepository {

    public enum Actor { CUSTOMER, STAFF, SYSTEM }

    public record HistoryEntry(String fromStatus, String toStatus, String reason, String actorType, Instant at) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public OrderHistoryRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID orderId, OrderStatus from, OrderStatus to, String reason, Actor actor, UUID actorId) {
        jdbc.update("""
                INSERT INTO order_status_history (order_id, from_status, to_status, reason, actor_type, actor_id, correlation_id)
                VALUES (:orderId, :from, :to, :reason, :actorType, :actorId, :cid)
                """, new MapSqlParameterSource()
                .addValue("orderId", orderId)
                .addValue("from", from == null ? null : from.name())
                .addValue("to", to.name())
                .addValue("reason", reason)
                .addValue("actorType", actor.name())
                .addValue("actorId", actorId)
                .addValue("cid", CorrelationId.current()));
    }

    public List<HistoryEntry> find(UUID orderId) {
        return jdbc.query("""
                SELECT from_status, to_status, reason, actor_type, created_at FROM order_status_history
                WHERE order_id = :orderId ORDER BY created_at
                """, Map.of("orderId", orderId), (rs, i) -> new HistoryEntry(rs.getString("from_status"),
                rs.getString("to_status"), rs.getString("reason"), rs.getString("actor_type"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()));
    }
}
