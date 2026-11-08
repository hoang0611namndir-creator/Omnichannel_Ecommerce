package com.omni.common.event;

/** Tên event = routing key trên exchange {@code ecommerce.events}. */
public final class EventTypes {

    // Identity
    public static final String USER_REGISTERED = "user.registered";

    // Order & Inventory
    public static final String ORDER_CREATED = "order.created";
    public static final String ORDER_CONFIRMED = "order.confirmed";
    public static final String ORDER_CANCELLED = "order.cancelled";

    // Payment
    public static final String PAYMENT_SUCCEEDED = "payment.succeeded";
    public static final String PAYMENT_FAILED = "payment.failed";
    public static final String REFUND_COMPLETED = "refund.completed";

    private EventTypes() {
    }
}
