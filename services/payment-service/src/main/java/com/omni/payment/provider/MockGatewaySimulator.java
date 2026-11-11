package com.omni.payment.provider;


import com.omni.payment.util.HmacSigner;
import com.omni.common.web.CorrelationId;
import com.omni.payment.controller.MockWebhookController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Đóng vai "máy chủ cổng thanh toán" của Mock: khi khách bấm Thành công/Thất bại trên trang /mock-pay,
 * server tự ký HMAC rồi GỌI HTTP vào chính endpoint webhook — đi đúng con đường webhook thật (kiểm chữ ký,
 * chống trùng, đối chiếu tiền). Secret không bao giờ xuống trình duyệt.
 * Gửi bất đồng bộ (trễ ~1 s) giống cổng thật báo kết quả sau khi khách thanh toán.
 */
@Component
@ConditionalOnProperty(prefix = "omni.payment", name = "provider", havingValue = "MOCK", matchIfMissing = true)
public class MockGatewaySimulator {

    private static final Logger log = LoggerFactory.getLogger(MockGatewaySimulator.class);

    private final RestClient client = RestClient.create();
    private final ObjectMapper objectMapper;
    private final String secret;
    private final String webhookUrl;

    public MockGatewaySimulator(ObjectMapper objectMapper,
                                @Value("${omni.payment.mock.webhook-secret}") String secret,
                                @Value("${omni.payment.mock.webhook-url}") String webhookUrl) {
        this.objectMapper = objectMapper;
        this.secret = secret;
        this.webhookUrl = webhookUrl;
    }

    /** @return eventId của webhook sẽ gửi. */
    public String sendAsync(UUID paymentId, long amount, boolean success, String reason) {
        String eventId = "mock-evt-" + UUID.randomUUID();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId);
        body.put("paymentId", paymentId);
        body.put("status", success ? "SUCCEEDED" : "FAILED");
        body.put("amount", amount);
        body.put("timestamp", Instant.now().getEpochSecond());
        if (!success) {
            body.put("reason", reason == null ? "Khách chọn thất bại trên cổng giả" : reason);
        }
        String json = objectMapper.writeValueAsString(body);
        String signature = HmacSigner.sign(MockWebhookController.ALGORITHM, secret, json);
        String correlationId = CorrelationId.current();

        CompletableFuture.runAsync(() -> {
            try {
                client.post().uri(webhookUrl)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(MockWebhookController.SIGNATURE_HEADER, signature)
                        .header(CorrelationId.HEADER, correlationId == null ? eventId : correlationId)
                        .body(json)
                        .retrieve()
                        .toBodilessEntity();
            } catch (RuntimeException e) {
                log.warn("Cổng giả gửi webhook {} lỗi: {}", eventId, e.getMessage());
            }
        }, CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS));
        return eventId;
    }
}
