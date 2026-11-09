package com.omni.payment.payment;

/**
 * PENDING → SUCCEEDED (webhook) → REFUNDED (hoàn tiền)
 * PENDING → FAILED (webhook) | EXPIRED (đơn bị hủy / hết hạn trước khi trả tiền)
 * EXPIRED/FAILED → SUCCEEDED vẫn chấp nhận nếu provider báo đã thu tiền (webhook là nguồn sự thật) —
 * Order thấy đơn đã hủy sẽ yêu cầu hoàn tiền.
 */
public enum PaymentStatus {
    PENDING,
    SUCCEEDED,
    FAILED,
    EXPIRED,
    REFUND_PENDING,
    PARTIALLY_REFUNDED,
    REFUNDED;

    public boolean isPaid() {
        return this == SUCCEEDED || this == REFUND_PENDING || this == PARTIALLY_REFUNDED || this == REFUNDED;
    }
}
