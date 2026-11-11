package com.omni.order.exception;

import com.omni.common.api.ErrorCode;
import org.springframework.http.HttpStatus;

public enum OrderErrorCode implements ErrorCode {
    CART_EMPTY(HttpStatus.UNPROCESSABLE_CONTENT, "Giỏ hàng trống"),
    SKU_NOT_AVAILABLE(HttpStatus.CONFLICT, "Sản phẩm không còn được bán"),
    QUANTITY_EXCEEDS_LIMIT(HttpStatus.UNPROCESSABLE_CONTENT, "Số lượng vượt quá giới hạn cho phép mỗi đơn"),
    INVENTORY_INSUFFICIENT(HttpStatus.CONFLICT, "Không đủ tồn kho cho số lượng yêu cầu"),
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST, "Thiếu header Idempotency-Key"),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng"),
    ORDER_NOT_CANCELLABLE(HttpStatus.CONFLICT, "Đơn hàng ở trạng thái này không thể hủy"),
    INVALID_STATUS_TRANSITION(HttpStatus.CONFLICT, "Không thể chuyển sang trạng thái này"),
    UPSTREAM_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Không lấy được thông tin sản phẩm, vui lòng thử lại"),
    STOCK_NOT_FOUND(HttpStatus.NOT_FOUND, "SKU chưa có tồn kho"),
    INVALID_STOCK_ADJUSTMENT(HttpStatus.UNPROCESSABLE_CONTENT, "Điều chỉnh làm tồn kho âm hoặc thấp hơn số đang giữ");

    private final HttpStatus status;
    private final String defaultMessage;

    OrderErrorCode(HttpStatus status, String defaultMessage) {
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
