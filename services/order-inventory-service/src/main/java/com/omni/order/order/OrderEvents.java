package com.omni.order.order;

import com.omni.common.event.EventTypes;
import com.omni.common.outbox.OutboxService;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ghi event của Order vào outbox (cùng transaction với thay đổi đơn). Hợp đồng payload:
 * <pre>
 * order.created   {orderId, orderCode, customerId, contactEmail, amount, currency, expiresAt, items[{skuId, skuCode, productName, quantity, unitPrice}]}
 * order.confirmed {orderId, orderCode, customerId, contactEmail, amount, currency}
 * order.cancelled {orderId, orderCode, customerId, contactEmail, amount, currency, reason, refundRequired}
 * </pre>
 */
@Component
public class OrderEvents {

    private final OutboxService outbox;

    public OrderEvents(OutboxService outbox) {
        this.outbox = outbox;
    }

    public void created(Order o, List<OrderItem> items) {
        Map<String, Object> p = base(o);
        p.put("expiresAt", o.getReservationExpiresAt().toString());
        p.put("items", items.stream().map(i -> Map.of(
                "skuId", i.getSkuId(), "skuCode", i.getSkuCode(), "productName", i.getProductName(),
                "quantity", i.getQuantity(), "unitPrice", i.getUnitPrice())).toList());
        outbox.append("Order", o.getId(), EventTypes.ORDER_CREATED, p);
    }

    public void confirmed(Order o) {
        outbox.append("Order", o.getId(), EventTypes.ORDER_CONFIRMED, base(o));
    }

    public void cancelled(Order o, String reason, boolean refundRequired) {
        Map<String, Object> p = base(o);
        p.put("reason", reason == null ? "" : reason);
        p.put("refundRequired", refundRequired);
        outbox.append("Order", o.getId(), EventTypes.ORDER_CANCELLED, p);
    }

    private static Map<String, Object> base(Order o) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("orderId", o.getId());
        p.put("orderCode", o.getOrderCode());
        p.put("customerId", o.getCustomerId());
        p.put("contactEmail", o.getContactEmail());
        p.put("amount", o.getGrandTotal());
        p.put("currency", o.getCurrency());
        p.put("occurredAt", Instant.now().toString());
        return p;
    }
}
