package com.omni.payment.service;


import com.omni.payment.repository.WebhookEventRepository;
import com.omni.payment.service.PaymentService.Outcome;
import com.omni.payment.service.PaymentService.WebhookResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Xử lý webhook ĐÃ xác thực chữ ký, trong MỘT transaction:
 * ghi webhook_events (chống trùng) + cập nhật payment + outbox payment.*.
 * Lỗi giữa chừng → rollback cả dòng webhook_events → provider gửi lại vẫn xử lý được.
 */
@Service
public class WebhookProcessor {

    public enum Result { PROCESSED, DUPLICATE, IGNORED, AMOUNT_MISMATCH, PAYMENT_NOT_FOUND }

    private final WebhookEventRepository webhookEvents;
    private final PaymentService payments;

    public WebhookProcessor(WebhookEventRepository webhookEvents, PaymentService payments) {
        this.webhookEvents = webhookEvents;
        this.payments = payments;
    }

    @Transactional
    public Result process(String provider, String providerEventId, String eventType, String rawPayload,
                          WebhookResult result) {
        Optional<UUID> rowId = webhookEvents.insertIfNew(provider, providerEventId, eventType, rawPayload,
                result.paymentId());
        if (rowId.isEmpty()) {
            return Result.DUPLICATE;
        }
        Outcome outcome = payments.applyWebhook(result);
        switch (outcome) {
            case APPLIED -> webhookEvents.finish(rowId.get(), "PROCESSED", null);
            case IGNORED -> webhookEvents.finish(rowId.get(), "IGNORED", "Giao dịch đã ở trạng thái cuối");
            case NOT_FOUND -> webhookEvents.finish(rowId.get(), "IGNORED", "Không tìm thấy giao dịch");
            case AMOUNT_MISMATCH -> webhookEvents.finish(rowId.get(), "FAILED", "Số tiền không khớp");
        }
        return switch (outcome) {
            case APPLIED -> Result.PROCESSED;
            case IGNORED -> Result.IGNORED;
            case NOT_FOUND -> Result.PAYMENT_NOT_FOUND;
            case AMOUNT_MISMATCH -> Result.AMOUNT_MISMATCH;
        };
    }
}
