package com.omni.payment.payment;

import com.omni.payment.payment.PaymentJournal.Source;
import com.omni.payment.provider.PaymentProviderAdapter;
import com.omni.payment.provider.PaymentProviderAdapter.CheckoutSession;
import com.omni.payment.provider.PaymentProviderAdapter.RefundResult;
import com.omni.payment.refund.Refund;
import com.omni.payment.refund.RefundRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Saga phía Payment:
 * <pre>
 * order.created    → tạo giao dịch PENDING + phiên thanh toán ở provider
 * webhook SUCCESS  → SUCCEEDED + payment.succeeded   (Order commit kho, CONFIRMED)
 * webhook FAILED   → FAILED    + payment.failed      (Order nhả kho, CANCELLED)
 * order.cancelled{refundRequired=false} → PENDING thành EXPIRED (không còn chờ tiền)
 * order.cancelled{refundRequired=true}  → hoàn tiền → REFUNDED + refund.completed (hành động bù)
 * </pre>
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    public record OrderCreated(UUID orderId, String orderCode, UUID customerId, long amount, String currency,
                               Instant expiresAt) {
    }

    /** Kết quả webhook đã xác thực chữ ký, đã chống trùng. */
    public record WebhookResult(UUID paymentId, boolean success, long amount, String providerRef, String reason,
                                String webhookEventId) {
    }

    public enum Outcome { APPLIED, IGNORED, AMOUNT_MISMATCH, NOT_FOUND }

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final PaymentJournal journal;
    private final PaymentEvents events;
    private final PaymentProviderAdapter provider;
    private final Duration ttl;

    public PaymentService(PaymentRepository payments, RefundRepository refunds, PaymentJournal journal,
                          PaymentEvents events, PaymentProviderAdapter provider,
                          @Value("${omni.payment.ttl}") Duration ttl) {
        this.payments = payments;
        this.refunds = refunds;
        this.journal = journal;
        this.events = events;
        this.provider = provider;
        this.ttl = ttl;
    }

    // ---------------------------------------------------------------- order.created

    @Transactional
    public void createForOrder(OrderCreated e) {
        if (payments.existsByOrderId(e.orderId())) {
            log.info("Đơn {} đã có giao dịch, bỏ qua order.created", e.orderId());
            return;
        }
        Payment p = new Payment();
        p.setOrderId(e.orderId());
        p.setOrderCode(e.orderCode());
        p.setCustomerId(e.customerId());
        p.setAmount(e.amount());
        p.setCurrency(e.currency() == null ? "VND" : e.currency());
        p.setProvider(provider.name());
        p.setExpiresAt(e.expiresAt() != null ? e.expiresAt() : Instant.now().plus(ttl));
        payments.saveAndFlush(p); // cần id trước khi tạo phiên thanh toán

        CheckoutSession session = provider.createCheckout(p);
        p.setCheckoutUrl(session.checkoutUrl());
        p.setProviderRef(session.providerRef());
        payments.saveAndFlush(p);
        journal.record(p.getId(), null, PaymentStatus.PENDING, Source.SYSTEM, e.orderId().toString());
    }

    // ---------------------------------------------------------------- webhook (nguồn sự thật)

    @Transactional
    public Outcome applyWebhook(WebhookResult w) {
        Payment p = payments.lockById(w.paymentId()).orElse(null);
        if (p == null) {
            return Outcome.NOT_FOUND;
        }
        // Đối chiếu số tiền với số đã lưu từ order.created — không tin số tiền client/redirect gửi
        if (w.amount() != p.getAmount()) {
            log.error("Webhook {} số tiền {} khác giao dịch {} ({})", w.webhookEventId(), w.amount(), p.getId(), p.getAmount());
            return Outcome.AMOUNT_MISMATCH;
        }
        PaymentStatus from = p.getStatus();
        if (w.success()) {
            if (from.isPaid()) {
                return Outcome.IGNORED; // đã ghi nhận thu tiền trước đó
            }
            // PENDING bình thường; EXPIRED/FAILED nghĩa là tiền về muộn — vẫn ghi nhận vì provider đã thu tiền,
            // Order sẽ thấy đơn đã hủy và yêu cầu hoàn tiền.
            p.setStatus(PaymentStatus.SUCCEEDED);
            p.setSucceededAt(Instant.now());
            p.setFailureReason(null);
            if (w.providerRef() != null) {
                p.setProviderRef(w.providerRef());
            }
            payments.saveAndFlush(p);
            journal.record(p.getId(), from, PaymentStatus.SUCCEEDED, Source.WEBHOOK, w.webhookEventId());
            events.succeeded(p);
            return Outcome.APPLIED;
        }
        if (from != PaymentStatus.PENDING) {
            return Outcome.IGNORED;
        }
        p.setStatus(PaymentStatus.FAILED);
        p.setFailureReason(truncate(w.reason() == null ? "Thanh toán thất bại" : w.reason()));
        payments.saveAndFlush(p);
        journal.record(p.getId(), from, PaymentStatus.FAILED, Source.WEBHOOK, w.webhookEventId());
        events.failed(p, p.getFailureReason());
        return Outcome.APPLIED;
    }

    // ---------------------------------------------------------------- order.cancelled

    /**
     * @param eventId eventId của order.cancelled — dùng làm idempotency_key của refund,
     *                nên dù event bị gửi lại cũng không hoàn tiền 2 lần.
     */
    @Transactional
    public void onOrderCancelled(UUID orderId, boolean refundRequired, String reason, UUID eventId) {
        for (Payment p : payments.lockByOrder(orderId)) {
            if (p.getStatus() == PaymentStatus.PENDING) {
                p.setStatus(PaymentStatus.EXPIRED);
                p.setFailureReason(truncate("Đơn đã hủy: " + reason));
                payments.saveAndFlush(p);
                journal.record(p.getId(), PaymentStatus.PENDING, PaymentStatus.EXPIRED, Source.SYSTEM, eventId.toString());
            } else if (p.getStatus() == PaymentStatus.SUCCEEDED && refundRequired) {
                refundFull(p, reason, "order-cancelled:" + eventId, null, "SYSTEM");
            }
        }
    }

    private void refundFull(Payment p, String reason, String idempotencyKey, UUID requestedBy, String requestedByType) {
        if (refunds.findByIdempotencyKey(idempotencyKey).isPresent()) {
            return;
        }
        long amount = p.getAmount() - p.getRefundedAmount();
        if (amount <= 0) {
            return;
        }
        Refund r = new Refund();
        r.setPaymentId(p.getId());
        r.setOrderId(p.getOrderId());
        r.setAmount(amount);
        r.setReason(truncate(reason == null || reason.isBlank() ? "Hủy đơn" : reason));
        r.setIdempotencyKey(idempotencyKey);
        r.setRequestedBy(requestedBy);
        r.setRequestedByType(requestedByType);
        r.setStatus("PROCESSING");
        refunds.saveAndFlush(r);

        PaymentStatus from = p.getStatus();
        RefundResult result = provider.refund(p, amount, r.getReason());
        if (!result.success()) {
            r.setStatus("FAILED");
            r.setFailureReason(truncate(result.error()));
            p.setStatus(PaymentStatus.REFUND_PENDING);
            payments.saveAndFlush(p);
            journal.record(p.getId(), from, PaymentStatus.REFUND_PENDING, Source.SYSTEM, r.getId().toString());
            log.error("Hoàn tiền {} thất bại: {} — cần xử lý tay", r.getId(), result.error());
            return;
        }
        r.setStatus("SUCCEEDED");
        r.setProviderRef(result.providerRef());
        r.setCompletedAt(Instant.now());
        p.setRefundedAmount(p.getRefundedAmount() + amount);
        p.setStatus(p.getRefundedAmount() >= p.getAmount() ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED);
        payments.saveAndFlush(p);
        journal.record(p.getId(), from, p.getStatus(), Source.SYSTEM, r.getId().toString());
        events.refundCompleted(p, r.getId(), amount);
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 255 ? s : s.substring(0, 255);
    }
}
