package com.omni.catalog.repository;


import com.omni.catalog.entity.Sku;
import com.omni.catalog.entity.ActiveStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SkuRepository extends JpaRepository<Sku, UUID> {

    List<Sku> findByProductIdOrderByPriceAscSkuCodeAsc(UUID productId);

    List<Sku> findByIdIn(Collection<UUID> ids);

    boolean existsBySkuCode(String skuCode);

    boolean existsByProductIdAndStatus(UUID productId, ActiveStatus status);
}
