package com.omni.order.order;

import com.omni.common.api.BusinessException;
import com.omni.common.audit.AuditLogger;
import com.omni.order.OrderErrorCode;
import com.omni.order.inventory.InventoryService;
import com.omni.order.order.OrderHistoryRepository.Actor;
import com.omni.order.saga.SagaRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Mọi chuyển trạng thái sau khi tạo đơn. Hàm nào cũng KHÓA dòng đơn trước (lockById) nên các tình huống
 * chạy đua — khách bấm hủy đúng lúc thanh toán về, job hết hạn chạy cùng lúc webhook — được xử lý tuần tự.
 * <p>
 * Saga PLACE_ORDER phía Order:
 * <pre>
 * payment.succeeded → commit kho, CONFIRMED, order.confirmed            (saga COMPLETED)
 * payment.failed    → nhả kho, CANCELLED, order.cancelled              (bù — saga COMPENSATED)
 * hết hạn 15 phút   → nhả kho (EXPIRED), CANCELLED, order.cancelled    (bù — saga COMPENSATED)
 * khách hủy PENDING → nhả kho, CANCELLED, order.cancelled              (bù — saga COMPENSATED)
 * khách hủy CONFIRMED → trả hàng về kho, CANCELLED, order.cancelled{refundRequired} → Payment hoàn tiền
 * thanh toán về SAU khi đơn đã hủy → order.cancelled{refundRequired} → Payment hoàn tiền
 * </pre>
 */
@Service
public class OrderLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(OrderLifecycleService.class);

    private final OrderRepository orders;
    private final InventoryService inventory;
    private final OrderHistoryRepository history;
    private final SagaRepository sagas;
    private final OrderEvents events;
    private final AuditLogger audit;

    public OrderLifecycleService(OrderRepository orders, InventoryService inventory, OrderHistoryRepository history,
                                 SagaRepository sagas, OrderEvents events, AuditLogger audit) {
        this.orders = orders;
        this.inventory = inventory;
        this.history = history;
        this.sagas = sagas;
        this.events = events;
        this.audit = audit;
    }

    // ---------------------------------------------------------------- hủy đơn

    /** Khách hủy đơn của mình (PENDING hoặc CONFIRMED). */
    @Transactional
    public Order cancelByCustomer(UUID orderId, UUID customerId, String reason) {
        Order o = lock(orderId);
        if (!o.getCustomerId().equals(customerId)) {
            throw new BusinessException(OrderErrorCode.ORDER_NOT_FOUND);
        }
        return cancel(o, Actor.CUSTOMER, customerId, reasonOr(reason, "Khách hủy đơn"), "RELEASED");
    }

    @Transactional
    public Order cancelByStaff(UUID orderId, UUID staffId, String reason) {
        Order o = cancel(lock(orderId), Actor.STAFF, staffId, reasonOr(reason, "Nhân viên hủy đơn"), "RELEASED");
        audit.log(staffId, "ORDER_CANCELLED", "Order", orderId, null, Map.of("reason", o.getCancelReason()), null);
        return o;
    }

    /** Job hết hạn giữ kho gọi (đơn đã được khóa sẵn trong cùng transaction). */
    @Transactional
    public void expire(Order o) {
        if (o.getStatus() != OrderStatus.PENDING) {
            return;
        }
        o.setPaymentStatus("EXPIRED");
        cancel(o, Actor.SYSTEM, null, "Hết thời gian giữ hàng, chưa thanh toán", "EXPIRED");
    }

    private Order cancel(Order o, Actor actor, UUID actorId, String reason, String releaseStatus) {
        OrderStatus from = o.getStatus();
        if (!from.customerCancellable()) {
            throw new BusinessException(OrderErrorCode.ORDER_NOT_CANCELLABLE);
        }
        boolean paid = from == OrderStatus.CONFIRMED;
        if (paid) {
            inventory.returnForOrder(o.getId(), reason);
            o.setPaymentStatus("REFUND_PENDING");
        } else {
            inventory.releaseForOrder(o.getId(), releaseStatus, reason);
            sagas.finish(o.getId(), "COMPENSATED", actor == Actor.SYSTEM ? "RESERVATION_EXPIRED" : "CANCELLED", reason);
        }
        o.setStatus(OrderStatus.CANCELLED);
        o.setCancelledAt(Instant.now());
        o.setCancelReason(reason);
        o.setCancelledBy(actorId);
        orders.saveAndFlush(o);
        history.record(o.getId(), from, OrderStatus.CANCELLED, reason, actor, actorId);
        events.cancelled(o, reason, paid);
        return o;
    }

    // ---------------------------------------------------------------- kết quả thanh toán (từ Payment)

    @Transactional
    public void onPaymentSucceeded(UUID orderId, long amount) {
        Order o = orders.lockById(orderId).orElse(null);
        if (o == null) {
            log.warn("payment.succeeded cho đơn không tồn tại {}", orderId);
            return;
        }
        switch (o.getStatus()) {
            case PENDING -> {
                if (amount != o.getGrandTotal()) {
                    // Payment đã đối chiếu số tiền; lệch ở đây = lỗi tích hợp → không tự xác nhận, cần người xử lý
                    log.error("Đơn {} nhận thanh toán {} khác tổng tiền {}", orderId, amount, o.getGrandTotal());
                    sagas.finish(orderId, "MANUAL_INTERVENTION", "AMOUNT_MISMATCH",
                            "paid=" + amount + ", expected=" + o.getGrandTotal());
                    return;
                }
                inventory.commitForOrder(orderId);
                o.setStatus(OrderStatus.CONFIRMED);
                o.setPaymentStatus("SUCCEEDED");
                o.setConfirmedAt(Instant.now());
                orders.saveAndFlush(o);
                history.record(orderId, OrderStatus.PENDING, OrderStatus.CONFIRMED, "Thanh toán thành công",
                        Actor.SYSTEM, null);
                sagas.finish(orderId, "COMPLETED", "PAYMENT_SUCCEEDED", null);
                events.confirmed(o);
            }
            case CANCELLED -> {
                // Tiền về sau khi đơn đã hủy (hết hạn / khách hủy) → bù bằng hoàn tiền
                if (!"REFUND_PENDING".equals(o.getPaymentStatus()) && !"REFUNDED".equals(o.getPaymentStatus())) {
                    o.setPaymentStatus("REFUND_PENDING");
                    orders.saveAndFlush(o);
                    events.cancelled(o, "Thanh toán đến sau khi đơn đã hủy — hoàn tiền", true);
                    log.warn("Đơn {} đã hủy nhưng nhận thanh toán → yêu cầu hoàn tiền", orderId);
                }
            }
            default -> log.info("Bỏ qua payment.succeeded cho đơn {} đang ở {}", orderId, o.getStatus());
        }
    }

    @Transactional
    public void onPaymentFailed(UUID orderId, String reason) {
        Order o = orders.lockById(orderId).orElse(null);
        if (o == null || o.getStatus() != OrderStatus.PENDING) {
            return; // đơn đã hủy/đã xác nhận → không làm gì (event trễ hoặc trùng)
        }
        String why = "Thanh toán thất bại" + (reason == null || reason.isBlank() ? "" : ": " + reason);
        o.setPaymentStatus("FAILED");
        inventory.releaseForOrder(orderId, "RELEASED", why);
        sagas.finish(orderId, "COMPENSATED", "PAYMENT_FAILED", why);
        o.setStatus(OrderStatus.CANCELLED);
        o.setCancelledAt(Instant.now());
        o.setCancelReason(why);
        orders.saveAndFlush(o);
        history.record(orderId, OrderStatus.PENDING, OrderStatus.CANCELLED, why, Actor.SYSTEM, null);
        events.cancelled(o, why, false);
    }

    @Transactional
    public void onRefundCompleted(UUID orderId) {
        orders.lockById(orderId).ifPresent(o -> {
            o.setPaymentStatus("REFUNDED");
            orders.saveAndFlush(o);
        });
    }

    // ---------------------------------------------------------------- vận hành (ORDER_STAFF)

    @Transactional
    public Order ship(UUID orderId, UUID staffId) {
        return staffTransition(orderId, staffId, OrderStatus.CONFIRMED, OrderStatus.SHIPPING, "Đã giao cho vận chuyển");
    }

    @Transactional
    public Order complete(UUID orderId, UUID staffId) {
        return staffTransition(orderId, staffId, OrderStatus.SHIPPING, OrderStatus.COMPLETED, "Giao hàng thành công");
    }

    private Order staffTransition(UUID orderId, UUID staffId, OrderStatus from, OrderStatus to, String reason) {
        Order o = lock(orderId);
        if (o.getStatus() != from) {
            throw new BusinessException(OrderErrorCode.INVALID_STATUS_TRANSITION, null,
                    Map.of("current", o.getStatus(), "required", from));
        }
        o.setStatus(to);
        orders.saveAndFlush(o);
        history.record(orderId, from, to, reason, Actor.STAFF, staffId);
        audit.log(staffId, "ORDER_STATUS_CHANGED", "Order", orderId, Map.of("status", from), Map.of("status", to), null);
        return o;
    }

    private Order lock(UUID orderId) {
        return orders.lockById(orderId).orElseThrow(() -> new BusinessException(OrderErrorCode.ORDER_NOT_FOUND));
    }

    private static String reasonOr(String reason, String fallback) {
        return reason == null || reason.isBlank() ? fallback : reason.trim();
    }
}
