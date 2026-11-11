package com.omni.payment.service;


import com.omni.payment.entity.Payment;
import com.omni.common.event.EventTypes;
import com.omni.common.outbox.OutboxService;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Event của Payment ghi qua outbox (cùng transaction). Hợp đồng với Order:
 * <pre>
 * payment.succeeded {orderId, orderCode, paymentId, amount, currency}
 * payment.failed    {orderId, orderCode, paymentId, reason}
 * refund.completed  {orderId, orderCode, paymentId, refundId, amount, refundedTotal, fullyRefunded}
 * </pre>
 */
@Component
public class PaymentEvents {

    private final OutboxService outbox;

    public PaymentEvents(OutboxService outbox) {
        this.outbox = outbox;
    }

    public void succeeded(Payment p) {
        Map<String, Object> m = base(p);
        m.put("amount", p.getAmount());
        m.put("currency", p.getCurrency());
        outbox.append("Payment", p.getId(), EventTypes.PAYMENT_SUCCEEDED, m);
    }

    public void failed(Payment p, String reason) {
        Map<String, Object> m = base(p);
        m.put("reason", reason == null ? "" : reason);
        outbox.append("Payment", p.getId(), EventTypes.PAYMENT_FAILED, m);
    }

    public void refundCompleted(Payment p, UUID refundId, long amount) {
        Map<String, Object> m = base(p);
        m.put("refundId", refundId);
        m.put("amount", amount);
        m.put("refundedTotal", p.getRefundedAmount());
        m.put("fullyRefunded", p.getRefundedAmount() >= p.getAmount());
        outbox.append("Payment", p.getId(), EventTypes.REFUND_COMPLETED, m);
    }

    private static Map<String, Object> base(Payment p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderId", p.getOrderId());
        m.put("orderCode", p.getOrderCode());
        m.put("paymentId", p.getId());
        return m;
    }
}
