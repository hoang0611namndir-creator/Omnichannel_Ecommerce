package com.omni.catalog.repository;


import com.omni.catalog.entity.ProductImage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface ProductImageRepository extends JpaRepository<ProductImage, UUID> {

    List<ProductImage> findByProductIdOrderBySortOrderAscCreatedAtAsc(UUID productId);

    long countByProductId(UUID productId);

    /** Bỏ cờ ảnh chính TRƯỚC khi đặt ảnh chính mới (unique index 1 ảnh chính / sản phẩm). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ProductImage i set i.primary = false where i.productId = :productId and i.primary = true")
    int clearPrimary(@Param("productId") UUID productId);
}
