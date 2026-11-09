package com.omni.order;

import com.omni.common.api.ErrorCode;
import org.springframework.http.HttpStatus;

public enum OrderErrorCode implements ErrorCode {
    CART_EMPTY(HttpStatus.BAD_REQUEST, "Giỏ hàng trống"),
    SKU_NOT_AVAILABLE(HttpStatus.CONFLICT, "Sản phẩm không còn được bán"),
    QUANTITY_EXCEEDS_LIMIT(HttpStatus.BAD_REQUEST, "Số lượng vượt quá giới hạn cho phép mỗi đơn"),
    OUT_OF_STOCK(HttpStatus.CONFLICT, "Sản phẩm đã hết hàng hoặc không đủ số lượng"),
    IDEMPOTENCY_KEY_REQUIRED(HttpStatus.BAD_REQUEST, "Thiếu header Idempotency-Key"),
    ORDER_NOT_FOUND(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng"),
    ORDER_NOT_CANCELLABLE(HttpStatus.CONFLICT, "Đơn hàng ở trạng thái này không thể hủy"),
    INVALID_STATUS_TRANSITION(HttpStatus.CONFLICT, "Không thể chuyển sang trạng thái này"),
    CATALOG_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Không lấy được thông tin sản phẩm, vui lòng thử lại"),
    STOCK_NOT_FOUND(HttpStatus.NOT_FOUND, "SKU chưa có tồn kho"),
    INVALID_STOCK_ADJUSTMENT(HttpStatus.BAD_REQUEST, "Điều chỉnh làm tồn kho âm hoặc thấp hơn số đang giữ");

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
