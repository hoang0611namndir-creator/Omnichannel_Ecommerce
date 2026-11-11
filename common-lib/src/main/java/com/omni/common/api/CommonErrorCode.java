package com.omni.common.api;

import org.springframework.http.HttpStatus;

/**
 * Mã lỗi dùng chung cho mọi service — khớp Phụ lục B của SRS. Service tự định nghĩa mã chi tiết hơn
 * (vd. ORDER_NOT_FOUND, QUANTITY_EXCEEDS_LIMIT) nhưng giữ đúng nhóm HTTP: 404 không thấy, 409 xung đột
 * trạng thái, 422 vi phạm quy tắc nghiệp vụ.
 */
public enum CommonErrorCode implements ErrorCode {
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "Dữ liệu không hợp lệ"),
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST, "Request không đọc được"),
    AUTHENTICATION_REQUIRED(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập hoặc token không hợp lệ"),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "Không có quyền thực hiện thao tác này"),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy tài nguyên"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "Phương thức không được hỗ trợ"),
    STATE_CONFLICT(HttpStatus.CONFLICT, "Xung đột phiên bản hoặc trạng thái dữ liệu"),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "Idempotency-Key đã được dùng cho một yêu cầu khác"),
    PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "Dữ liệu gửi lên quá lớn"),
    BUSINESS_RULE_VIOLATION(HttpStatus.UNPROCESSABLE_CONTENT, "Vi phạm quy tắc nghiệp vụ"),
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "Quá nhiều request, vui lòng thử lại sau"),
    UPSTREAM_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Dịch vụ phụ thuộc tạm thời không khả dụng"),
    UPSTREAM_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "Dịch vụ phụ thuộc phản hồi quá thời gian"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Lỗi hệ thống");

    private final HttpStatus status;
    private final String defaultMessage;

    CommonErrorCode(HttpStatus status, String defaultMessage) {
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
