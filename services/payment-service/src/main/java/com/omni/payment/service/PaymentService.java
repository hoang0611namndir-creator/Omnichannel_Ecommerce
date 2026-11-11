package com.omni.payment.service;


import com.omni.payment.entity.Payment;
import com.omni.payment.entity.PaymentStatus;
import com.omni.payment.repository.PaymentJournal;
import com.omni.payment.repository.PaymentRepository;
import com.omni.payment.repository.PaymentJournal.Source;
import com.omni.payment.provider.PaymentProviderAdapter;
import com.omni.payment.provider.PaymentProviderAdapter.CheckoutSession;
import com.omni.payment.provider.PaymentProviderAdapter.RefundResult;
import com.omni.payment.entity.Refund;
import com.omni.payment.repository.RefundRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import com.omni.common.api.BusinessException;
import com.omni.common.api.CommonErrorCode;
import com.omni.common.audit.AuditLogger;
import com.omni.payment.exception.PaymentErrorCode;
import java.util.List;
import java.util.Map;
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
    private final AuditLogger audit;

    public PaymentService(PaymentRepository payments, RefundRepository refunds, PaymentJournal journal,
                          PaymentEvents events, PaymentProviderAdapter provider,
                          @Value("${omni.payment.ttl}") Duration ttl, AuditLogger audit) {
        this.audit = audit;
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
        executeRefund(p, amount, reason, idempotencyKey, requestedBy, requestedByType);
    }

    // ---------------------------------------------------------------- hoàn tiền thủ công (FINANCE_STAFF)

    public record ManualRefundResult(Refund refund, boolean replayed) {
    }

    /**
     * FR-PAY-014..017: nhân viên tài chính hoàn tiền toàn phần (amount = null) hoặc một phần.
     * <ul>
     *   <li>Idempotent theo header Idempotency-Key: gửi lại cùng key + cùng nội dung → trả refund cũ;
     *       cùng key khác nội dung → 409 IDEMPOTENCY_KEY_REUSED.</li>
     *   <li>Tổng tiền hoàn lũy kế không vượt số đã thu (khóa dòng payment khi kiểm tra).</li>
     *   <li>Bắt buộc lý do; lưu người yêu cầu + audit trước/sau.</li>
     *   <li>Dùng được để can thiệp khi hoàn tiền tự động lỗi (REFUND_PENDING).</li>
     * </ul>
     */
    @Transactional
    public ManualRefundResult manualRefund(UUID paymentId, Long requestedAmount, String reason, String key,
                                           UUID staffId) {
        if (key == null || key.isBlank() || key.length() > 80) {
            throw new BusinessException(PaymentErrorCode.IDEMPOTENCY_KEY_REQUIRED);
        }
        String idemKey = "manual:" + key.trim();
        Payment p = payments.lockById(paymentId)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.PAYMENT_NOT_FOUND));
        Refund existing = refunds.findByIdempotencyKey(idemKey).orElse(null);
        if (existing != null) {
            boolean same = existing.getPaymentId().equals(paymentId)
                    && (requestedAmount == null || requestedAmount == existing.getAmount());
            if (!same) {
                throw new BusinessException(CommonErrorCode.IDEMPOTENCY_KEY_REUSED);
            }
            return new ManualRefundResult(existing, true);
        }
        long remaining = p.getAmount() - p.getRefundedAmount();
        if (!p.getStatus().isPaid() || remaining <= 0) {
            throw new BusinessException(PaymentErrorCode.PAYMENT_NOT_REFUNDABLE, null,
                    Map.of("status", p.getStatus()));
        }
        long amount = requestedAmount == null ? remaining : requestedAmount;
        if (amount <= 0 || amount > remaining) {
            throw new BusinessException(PaymentErrorCode.REFUND_EXCEEDS_PAID, null,
                    Map.of("requested", amount, "refundable", remaining));
        }
        Map<String, Object> before = Map.of("status", p.getStatus(), "refundedAmount", p.getRefundedAmount());
        Refund r = executeRefund(p, amount, reason, idemKey, staffId, "STAFF");
        audit.log(staffId, "REFUND_REQUESTED", "Payment", p.getId(), before,
                Map.of("status", p.getStatus(), "refundedAmount", p.getRefundedAmount(), "refundId", r.getId(),
                        "amount", amount, "refundStatus", r.getStatus(), "reason", r.getReason()), null);
        return new ManualRefundResult(r, false);
    }

    @Transactional(readOnly = true)
    public List<Refund> refundsOf(UUID paymentId) {
        return refunds.findByPaymentIdOrderByCreatedAt(paymentId);
    }

    private Refund executeRefund(Payment p, long amount, String reason, String idempotencyKey, UUID requestedBy,
                                 String requestedByType) {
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
            journal.record(p.getId(), from, PaymentStatus.REFUND_PENDING, source(requestedByType), r.getId().toString());
            log.error("Hoàn tiền {} thất bại: {} — cần xử lý tay", r.getId(), result.error());
            return r;
        }
        r.setStatus("SUCCEEDED");
        r.setProviderRef(result.providerRef());
        r.setCompletedAt(Instant.now());
        p.setRefundedAmount(p.getRefundedAmount() + amount);
        p.setStatus(p.getRefundedAmount() >= p.getAmount() ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED);
        payments.saveAndFlush(p);
        journal.record(p.getId(), from, p.getStatus(), source(requestedByType), r.getId().toString());
        events.refundCompleted(p, r.getId(), amount);
        return r;
    }

    private static Source source(String requestedByType) {
        return "STAFF".equals(requestedByType) ? Source.STAFF : Source.SYSTEM;
    }

    private static String truncate(String s) {
        return s == null || s.length() <= 255 ? s : s.substring(0, 255);
    }
}
