package com.omni.payment.payment;

import com.omni.common.api.BusinessException;
import com.omni.common.api.PageResponse;
import com.omni.common.security.AuthUser;
import com.omni.common.security.Roles;
import com.omni.payment.PaymentErrorCode;
import com.omni.payment.payment.PaymentJournal.Entry;
import com.omni.payment.provider.MockGatewaySimulator;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaymentRepository payments;
    private final PaymentJournal journal;
    private final ObjectProvider<MockGatewaySimulator> simulator;

    public PaymentController(PaymentRepository payments, PaymentJournal journal,
                             ObjectProvider<MockGatewaySimulator> simulator) {
        this.payments = payments;
        this.journal = journal;
        this.simulator = simulator;
    }

    public record PaymentView(UUID id, UUID orderId, String orderCode, long amount, String currency, String provider,
                              PaymentStatus status, String checkoutUrl, Instant expiresAt, Instant succeededAt,
                              long refundedAmount, String failureReason, Instant createdAt, List<Entry> history) {
    }

    /**
     * Giao dịch mới nhất của đơn. Giao dịch được tạo bất đồng bộ từ order.created nên ngay sau khi đặt hàng
     * có thể chưa có (404) — FE thử lại sau ~0,5 s.
     */
    @GetMapping("/orders/{orderId}")
    @Transactional(readOnly = true)
    public PaymentView byOrder(@PathVariable UUID orderId) {
        Payment p = payments.findFirstByOrderIdOrderByAttemptNoDesc(orderId)
                .filter(this::canView)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.PAYMENT_NOT_FOUND));
        return view(p);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public PaymentView get(@PathVariable UUID id) {
        return view(payments.findById(id).filter(this::canView)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.PAYMENT_NOT_FOUND)));
    }

    /** FINANCE_STAFF, ADMIN (xem SecurityConfig). */
    @GetMapping
    @Transactional(readOnly = true)
    public PageResponse<PaymentView> list(@RequestParam(required = false) PaymentStatus status,
                                          @RequestParam(defaultValue = "0") @Min(0) int page,
                                          @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        PageRequest pr = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<Payment> result = status == null ? payments.findAll(pr) : payments.findByStatus(status, pr);
        return PageResponse.of(result.getContent().stream().map(this::view).toList(), page, size,
                result.getTotalElements());
    }

    /**
     * Trang /mock-pay bấm "Thành công"/"Thất bại" → cổng giả gửi webhook có ký về server (~1 s sau).
     * Chỉ chủ đơn, chỉ khi PAYMENT_PROVIDER=MOCK, chỉ giao dịch đang PENDING.
     */
    @PostMapping("/{id}/mock/{result}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Transactional(readOnly = true)
    public Map<String, String> mockPay(@PathVariable UUID id, @PathVariable String result) {
        MockGatewaySimulator sim = simulator.getIfAvailable();
        if (sim == null) {
            throw new BusinessException(PaymentErrorCode.MOCK_DISABLED);
        }
        Payment p = payments.findById(id)
                .filter(x -> x.getCustomerId() != null && x.getCustomerId().equals(AuthUser.current().id()))
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.PAYMENT_NOT_FOUND));
        if (p.getStatus() != PaymentStatus.PENDING) {
            throw new BusinessException(PaymentErrorCode.PAYMENT_NOT_PENDING);
        }
        boolean success = switch (result) {
            case "success" -> true;
            case "fail" -> false;
            default -> throw new BusinessException(PaymentErrorCode.INVALID_WEBHOOK, "result phải là success hoặc fail");
        };
        String eventId = sim.sendAsync(p.getId(), p.getAmount(), success, null);
        return Map.of("message", "Cổng giả đang gửi kết quả về hệ thống", "webhookEventId", eventId);
    }

    private boolean canView(Payment p) {
        AuthUser u = AuthUser.current();
        return u.hasRole(Roles.FINANCE_STAFF) || u.hasRole(Roles.ADMIN) || u.hasRole(Roles.ORDER_STAFF)
                || (p.getCustomerId() != null && p.getCustomerId().equals(u.id()));
    }

    private PaymentView view(Payment p) {
        return new PaymentView(p.getId(), p.getOrderId(), p.getOrderCode(), p.getAmount(), p.getCurrency(),
                p.getProvider(), p.getStatus(), p.getCheckoutUrl(), p.getExpiresAt(), p.getSucceededAt(),
                p.getRefundedAmount(), p.getFailureReason(), p.getCreatedAt(), journal.find(p.getId()));
    }
}
