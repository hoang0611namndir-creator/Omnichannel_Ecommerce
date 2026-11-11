package com.omni.payment.exception;

import com.omni.common.api.ErrorCode;
import org.springframework.http.HttpStatus;

public enum PaymentErrorCode implements ErrorCode {
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy giao dịch thanh toán"),
    INVALID_SIGNATURE(HttpStatus.UNAUTHORIZED, "Chữ ký webhook không hợp lệ"),
    WEBHOOK_EXPIRED(HttpStatus.BAD_REQUEST, "Webhook quá cũ hoặc thời gian không hợp lệ (chống replay)"),
    INVALID_WEBHOOK(HttpStatus.BAD_REQUEST, "Nội dung webhook không hợp lệ"),
    AMOUNT_MISMATCH(HttpStatus.BAD_REQUEST, "Số tiền webhook không khớp số tiền giao dịch"),
    PAYMENT_NOT_PENDING(HttpStatus.CONFLICT, "Giao dịch không còn ở trạng thái chờ thanh toán"),
    MOCK_DISABLED(HttpStatus.NOT_FOUND, "Cổng thanh toán giả không được bật"),
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST, "Thiếu header Idempotency-Key (tối đa 80 ký tự)"),
    PAYMENT_NOT_REFUNDABLE(HttpStatus.CONFLICT, "Giao dịch chưa thu tiền hoặc đã hoàn hết, không thể hoàn tiền"),
    REFUND_EXCEEDS_PAID(HttpStatus.UNPROCESSABLE_CONTENT, "Số tiền hoàn phải lớn hơn 0 và không vượt số tiền còn có thể hoàn");

    private final HttpStatus status;
    private final String defaultMessage;

    PaymentErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    @Override
    public String code() {
        return name();
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String defaultMessage() {
        return defaultMessage;
    }
}
