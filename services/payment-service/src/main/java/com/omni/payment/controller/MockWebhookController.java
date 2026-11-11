package com.omni.payment.controller;


import com.omni.payment.service.WebhookProcessor;
import com.omni.common.api.BusinessException;
import com.omni.payment.exception.PaymentErrorCode;
import com.omni.payment.service.PaymentService.WebhookResult;
import com.omni.payment.util.HmacSigner;
import com.omni.payment.service.WebhookProcessor.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Webhook của cổng giả — xử lý y như cổng thật (FR-PAY-007..010):
 * <ol>
 *   <li>Chữ ký: header {@code X-Mock-Signature} = HMAC-SHA256(body thô, MOCK_WEBHOOK_SECRET), so thời gian hằng số.</li>
 *   <li>Chống replay: {@code timestamp} (epoch giây, nằm trong phần được ký) lệch quá 5 phút → từ chối.</li>
 *   <li>Chống trùng: webhook_events UNIQUE(provider, eventId).</li>
 *   <li>Đối chiếu số tiền với giao dịch.</li>
 * </ol>
 * Body: {@code {"eventId","paymentId","status":"SUCCEEDED|FAILED","amount","timestamp","reason"?}}
 */
@RestController
public class MockWebhookController {

    public static final String SIGNATURE_HEADER = "X-Mock-Signature";
    public static final String ALGORITHM = "HmacSHA256";
    private static final Logger log = LoggerFactory.getLogger(MockWebhookController.class);

    private final WebhookProcessor processor;
    private final ObjectMapper objectMapper;
    private final String secret;
    private final Duration maxSkew;

    public MockWebhookController(WebhookProcessor processor, ObjectMapper objectMapper,
                                 @Value("${omni.payment.mock.webhook-secret}") String secret,
                                 @Value("${omni.payment.mock.max-skew}") Duration maxSkew) {
        if (secret == null || secret.length() < 16) {
            throw new IllegalStateException("MOCK_WEBHOOK_SECRET phải dài tối thiểu 16 ký tự");
        }
        this.processor = processor;
        this.objectMapper = objectMapper;
        this.secret = secret;
        this.maxSkew = maxSkew;
    }

    @PostMapping("/api/v1/webhooks/mock")
    public ResponseEntity<Map<String, String>> receive(@RequestBody String rawBody,
                                                       @RequestHeader(value = SIGNATURE_HEADER, required = false) String signature) {
        // 1. Chữ ký — kiểm tra TRƯỚC khi đọc/tin bất cứ field nào
        if (!HmacSigner.verify(ALGORITHM, secret, rawBody, signature)) {
            log.warn("Webhook MOCK sai chữ ký — từ chối");
            throw new BusinessException(PaymentErrorCode.INVALID_SIGNATURE);
        }
        JsonNode body;
        UUID paymentId;
        String eventId;
        String status;
        long amount;
        long timestamp;
        try {
            body = objectMapper.readTree(rawBody);
            eventId = body.path("eventId").asString();
            paymentId = UUID.fromString(body.path("paymentId").asString());
            status = body.path("status").asString();
            amount = body.path("amount").asLong(-1);
            timestamp = body.path("timestamp").asLong(0);
        } catch (RuntimeException e) {
            throw new BusinessException(PaymentErrorCode.INVALID_WEBHOOK);
        }
        if (eventId.isBlank() || amount < 0 || !(status.equals("SUCCEEDED") || status.equals("FAILED"))) {
            throw new BusinessException(PaymentErrorCode.INVALID_WEBHOOK);
        }
        // 2. Chống replay
        Instant sentAt = Instant.ofEpochSecond(timestamp);
        if (Duration.between(sentAt, Instant.now()).abs().compareTo(maxSkew) > 0) {
            log.warn("Webhook {} quá cũ ({}), nghi replay — từ chối", eventId, sentAt);
            throw new BusinessException(PaymentErrorCode.WEBHOOK_EXPIRED);
        }
        // 3 + 4. Chống trùng + đối chiếu số tiền + cập nhật (1 transaction)
        Result result = processor.process("MOCK", eventId, "payment." + status.toLowerCase(), rawBody,
                new WebhookResult(paymentId, status.equals("SUCCEEDED"), amount, null,
                        body.path("reason").asString(null), eventId));
        log.info("Webhook MOCK {} → {}", eventId, result);
        if (result == Result.AMOUNT_MISMATCH) {
            throw new BusinessException(PaymentErrorCode.AMOUNT_MISMATCH);
        }
        return ResponseEntity.ok(Map.of("result", result.name()));
    }
}
