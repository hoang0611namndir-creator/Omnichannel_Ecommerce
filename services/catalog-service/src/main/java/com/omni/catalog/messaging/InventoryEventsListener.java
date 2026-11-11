package com.omni.catalog.messaging;

import com.omni.catalog.repository.SkuAvailabilityRepository;
import com.omni.common.event.EventTypes;
import com.omni.common.web.CorrelationId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * Nhận inventory.availability-changed {skuId, inStock, available, version} (queue catalog.inventory-events).
 * Idempotent + chịu event đến không theo thứ tự nhờ so version: chỉ áp dụng khi version mới hơn bản đang lưu
 * (event trùng / cũ → UPDATE 0 dòng, bỏ qua). Không cần bảng processed_events.
 */
@Component
public class InventoryEventsListener {

    public static final String QUEUE = "catalog.inventory-events";
    private static final Logger log = LoggerFactory.getLogger(InventoryEventsListener.class);

    private final ObjectMapper objectMapper;
    private final SkuAvailabilityRepository availability;

    public InventoryEventsListener(ObjectMapper objectMapper, SkuAvailabilityRepository availability) {
        this.objectMapper = objectMapper;
        this.availability = availability;
    }

    @RabbitListener(queues = QUEUE)
    public void onMessage(Message message) {
        JsonNode envelope = objectMapper.readTree(message.getBody());
        CorrelationId.set(envelope.path("correlationId").asString(null));
        try {
            if (!EventTypes.INVENTORY_AVAILABILITY_CHANGED.equals(envelope.path("eventType").asString())) {
                return;
            }
            JsonNode p = envelope.path("payload");
            UUID skuId = UUID.fromString(p.path("skuId").asString());
            boolean inStock = p.path("inStock").asBoolean();
            long version = p.path("version").asLong();
            boolean applied = availability.apply(skuId, inStock, version);
            log.info("SKU {} {} (version {}) {}", skuId, inStock ? "còn hàng" : "hết hàng", version,
                    applied ? "đã cập nhật" : "cũ/trùng hoặc SKU không tồn tại, bỏ qua");
        } finally {
            CorrelationId.clear();
        }
    }
}
