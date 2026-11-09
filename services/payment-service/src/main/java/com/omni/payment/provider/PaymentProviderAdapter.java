package com.omni.payment.provider;

import com.omni.payment.payment.Payment;

/**
 * Cổng thanh toán (Mock, VNPay...). Chọn bằng PAYMENT_PROVIDER.
 * Xác thực webhook nằm ở controller webhook riêng của từng provider vì định dạng mỗi bên khác nhau.
 */
public interface PaymentProviderAdapter {

    /** Mã provider lưu vào payments.provider (MOCK, VNPAY...). */
    String name();

    /** Tạo phiên thanh toán: trả URL để FE chuyển khách sang trang thanh toán + mã giao dịch phía provider. */
    CheckoutSession createCheckout(Payment payment);

    /** Hoàn tiền (toàn bộ hoặc một phần). */
    RefundResult refund(Payment payment, long amount, String reason);

    record CheckoutSession(String checkoutUrl, String providerRef) {
    }

    record RefundResult(boolean success, String providerRef, String error) {
    }
}
