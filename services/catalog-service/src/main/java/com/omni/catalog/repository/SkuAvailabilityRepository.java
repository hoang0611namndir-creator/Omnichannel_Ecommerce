package com.omni.catalog.repository;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/** Cờ còn hàng của SKU (bản sao từ Inventory) — chỉ ghi qua event. */
@Repository
public class SkuAvailabilityRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public SkuAvailabilityRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true nếu đã cập nhật (version mới hơn). Không đổi updated_at/version của SKU (không phải sửa bởi người). */
    public boolean apply(UUID skuId, boolean inStock, long version) {
        return jdbc.update("""
                UPDATE skus SET in_stock = :inStock, stock_version = :version
                WHERE id = :id AND stock_version < :version
                """, new MapSqlParameterSource().addValue("id", skuId).addValue("inStock", inStock)
                .addValue("version", version)) > 0;
    }
}
