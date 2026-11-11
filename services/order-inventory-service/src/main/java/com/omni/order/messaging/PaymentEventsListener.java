package com.omni.order.messaging;

import com.omni.common.event.EventTypes;
import com.omni.common.inbox.IdempotentConsumer;
import com.omni.common.web.CorrelationId;
import com.omni.order.service.OrderLifecycleService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * Nhận kết quả thanh toán từ Payment (queue order.payment-events).
 * <ul>
 *   <li>At-least-once: cùng 1 event có thể tới nhiều lần → IdempotentConsumer (bảng processed_events)
 *       đảm bảo chỉ xử lý 1 lần; ghi processed_events + đổi đơn trong CÙNG transaction.</li>
 *   <li>Xử lý lỗi → ném exception → Spring AMQP thử lại 3 lần → vẫn lỗi thì sang order.payment-events.dlq.</li>
 * </ul>
 * Payload: payment.succeeded {orderId, paymentId, amount}, payment.failed {orderId, paymentId, reason},
 * refund.completed {orderId, refundId, amount, fullyRefunded}.
 */
@Component
public class PaymentEventsListener {

    public static final String QUEUE = "order.payment-events";
    private static final Logger log = LoggerFactory.getLogger(PaymentEventsListener.class);

    private final ObjectMapper objectMapper;
    private final IdempotentConsumer idempotent;
    private final OrderLifecycleService lifecycle;

    public PaymentEventsListener(ObjectMapper objectMapper, IdempotentConsumer idempotent,
                                 OrderLifecycleService lifecycle) {
        this.objectMapper = objectMapper;
        this.idempotent = idempotent;
        this.lifecycle = lifecycle;
    }

    @RabbitListener(queues = QUEUE)
    public void onMessage(Message message) {
        JsonNode envelope = objectMapper.readTree(message.getBody());
        UUID eventId = UUID.fromString(envelope.path("eventId").asString());
        String type = envelope.path("eventType").asString();
        JsonNode payload = envelope.path("payload");
        CorrelationId.set(envelope.path("correlationId").asString(null));
        try {
            boolean processed = idempotent.runOnce(eventId, QUEUE, () -> handle(type, payload));
            log.info("Event {} {} {}", type, eventId, processed ? "đã xử lý" : "trùng, bỏ qua");
        } finally {
            CorrelationId.clear();
        }
    }

    private void handle(String type, JsonNode p) {
        UUID orderId = UUID.fromString(p.path("orderId").asString());
        switch (type) {
            case EventTypes.PAYMENT_SUCCEEDED -> lifecycle.onPaymentSucceeded(orderId, p.path("amount").asLong());
            case EventTypes.PAYMENT_FAILED -> lifecycle.onPaymentFailed(orderId, p.path("reason").asString(""));
            case EventTypes.REFUND_COMPLETED -> lifecycle.onRefundCompleted(orderId,
                    p.path("fullyRefunded").asBoolean(true));
            default -> log.warn("Bỏ qua event không hỗ trợ: {}", type);
        }
    }
}
