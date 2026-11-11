package com.omni.payment.controller;

import com.omni.payment.provider.VnPayProvider;
import com.omni.payment.service.PaymentService.WebhookResult;
import com.omni.payment.service.WebhookProcessor;
import com.omni.payment.service.WebhookProcessor.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * IPN của VNPay — NGUỒN SỰ THẬT của kết quả thanh toán (FR-PAY-007..011).
 * URL khai báo trong trang quản trị merchant sandbox: https://&lt;tunnel&gt;/api/v1/webhooks/vnpay
 * <ol>
 *   <li>Kiểm chữ ký HMAC-SHA512 (bỏ vnp_SecureHash, vnp_SecureHashType, sắp xếp, URL-encode) → sai: 97.</li>
 *   <li>vnp_TmnCode phải đúng merchant của mình.</li>
 *   <li>Chống trùng theo vnp_TransactionNo (webhook_events UNIQUE) → trùng: 02.</li>
 *   <li>Đối chiếu số tiền (vnp_Amount / 100) với giao dịch → lệch: 04; không thấy giao dịch: 01.</li>
 * </ol>
 * Luôn trả HTTP 200 với {RspCode, Message} theo quy ước VNPay (VNPay chỉ đọc RspCode để quyết định gửi lại).
 */
@RestController
@ConditionalOnProperty(prefix = "omni.payment", name = "provider", havingValue = "VNPAY")
public class VnPayIpnController {

    private static final Logger log = LoggerFactory.getLogger(VnPayIpnController.class);

    private final VnPayProvider vnPay;
    private final WebhookProcessor processor;
    private final ObjectMapper objectMapper;
    private final String tmnCode;

    public VnPayIpnController(VnPayProvider vnPay, WebhookProcessor processor, ObjectMapper objectMapper,
                              @org.springframework.beans.factory.annotation.Value("${omni.payment.vnpay.tmn-code}") String tmnCode) {
        this.vnPay = vnPay;
        this.processor = processor;
        this.objectMapper = objectMapper;
        this.tmnCode = tmnCode;
    }

    @GetMapping("/api/v1/webhooks/vnpay")
    public Map<String, String> ipn(@RequestParam Map<String, String> query, jakarta.servlet.http.HttpServletRequest request) {
        try {
            Map<String, String> params = new TreeMap<>();
            query.forEach((k, v) -> {
                if (k.startsWith("vnp_") && !k.equals("vnp_SecureHash") && !k.equals("vnp_SecureHashType")) {
                    params.put(k, v);
                }
            });
            // 1. Chữ ký — trước khi tin bất cứ tham số nào
            // Cách 1: dựng lại từ giá trị đã giải mã. Cách 2: dùng nguyên query thô VNPay gửi (tránh lệch mã hóa).
            if (!vnPay.verify(params, query.get("vnp_SecureHash"))
                    && !vnPay.verifyRawQuery(request.getQueryString(), query.get("vnp_SecureHash"))) {
                log.warn("IPN VNPay sai chữ ký — từ chối. query={}", request.getQueryString());
                return rsp("97", "Invalid signature");
            }
            if (!tmnCode.equals(params.get("vnp_TmnCode"))) {
                return rsp("97", "Invalid merchant");
            }
            UUID paymentId = VnPayProvider.paymentIdFromTxnRef(params.get("vnp_TxnRef"));
            String transactionNo = params.getOrDefault("vnp_TransactionNo", "");
            long amount;
            try {
                amount = Long.parseLong(params.getOrDefault("vnp_Amount", "-1")) / 100;
            } catch (NumberFormatException e) {
                return rsp("99", "Invalid amount");
            }
            if (paymentId == null) {
                return rsp("01", "Order not found");
            }
            boolean success = "00".equals(params.get("vnp_ResponseCode"))
                    && "00".equals(params.get("vnp_TransactionStatus"));

            // 2–4. Chống trùng + đối chiếu tiền + cập nhật + outbox (1 transaction)
            String eventId = params.get("vnp_TxnRef") + ":" + transactionNo + ":" + params.get("vnp_ResponseCode");
            Result result = processor.process("VNPAY", eventId,
                    success ? "payment.succeeded" : "payment.failed",
                    objectMapper.writeValueAsString(params),
                    new WebhookResult(paymentId, success, amount, success ? transactionNo : null,
                            success ? null : "VNPay mã lỗi " + params.get("vnp_ResponseCode"), eventId));
            log.info("IPN VNPay txnRef={} transactionNo={} responseCode={} → {}",
                    params.get("vnp_TxnRef"), transactionNo, params.get("vnp_ResponseCode"), result);
            return switch (result) {
                case PROCESSED -> rsp("00", "Confirm Success");
                case DUPLICATE, IGNORED -> rsp("02", "Order already confirmed");
                case PAYMENT_NOT_FOUND -> rsp("01", "Order not found");
                case AMOUNT_MISMATCH -> rsp("04", "Invalid amount");
            };
        } catch (RuntimeException e) {
            log.error("IPN VNPay lỗi xử lý", e);
            return rsp("99", "Unknown error");
        }
    }

    private static Map<String, String> rsp(String code, String message) {
        return Map.of("RspCode", code, "Message", message);
    }
}
