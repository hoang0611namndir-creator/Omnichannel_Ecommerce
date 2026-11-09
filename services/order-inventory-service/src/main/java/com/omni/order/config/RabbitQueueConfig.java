package com.omni.order.config;

import com.omni.common.event.EventTypes;
import com.omni.common.messaging.Messaging;
import com.omni.order.messaging.PaymentEventsListener;
import org.springframework.amqp.core.Declarables;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Queue Order nghe: order.payment-events (+ DLQ order.payment-events.dlq). */
@Configuration
@EnableScheduling
public class RabbitQueueConfig {

    @Bean
    Declarables orderPaymentEventsQueue() {
        return Messaging.queueWithDlq(PaymentEventsListener.QUEUE,
                EventTypes.PAYMENT_SUCCEEDED, EventTypes.PAYMENT_FAILED, EventTypes.REFUND_COMPLETED);
    }
}
