package com.omni.payment.messaging;

import com.omni.common.event.EventTypes;
import com.omni.common.inbox.IdempotentConsumer;
import com.omni.common.web.CorrelationId;
import com.omni.payment.service.PaymentService;
import com.omni.payment.service.PaymentService.OrderCreated;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

/**
 * Nghe order.created / order.cancelled (queue payment.order-events, có DLQ).
 * Idempotent qua processed_events: event gửi lại không tạo 2 giao dịch / không hoàn tiền 2 lần.
 */
@Component
public class OrderEventsListener {

    public static final String QUEUE = "payment.order-events";
    private static final Logger log = LoggerFactory.getLogger(OrderEventsListener.class);

    private final ObjectMapper objectMapper;
    private final IdempotentConsumer idempotent;
    private final PaymentService payments;

    public OrderEventsListener(ObjectMapper objectMapper, IdempotentConsumer idempotent, PaymentService payments) {
        this.objectMapper = objectMapper;
        this.idempotent = idempotent;
        this.payments = payments;
    }

    @RabbitListener(queues = QUEUE)
    public void onMessage(Message message) {
        JsonNode envelope = objectMapper.readTree(message.getBody());
        UUID eventId = UUID.fromString(envelope.path("eventId").asString());
        String type = envelope.path("eventType").asString();
        JsonNode p = envelope.path("payload");
        CorrelationId.set(envelope.path("correlationId").asString(null));
        try {
            boolean processed = idempotent.runOnce(eventId, QUEUE, () -> handle(type, p, eventId));
            log.info("Event {} {} {}", type, eventId, processed ? "đã xử lý" : "trùng, bỏ qua");
        } finally {
            CorrelationId.clear();
        }
    }

    private void handle(String type, JsonNode p, UUID eventId) {
        UUID orderId = UUID.fromString(p.path("orderId").asString());
        switch (type) {
            case EventTypes.ORDER_CREATED -> payments.createForOrder(new OrderCreated(orderId,
                    p.path("orderCode").asString(), UUID.fromString(p.path("customerId").asString()),
                    p.path("amount").asLong(), p.path("currency").asString("VND"),
                    p.hasNonNull("expiresAt") ? Instant.parse(p.path("expiresAt").asString()) : null));
            case EventTypes.ORDER_CANCELLED -> payments.onOrderCancelled(orderId,
                    p.path("refundRequired").asBoolean(false), p.path("reason").asString(""), eventId);
            default -> log.warn("Bỏ qua event không hỗ trợ: {}", type);
        }
    }
}
