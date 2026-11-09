package com.omni.payment.provider;

import com.omni.payment.payment.Payment;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Cổng thanh toán giả cho dev/demo. Trang thanh toán là trang FE /mock-pay?paymentId=...;
 * kết quả gửi về qua webhook có ký HMAC giống cổng thật (xem MockWebhookController, MockGatewaySimulator).
 * Hoàn tiền: thành công ngay.
 */
@Component
@ConditionalOnProperty(prefix = "omni.payment", name = "provider", havingValue = "MOCK", matchIfMissing = true)
public class MockPaymentProvider implements PaymentProviderAdapter {

    private final String checkoutUrl;

    public MockPaymentProvider(@Value("${omni.payment.mock.checkout-url}") String checkoutUrl) {
        this.checkoutUrl = checkoutUrl;
    }

    @Override
    public String name() {
        return "MOCK";
    }

    @Override
    public CheckoutSession createCheckout(Payment payment) {
        return new CheckoutSession(checkoutUrl + "?paymentId=" + payment.getId(), "MOCK-" + payment.getId());
    }

    @Override
    public RefundResult refund(Payment payment, long amount, String reason) {
        return new RefundResult(true, "MOCK-RF-" + UUID.randomUUID(), null);
    }
}
