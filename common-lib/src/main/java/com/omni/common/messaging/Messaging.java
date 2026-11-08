package com.omni.common.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;

import java.util.ArrayList;
import java.util.List;

/**
 * Hằng số + helper khai báo topology RabbitMQ.
 * <p>
 * Exchange chung {@link #EVENTS_EXCHANGE} và DLX {@link #DLX_EXCHANGE} được common-lib khai báo sẵn.
 * Mỗi service tự khai báo queue của mình bằng {@link #queueWithDlq}:
 * <pre>
 * &#64;Bean
 * Declarables paymentQueue() {
 *     return Messaging.queueWithDlq("payment.order-events", EventTypes.ORDER_CREATED, EventTypes.ORDER_CANCELLED);
 * }
 * </pre>
 */
public final class Messaging {

    public static final String EVENTS_EXCHANGE = "ecommerce.events";
    public static final String DLX_EXCHANGE = "ecommerce.dlx";
    public static final String DLQ_SUFFIX = ".dlq";

    /** Header AMQP mang correlationId. */
    public static final String CORRELATION_HEADER = "x-correlation-id";

    private Messaging() {
    }

    public static TopicExchange eventsExchange() {
        return new TopicExchange(EVENTS_EXCHANGE, true, false);
    }

    public static TopicExchange deadLetterExchange() {
        return new TopicExchange(DLX_EXCHANGE, true, false);
    }

    /**
     * Tạo queue bền + DLQ {@code <queue>.dlq}. Message bị reject (hết lượt retry) sẽ sang DLQ qua DLX
     * với routing key = tên queue, nên mỗi DLQ chỉ nhận message của đúng queue gốc.
     */
    public static Declarables queueWithDlq(String queueName, String... routingKeys) {
        Queue queue = QueueBuilder.durable(queueName)
                .deadLetterExchange(DLX_EXCHANGE)
                .deadLetterRoutingKey(queueName)
                .build();
        Queue dlq = QueueBuilder.durable(queueName + DLQ_SUFFIX).build();

        List<Declarable> declarables = new ArrayList<>();
        declarables.add(queue);
        declarables.add(dlq);
        declarables.add(BindingBuilder.bind(dlq).to(deadLetterExchange()).with(queueName));
        for (String key : routingKeys) {
            Binding binding = BindingBuilder.bind(queue).to(eventsExchange()).with(key);
            declarables.add(binding);
        }
        return new Declarables(declarables);
    }
}
