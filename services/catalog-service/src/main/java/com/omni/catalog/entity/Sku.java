package com.omni.catalog.entity;


import com.omni.catalog.service.SkuAttributes;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.util.UUID;

@Entity
@Table(name = "skus")
@Getter
@Setter
public class Sku extends BaseEntity {

    @Column(name = "product_id", nullable = false, updatable = false)
    private UUID productId;

    /** Luôn viết hoa, bỏ khoảng trắng (CHECK ck_skus_code_normalized). */
    @Column(name = "sku_code", nullable = false)
    private String skuCode;

    /**
     * JSONB lưu dạng chuỗi JSON, ép kiểu khi ghi — tránh phụ thuộc bộ chuyển JSON của Hibernate.
     * Đọc/ghi qua SkuAttributes.
     */
    @Column(nullable = false, columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String attributes = "{}";

    /** VND, số nguyên. */
    @Column(nullable = false)
    private long price;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, length = 3)
    private String currency = "VND";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ActiveStatus status = ActiveStatus.ACTIVE;

    @Column(name = "max_order_qty", nullable = false)
    private int maxOrderQty = 10;

    /** Bản sao cờ còn hàng từ Inventory (event) — Catalog không tự sửa qua JPA. */
    @Column(name = "in_stock", insertable = false, updatable = false)
    private boolean inStock;
}
