package com.omni.order.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 1 giỏ / khách (dùng chung Web + Mobile). Upsert bằng ON CONFLICT → an toàn khi 2 thiết bị cùng thao tác. */
@Repository
public class CartRepository {

    public record CartLine(UUID skuId, int quantity) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public CartRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<CartLine> lines(UUID customerId) {
        return jdbc.query("""
                SELECT ci.sku_id, ci.quantity FROM cart_items ci JOIN carts c ON c.id = ci.cart_id
                WHERE c.customer_id = :customerId ORDER BY ci.added_at
                """, Map.of("customerId", customerId),
                (rs, i) -> new CartLine(rs.getObject("sku_id", UUID.class), rs.getInt("quantity")));
    }

    public void setQuantity(UUID customerId, UUID skuId, int quantity) {
        UUID cartId = jdbc.queryForObject("""
                INSERT INTO carts (customer_id) VALUES (:customerId)
                ON CONFLICT (customer_id) DO UPDATE SET updated_at = now()
                RETURNING id
                """, Map.of("customerId", customerId), UUID.class);
        jdbc.update("""
                INSERT INTO cart_items (cart_id, sku_id, quantity) VALUES (:cartId, :skuId, :qty)
                ON CONFLICT (cart_id, sku_id) DO UPDATE SET quantity = EXCLUDED.quantity, updated_at = now()
                """, new MapSqlParameterSource().addValue("cartId", cartId).addValue("skuId", skuId)
                .addValue("qty", quantity));
    }

    public void remove(UUID customerId, UUID skuId) {
        jdbc.update("""
                DELETE FROM cart_items WHERE sku_id = :skuId
                  AND cart_id = (SELECT id FROM carts WHERE customer_id = :customerId)
                """, Map.of("customerId", customerId, "skuId", skuId));
    }

    public void removeAll(UUID customerId, List<UUID> skuIds) {
        if (skuIds.isEmpty()) {
            return;
        }
        jdbc.update("""
                DELETE FROM cart_items WHERE sku_id IN (:skuIds)
                  AND cart_id = (SELECT id FROM carts WHERE customer_id = :customerId)
                """, new MapSqlParameterSource().addValue("customerId", customerId).addValue("skuIds", skuIds));
    }

    public void clear(UUID customerId) {
        jdbc.update("DELETE FROM cart_items WHERE cart_id = (SELECT id FROM carts WHERE customer_id = :customerId)",
                Map.of("customerId", customerId));
    }
}
