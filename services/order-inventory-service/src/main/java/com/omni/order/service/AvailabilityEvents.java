package com.omni.order.service;

import com.omni.common.event.EventTypes;
import com.omni.common.outbox.OutboxService;
import com.omni.order.repository.StockRepository.StockLevel;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * inventory.availability-changed {skuId, inStock, available, version} → Catalog cập nhật cờ còn hàng
 * để lọc "chỉ hàng còn" (FR-CAT-015) mà không truy vấn chéo DB (CON-02).
 * version = stocks.version: Catalog bỏ qua event cũ hơn bản đã áp dụng (event đến không theo thứ tự).
 */
@Component
public class AvailabilityEvents {

    private final OutboxService outbox;

    public AvailabilityEvents(OutboxService outbox) {
        this.outbox = outbox;
    }

    public void publish(StockLevel s) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("skuId", s.skuId());
        p.put("inStock", s.available() > 0);
        p.put("available", Math.max(0, s.available()));
        p.put("version", s.version());
        outbox.append("Stock", s.skuId(), EventTypes.INVENTORY_AVAILABILITY_CHANGED, p);
    }
}
