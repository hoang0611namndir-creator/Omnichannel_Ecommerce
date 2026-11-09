package com.omni.order.order;

/**
 * PENDING → (thanh toán OK) CONFIRMED → SHIPPING → COMPLETED
 * PENDING/CONFIRMED → CANCELLED (khách hủy, thanh toán lỗi, hết hạn giữ kho).
 */
public enum OrderStatus {
    PENDING,
    CONFIRMED,
    SHIPPING,
    COMPLETED,
    CANCELLED;

    public boolean customerCancellable() {
        return this == PENDING || this == CONFIRMED;
    }
}
