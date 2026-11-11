package com.omni.catalog.config;

import com.omni.catalog.messaging.InventoryEventsListener;
import com.omni.common.event.EventTypes;
import com.omni.common.messaging.Messaging;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Queue Catalog nghe: catalog.inventory-events (+ DLQ) — cập nhật cờ còn hàng để lọc sản phẩm. */
@Configuration
public class RabbitQueueConfig {

    @Bean
    Declarables catalogInventoryEventsQueue() {
        return Messaging.queueWithDlq(InventoryEventsListener.QUEUE, EventTypes.INVENTORY_AVAILABILITY_CHANGED);
    }
}
