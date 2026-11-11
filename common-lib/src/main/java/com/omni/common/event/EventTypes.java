package com.omni.common.event;

/** Tên event = routing key trên exchange {@code ecommerce.events}. */
public final class EventTypes {

    // Identity
    public static final String USER_REGISTERED = "user.registered";
    /** Payload {userId, email, fullName, resetUrl, expiresAt} — resetUrl chứa token dùng 1 lần. */
    public static final String PASSWORD_RESET_REQUESTED = "user.password-reset-requested";

    // Order & Inventory
    public static final String ORDER_CREATED = "order.created";
    public static final String ORDER_CONFIRMED = "order.confirmed";
    public static final String ORDER_CANCELLED = "order.cancelled";
    /** Chuyển trạng thái không có event riêng (CONFIRMED→SHIPPING, SHIPPING→COMPLETED): {..., fromStatus, toStatus}. */
    public static final String ORDER_STATUS_CHANGED = "order.status-changed";

    // Inventory
    /** SKU chuyển còn hàng ↔ hết hàng: {skuId, inStock, available, version}. Catalog nghe để lọc còn hàng. */
    public static final String INVENTORY_AVAILABILITY_CHANGED = "inventory.availability-changed";

    // Payment
    public static final String PAYMENT_SUCCEEDED = "payment.succeeded";
    public static final String PAYMENT_FAILED = "payment.failed";
    public static final String REFUND_COMPLETED = "refund.completed";

    private EventTypes() {
    }
}
