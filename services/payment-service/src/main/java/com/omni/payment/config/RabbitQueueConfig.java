package com.omni.payment.config;

import com.omni.common.event.EventTypes;
import com.omni.common.messaging.Messaging;
import com.omni.payment.messaging.OrderEventsListener;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Queue Payment nghe: payment.order-events (+ DLQ payment.order-events.dlq). */
@Configuration
public class RabbitQueueConfig {

    @Bean
    Declarables paymentOrderEventsQueue() {
        return Messaging.queueWithDlq(OrderEventsListener.QUEUE, EventTypes.ORDER_CREATED, EventTypes.ORDER_CANCELLED);
    }
}
